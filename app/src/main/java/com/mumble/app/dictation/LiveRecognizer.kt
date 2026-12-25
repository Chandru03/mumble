package com.mumble.app.dictation

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.annotation.RequiresApi
import com.mumble.app.audio.SAMPLE_RATE
import com.mumble.app.model.Language
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** How quickly words can appear for a language. */
enum class LiveSpeed { INSTANT, DOWNLOADING, DOWNLOADABLE, DELAYED }

data class LiveLanguages(
    val installed: List<String> = emptyList(),
    val pending: List<String> = emptyList(),
    val downloadable: List<String> = emptyList(),
) {
    fun speed(language: Language): LiveSpeed = when {
        language == Language.AUTO -> speed(Language.ENGLISH)
        find(installed, language.code) != null -> LiveSpeed.INSTANT
        find(pending, language.code) != null -> LiveSpeed.DOWNLOADING
        find(downloadable, language.code) != null -> LiveSpeed.DOWNLOADABLE
        else -> LiveSpeed.DELAYED
    }

    /** The recogniser to use, or null if there isn't one on this phone yet. */
    fun installedTag(language: Language): String? {
        return find(installed, if (language == Language.AUTO) Language.ENGLISH.code else language.code)
    }

    fun downloadTag(language: Language): String? =
        find(downloadable, if (language == Language.AUTO) Language.ENGLISH.code else language.code)

    /** Prefers the phone's own region, so someone in India gets Indian English. */
    private fun find(tags: List<String>, code: String): String? {
        val matches = tags.filter { it.substringBefore('-').equals(code, ignoreCase = true) }
        val region = Locale.getDefault().country
        return matches.firstOrNull { it.endsWith("-$region") } ?: matches.firstOrNull()
    }
}

/**
 * Words on screen while they're being spoken, from the speech recogniser built into Android.
 *
 * It answers within about half a second but is rougher than Gemma, so its words are only a preview.
 * It only ever uses the on-device recogniser, so audio stays on the phone.
 */
class LiveRecognizer(private val context: Context) {
    private val _languages = MutableStateFlow(LiveLanguages())
    val languages: StateFlow<LiveLanguages> = _languages.asStateFlow()

    // Feeding the recogniser our own audio, rather than letting it open the mic, needs Android 13.
    private val available: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    suspend fun refresh() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !available) return
        withContext(Dispatchers.Main.immediate) {
            val answer = CompletableDeferred<LiveLanguages?>()
            val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            try {
                recognizer.checkRecognitionSupport(request("en-US"), context.mainExecutor, object : RecognitionSupportCallback {
                    override fun onSupportResult(support: RecognitionSupport) {
                        answer.complete(
                            LiveLanguages(
                                support.installedOnDeviceLanguages,
                                support.pendingOnDeviceLanguages,
                                support.supportedOnDeviceLanguages,
                            ),
                        )
                    }

                    override fun onError(error: Int) {
                        Log.w(TAG, "Can't list live languages ($error)")
                        answer.complete(null)
                    }
                })
                withTimeoutOrNull(5_000) { answer.await() }?.let { _languages.value = it }
            } finally {
                recognizer.destroy()
            }
        }
    }

    /** Asks Android to fetch the language. It may show its own confirmation. */
    suspend fun download(language: Language) {
        val tag = _languages.value.downloadTag(language) ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !available) return
        withContext(Dispatchers.Main.immediate) {
            val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            try {
                recognizer.triggerModelDownload(request(tag))
                _languages.value = _languages.value.let { it.copy(pending = it.pending + tag) }
                delay(2_000) // Destroying it sooner can drop the request.
            } finally {
                recognizer.destroy()
            }
        }
        // Small downloads, typically well under a minute.
        repeat(30) {
            delay(3_000)
            refresh()
            if (_languages.value.speed(language) == LiveSpeed.INSTANT) return
        }
    }

    /** Emits everything heard so far each time it changes, until [audio] closes. Null if unsupported. */
    fun listen(audio: ReceiveChannel<ShortArray>, language: Language, hints: List<String>): Flow<String>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !available) return null
        val tag = _languages.value.installedTag(language) ?: return null
        return transcripts(audio, tag, hints)
    }

    @OptIn(DelicateCoroutinesApi::class)
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun transcripts(audio: ReceiveChannel<ShortArray>, tag: String, hints: List<String>) = flow {
        var done = ""
        var quickFailures = 0
        // The recogniser gives up after a long silence. The user hasn't, so start it again.
        while (!audio.isClosedForReceive && quickFailures < 3) {
            val startedAt = SystemClock.elapsedRealtime()
            var heard = ""
            session(audio, tag, hints).collect {
                heard = it
                emit(join(done, heard))
            }
            done = join(done, heard)
            if (heard.isEmpty() && SystemClock.elapsedRealtime() - startedAt < 1_500) quickFailures++ else quickFailures = 0
        }
    }.conflate()

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun session(audio: ReceiveChannel<ShortArray>, tag: String, hints: List<String>): Flow<String> = callbackFlow {
        val (read, write) = ParcelFileDescriptor.createPipe()
        val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        var finished = ""
        fun text(results: Bundle?) =
            results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onPartialResults(partial: Bundle?) {
                text(partial).takeIf { it.isNotEmpty() }?.let { trySend(join(finished, it)) }
            }

            override fun onSegmentResults(segment: Bundle) {
                finished = join(finished, text(segment))
                trySend(finished)
            }

            override fun onResults(results: Bundle?) {
                finished = join(finished, text(results))
                trySend(finished)
                close()
            }

            override fun onEndOfSegmentedSession() {
                close()
            }

            override fun onError(error: Int) {
                Log.i(TAG, "Live session ended ($error)")
                close()
            }

            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        recognizer.startListening(
            request(tag)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, read)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, SAMPLE_RATE)
                .putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
                .putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(hints.take(MAX_HINTS))),
        )
        launch(Dispatchers.IO) {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(write).use { sink ->
                    for (frame in audio) sink.write(bytes(frame))
                }
            } catch (_: IOException) {
                // The recogniser hung up; the listener hears about it separately.
            }
        }
        awaitClose {
            recognizer.destroy()
            // Also unblocks the writer if nobody was reading.
            runCatching { read.close() }
        }
    }.flowOn(Dispatchers.Main.immediate)

    private fun request(tag: String) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)

    private fun bytes(frame: ShortArray): ByteArray {
        val buffer = ByteBuffer.allocate(frame.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        buffer.asShortBuffer().put(frame)
        return buffer.array()
    }

    private fun join(a: String, b: String) = if (a.isEmpty() || b.isEmpty()) a + b else "$a $b"

    private companion object {
        const val TAG = "LiveRecognizer"
        const val MAX_HINTS = 100
    }
}
