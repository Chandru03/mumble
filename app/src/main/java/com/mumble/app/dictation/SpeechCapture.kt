package com.mumble.app.dictation

import android.util.Log
import com.mumble.app.audio.AudioSource
import com.mumble.app.audio.SAMPLE_RATE
import com.mumble.app.audio.SpeechSegmenter
import com.mumble.app.audio.Wav
import com.mumble.app.llm.ModelMissingException
import com.mumble.app.llm.Prompts
import com.mumble.app.llm.TextGenerator
import com.mumble.app.model.Language
import com.mumble.app.speech.Ears
import com.mumble.app.text.LiveMerge
import com.mumble.app.text.VocabTerm
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ChannelResult
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext

/** @param problem set when part of [transcript] is the rough live version because the model failed. */
data class Capture(val transcript: String, val durationMs: Long, val problem: Exception? = null)

/** What to show while someone is talking: accurate text, then rough words still being checked. */
data class Heard(val settled: String = "", val tail: String = "") {
    val isEmpty get() = settled.isEmpty() && tail.isEmpty()
    val all get() = LiveMerge.join(settled, tail)
}

/** Starts the instant recogniser on a stream of audio, or returns null if the language has none. */
fun interface LiveWords {
    fun listen(audio: ReceiveChannel<ShortArray>, language: Language, hints: List<String>): Flow<String>?
}

/**
 * Records and transcribes at the same time. Shared by dictation and voice edit.
 *
 * With a speech model on the phone, [ears] does it all: it's fast enough to re-read the unfinished
 * sentence several times a second, so the words on screen are already the accurate ones.
 *
 * Without one, two listeners hear the same audio. Android's recogniser shows words the moment
 * they're said, and Gemma follows a sentence behind with the accurate version, which replaces them.
 * Where Android has no recogniser for the language, Gemma keeps re-reading the sentence instead.
 */
