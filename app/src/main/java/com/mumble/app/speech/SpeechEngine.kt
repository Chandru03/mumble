package com.mumble.app.speech

import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.mumble.app.audio.SAMPLE_RATE
import com.mumble.app.model.Language
import java.io.File
import java.util.EnumMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Turns speech into text and does nothing else, so it's faster and more accurate at it than Gemma. */
interface Ears {
    /** Gets ready for a new recording. False if there's no model for [language] on this phone. */
    fun prepare(language: Language): Boolean

    /** @param draft true while the sentence is unfinished and speed matters more. */
    suspend fun hear(audio: ShortArray, language: Language, draft: Boolean): String

    object None : Ears {
        override fun prepare(language: Language) = false
        override suspend fun hear(audio: ShortArray, language: Language, draft: Boolean) = ""
    }
}

/** @param encoderBytes the least a complete encoder file weighs, to tell it from one still being copied. */
enum class SpeechModel(val folder: String, val label: String, val summary: String, val approxBytes: Long, val encoderBytes: Long) {
    ENGLISH("speech-en", "Parakeet Ultra", "English, and telling the languages apart.", 672_000_000L, 650_000_000L),
    LITHUANIAN("speech-lt", "Parakeet Lithuanian", "Trained on Lithuanian speech.", 952_000_000L, 880_000_000L),
}

/** Owns the speech models. One request at a time: each one already uses several cores. */
class SpeechEngine(
    private val modelsDir: () -> File,
    private val scope: CoroutineScope,
    private val detectLanguage: (String) -> Language,
) : Ears {
    private val lock = Mutex()
    private val loaded = EnumMap<SpeechModel, OfflineRecognizer>(SpeechModel::class.java) // Guarded by lock.
    @Volatile private var speakingLithuanian = false

    private val _installed = MutableStateFlow<Set<SpeechModel>>(emptySet())
    val installed: StateFlow<Set<SpeechModel>> = _installed.asStateFlow()

    /** Loads what [language] needs ahead of time, so the first words don't wait for it. */
    fun warmUp(language: Language) {
        scope.launch(Dispatchers.IO) {
            refreshInstalled()
            lock.withLock {
                val wanted = if (language == Language.AUTO) _installed.value else setOfNotNull(modelFor(language))
                wanted.forEach { model -> runCatching { load(model) }.onFailure { Log.e(TAG, "Can't load ${model.folder}", it) } }
            }
        }
    }

    private fun refreshInstalled() {
        _installed.value = SpeechModel.entries.filterTo(mutableSetOf()) { model ->
            val folder = File(modelsDir(), model.folder)
            FILES.all { File(folder, it).exists() } && File(folder, ENCODER).length() >= model.encoderBytes
        }
    }

    suspend fun unload() = lock.withLock {
        loaded.values.forEach { it.release() }
        loaded.clear()
    }

    override fun prepare(language: Language): Boolean {
        speakingLithuanian = false
        refreshInstalled()
        return modelFor(language) != null
    }

    override suspend fun hear(audio: ShortArray, language: Language, draft: Boolean): String = lock.withLock {
        withContext(Dispatchers.Default) {
            val samples = FloatArray(audio.size) { audio[it] / 32768f }
            val model = checkNotNull(modelFor(language)) { "No speech model for ${language.label}" }
            if (language != Language.AUTO || SpeechModel.LITHUANIAN !in _installed.value) {
                val text = decode(model, samples)
                // A hum can sound like a tiny Lithuanian word. Noise rarely fools both models.
                val doubtful = model == SpeechModel.LITHUANIAN && text.length in 1..6 && SpeechModel.ENGLISH in _installed.value
                return@withContext if (doubtful && decode(SpeechModel.ENGLISH, samples).isEmpty()) "" else text
            }

            // The general model knows both languages well enough to tell which one this is. Drafts
            // trust the last answer; every finished sentence checks again, so people can switch.
            if (draft && speakingLithuanian) return@withContext decode(SpeechModel.LITHUANIAN, samples)
            val text = decode(model, samples)
            speakingLithuanian = isLithuanian(text)
            if (speakingLithuanian) decode(SpeechModel.LITHUANIAN, samples) else text
        }
    }

    private fun isLithuanian(text: String) =
        if (text.length >= 24) detectLanguage(text) == Language.LITHUANIAN else text.any { it.lowercaseChar() in "ąčęėįšųūž" }

    private fun modelFor(language: Language): SpeechModel? {
        val installed = _installed.value
        return when {
            language == Language.LITHUANIAN && SpeechModel.LITHUANIAN in installed -> SpeechModel.LITHUANIAN
            SpeechModel.ENGLISH in installed -> SpeechModel.ENGLISH
            else -> null
        }
    }

    private fun decode(model: SpeechModel, samples: FloatArray): String {
        val recognizer = load(model)
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(samples, SAMPLE_RATE)
            recognizer.decode(stream)
            return recognizer.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }

    private fun load(model: SpeechModel): OfflineRecognizer = loaded.getOrPut(model) {
        val folder = File(modelsDir(), model.folder)
        fun path(name: String) = File(folder, name).absolutePath
        OfflineRecognizer(
            assetManager = null,
            config = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE),
                modelConfig = OfflineModelConfig(
                    transducer = OfflineTransducerModelConfig(path(ENCODER), path("decoder.int8.onnx"), path("joiner.int8.onnx")),
                    tokens = path("tokens.txt"),
                    modelType = "nemo_transducer",
                    numThreads = THREADS,
                ),
            ),
        )
    }

    private companion object {
        const val TAG = "SpeechEngine"
        const val THREADS = 4
        const val ENCODER = "encoder.int8.onnx"
        val FILES = listOf(ENCODER, "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt")
    }
}