class SpeechCapture(
    private val audio: AudioSource,
    private val llm: TextGenerator,
    private val live: LiveWords,
    private val ears: Ears = Ears.None,
    private val detectLanguage: (String) -> Language,
) {
    private val _levels = MutableSharedFlow<Float>(extraBufferCapacity = 32, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Loudness, 0..1, 25 times a second while recording. */
    val levels: SharedFlow<Float> = _levels.asSharedFlow()

    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs.asStateFlow()

    private var holder: Job? = null

    /** There's one microphone and one model, so only one recording can be going on. Main thread only. */
    val isFree: Boolean get() = holder?.isActive != true

    /** Whether Gemma has nothing to do while someone talks in [language], because a speech model listens. */
    fun leavesGemmaFree(language: Language): Boolean = ears.prepare(language)

    fun claim(job: Job) {
        holder = job
    }

    /**
     * Records until [stop] completes, then waits for the rest of the transcript.
     *
     * Fails only if there is nothing to show for it. If the model breaks partway, the words heard so
     * far come back with [Capture.problem] set.
     */
    suspend fun run(
        language: Language,
        vocabulary: List<VocabTerm>,
        stop: CompletableDeferred<Unit>,
        onListeningEnded: () -> Unit,
        onHeard: (Heard) -> Unit,
    ): Capture = withContext(Dispatchers.Default) {
        val segments = Channel<ShortArray>(Channel.UNLIMITED)
        val liveAudio = Channel<ShortArray>(Channel.UNLIMITED)
        val ears = ears.takeIf { it.prepare(language) }
        val words = if (ears == null) live.listen(liveAudio, language, vocabulary.map { it.term }) else null
        // Short pieces mean instant words are corrected soon after they're said. Without them there's
        // nothing to correct, so give Gemma more context, which it needs most in smaller languages.
        val segmenter = when {
            ears != null -> SpeechSegmenter(8_000, 16_000, longPauseMs = 700)
            words != null -> SpeechSegmenter(4_000, 14_000, pauseMs = 300)
            else -> SpeechSegmenter(10_000, 28_000)
        }
        suspend fun read(audio: ShortArray, draft: Boolean): String? {
            if (ears == null) return listen(audio, language, vocabulary)
            return ears.hear(audio, language, draft).takeUnless(Prompts::isOnlyNoise).orEmpty()
        }
        val previewEvery = if (ears != null) FAST_PREVIEW_MS else PREVIEW_EVERY_MS
        val transcript = Transcript(liveOn = words != null, onHeard)
        var samples = 0L
        _elapsedMs.value = 0
        val preview = words?.let { flow -> launch { flow.collect(transcript::onLive) } }

        val transcriber = async {
            var problem: Exception? = null
            var previewing = preview
            while (true) {
                val segment = next(segments, segmenter.takeIf { previewing == null }, previewEvery, transcript) { read(it, draft = true) } ?: break
                try {
                    val text = transcribe { read(segment, draft = false) }
                    val lithuanian = language == Language.AUTO && text != null && isLithuanian(text)
                    // Two listeners rarely imagine the same thing. When Gemma's version is nothing like
                    // what the instant recogniser heard, it's inventing words over noise.
                    if (text == null || (previewing?.isActive == true && !lithuanian && !transcript.agrees(text))) {
                        Log.i(TAG, "Kept the live words for one piece")
                        transcript.acceptTail()
                        continue
                    }
                    transcript.onSettled(text)
                    // On auto-detect the instant recogniser listens for English. Lithuanian comes out
                    // of it as gibberish, so carry on without it.
                    if (language == Language.AUTO && previewing != null && lithuanian) {
                        previewing.cancel()
                        previewing = null
                        transcript.dropLive()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Transcription failed", e)
                    problem = e
                    transcript.acceptTail()
                }
            }
            problem
        }
        val recorder = launch {
            audio.frames().collect { frame ->
                samples += frame.size
                _elapsedMs.value = samples * 1000 / SAMPLE_RATE
                _levels.tryEmit(SpeechSegmenter.level(frame))
                if (words != null) liveAudio.trySend(frame)
                segmenter.add(frame)?.let { segments.send(it) }
                if (_elapsedMs.value >= MAX_RECORDING_MS) stop.complete(Unit)
            }
            stop.complete(Unit) // The source ran dry; a microphone never does.
        }

        stop.await()
        onListeningEnded()
        // Audio reaches us a little late, and people let go of the button on their last syllable.
        if (recorder.isActive) delay(TAIL_MS)
        recorder.cancelAndJoin()
        liveAudio.close()
        segmenter.finish()?.let { segments.send(it) }
        segments.close()
        val problem = transcriber.await()
        preview?.cancel()
        if (problem != null && transcript.settled.isBlank()) throw problem
        Capture(transcript.settled, samples * 1000 / SAMPLE_RATE, problem)
    }

    /** Waits for the next finished segment. With [unfinished], keeps previewing it in the meantime. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun CoroutineScope.next(
        segments: ReceiveChannel<ShortArray>,
        unfinished: SpeechSegmenter?,
        previewEveryMs: Int,
        transcript: Transcript,
        read: suspend (ShortArray) -> String?,
    ): ShortArray? {
        while (true) {
            val pass = unfinished?.peek(previewEveryMs)?.let { audio ->
                launch {
                    try {
                        read(audio)?.let(transcript::onPreview)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "Preview failed", e) // The real pass over this audio is still to come.
                    }
                }
            }
            val segment = select<ChannelResult<ShortArray>?> {
                segments.onReceiveCatching { it }
                if (pass != null) pass.onJoin { null } else if (unfinished != null) onTimeout(40) { null }
            } ?: continue
            pass?.cancelAndJoin()
            return segment.getOrNull()
        }
    }

    private suspend fun transcribe(read: suspend () -> String?): String? = try {
        read()
    } catch (e: CancellationException) {
        throw e
    } catch (e: ModelMissingException) {
        throw e
    } catch (e: Exception) {
        // The engine restarts after a failure, so one more try usually saves the recording.
        Log.w(TAG, "Transcription failed, retrying", e)
        read()
    }

    /** Null means the model answered with something nobody said. */
    private suspend fun listen(segment: ShortArray, language: Language, vocabulary: List<VocabTerm>): String? {
        val seconds = segment.size.toFloat() / SAMPLE_RATE
        val request = Prompts.transcribe(language, vocabulary).copy(
            audioWav = Wav.encode(segment),
            // Over noise the model can get stuck repeating itself. Fast speech needs about 8 tokens a
            // second in Lithuanian and half that in English, so more than this is never real.
            maxOutputTokens = (32 + seconds * 12).toInt(),
        )
        val heard = StringBuilder()
        llm.generate(request).collect(heard::append)
        return Prompts.heard(heard.toString(), request, seconds)
    }

    /** Too few words, and a guess is worse than carrying on in English. */
    private fun isLithuanian(text: String) = text.length >= 24 && detectLanguage(text) == Language.LITHUANIAN

    /** Collects both versions of the text from different threads and reports each change. */
    private class Transcript(private var liveOn: Boolean, private val onHeard: (Heard) -> Unit) {
        private val merge = LiveMerge()

        val settled: String @Synchronized get() = merge.settled

        @Synchronized fun onLive(text: String) = change { if (liveOn) merge.onLive(text) }
        @Synchronized fun onSettled(text: String) = change {
            merge.onSettled(text)
            if (!liveOn) merge.reset()
        }
        @Synchronized fun agrees(text: String) = text.isEmpty() || merge.agrees(text)
        @Synchronized fun acceptTail() = change { merge.acceptTail() }
        @Synchronized fun dropLive() = change { liveOn = false; merge.reset() }

        /** A whole new reading of the unfinished segment, replacing the last one. */
        @Synchronized fun onPreview(text: String) = change { merge.reset(); merge.onLive(text) }

        private inline fun change(block: () -> Unit) {
            block()
            onHeard(Heard(merge.settled, merge.tail))
        }
    }

    private companion object {
        const val TAG = "SpeechCapture"
        const val MAX_RECORDING_MS = 30 * 60_000L
        const val TAIL_MS = 250L
        const val PREVIEW_EVERY_MS = 1_000
        const val FAST_PREVIEW_MS = 160
    }
}
