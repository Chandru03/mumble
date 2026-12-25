package com.mumble.app.dictation

import android.util.Log
import com.mumble.app.data.SessionEntity
import com.mumble.app.data.SessionRepository
import com.mumble.app.data.SettingsRepository
import com.mumble.app.data.VocabularyRepository
import com.mumble.app.llm.ModelManager
import com.mumble.app.llm.ModelMissingException
import com.mumble.app.llm.Rewriter
import com.mumble.app.model.Language
import com.mumble.app.model.OutputStyle
import com.mumble.app.text.Fillers
import com.mumble.app.text.TextStats
import com.mumble.app.text.VocabTerm
import com.mumble.app.text.VocabularyFixer
import com.mumble.app.triggers.Clipboard
import com.mumble.app.triggers.Haptics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Phase {
    IDLE, LISTENING, TRANSCRIBING, WRITING, DONE;

    val isBusy get() = this == LISTENING || this == TRANSCRIBING || this == WRITING
}

data class SessionStats(val wpm: Int, val fillersRemoved: Int, val vocabFixes: Int, val timeSavedMs: Long)

data class DictationState(
    val phase: Phase = Phase.IDLE,
    val raw: String = "",
    /** [raw] with what has been tidied so far in its tidy form. Only while recording. */
    val live: String = "",
    /** Words just spoken, before Gemma has checked them. Only while recording. */
    val tail: String = "",
    val text: String = "",
    val style: OutputStyle = OutputStyle.CLEAN,
    /** The language spoken; resolved from the transcript when set to auto-detect. */
    val language: Language = Language.AUTO,
    val stats: SessionStats? = null,
    val copied: Boolean = false,
    val error: String? = null,
    val modelMissing: Boolean = false,
)

/** Runs a dictation from microphone to finished, copied and saved text. One at a time, app-wide. */
class DictationController(
    private val scope: CoroutineScope,
    private val capture: SpeechCapture,
    private val rewriter: Rewriter,
    private val models: ModelManager,
    private val sessions: SessionRepository,
    private val vocabulary: VocabularyRepository,
    private val settings: SettingsRepository,
    private val detectLanguage: (String) -> Language,
    private val clipboard: Clipboard,
    private val haptics: Haptics,
    private val onBusy: () -> Unit,
) {
    private val _state = MutableStateFlow(DictationState())
    val state: StateFlow<DictationState> = _state.asStateFlow()

    private var job: Job? = null
    private var stopSignal: CompletableDeferred<Unit>? = null
    private var sessionId: Long? = null
    private val variants = mutableMapOf<OutputStyle, String>()

    /** The last finished result, to go back to when a new style doesn't work out. */
    private var finished: DictationState? = null

    /** Returns whether a new recording began. It won't while another one is still going. */
    fun start(): Boolean {
        if (_state.value.phase.isBusy || !capture.isFree) return false
        job?.cancel()
        val stop = CompletableDeferred<Unit>().also { stopSignal = it }
        _state.value = DictationState(phase = Phase.LISTENING)
        // Claimed before it runs, so nothing else can start in between.
        job = scope.launch(start = CoroutineStart.LAZY) { guarded { dictate(stop) } }.also {
            capture.claim(it)
            it.start()
        }
        onBusy()
        return true
    }

    /** Ends recording; the text finishes on its own. */
    fun stop() {
        stopSignal?.complete(Unit)
    }

    /** Throws the current recording or rewrite away. */
    fun cancel() {
        job?.cancel()
        _state.value = DictationState()
    }

    fun clear() {
        if (!_state.value.phase.isBusy) _state.value = DictationState()
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    /** Rewrites the finished dictation in another style, instantly if it was made before. */
    fun restyle(style: OutputStyle) {
        val before = _state.value
        if (before.raw.isEmpty() || (before.phase != Phase.DONE && before.phase != Phase.WRITING)) return
        // Until the first version is saved there is no session to attach another style to.
        val id = sessionId ?: return
        if (before.style == style && before.phase == Phase.DONE) return
        val fallback = finished ?: return
        job?.cancel()
        job = scope.launch {
            guarded(fallback) {
                val cached = variants[style]
                if (cached == null) {
                    _state.update { it.copy(phase = Phase.WRITING, style = style, text = "", copied = false) }
                    onBusy()
                    write(before.raw, style, before.language)
                } else {
                    _state.update { it.copy(style = style, text = cached) }
                }
                sessions.saveStyle(id, style, _state.value.text)
                finish()
            }
        }
    }

    private suspend fun dictate(stop: CompletableDeferred<Unit>) {
        sessionId = null
        finished = null
        variants.clear()
        val startedAt = System.currentTimeMillis()
        val config = settings.current()
        _state.update { it.copy(style = config.style, language = config.language) }
        if (!models.fileFor(config.model).exists()) throw ModelMissingException(config.model)

        // Load now, in parallel with the user talking, so the wait overlaps the recording.
        models.warmUp()
        val terms = vocabulary.terms()
        haptics.start()
        val writer = LiveWriter(
            language = { text -> if (config.language == Language.AUTO) detectLanguage(text) else config.language },
            // With the cloud on, it writes the other styles, and from the whole text.
            style = { settings.state.value.let { if (it.cloudEnabled) OutputStyle.CLEAN else it.style } },
            rewrite = { text, style, language -> rewriter.rewrite(text, style, language).last() },
        )
        val captured = coroutineScope {
            val writing = launch(Dispatchers.Default) { if (capture.leavesGemmaFree(config.language)) writer.run() }
            val showing = launch { writer.view.collect { _state.update { it.copy(live = writer.show(it.raw)) } } }
            val captured = capture.run(
                language = config.language,
                vocabulary = terms,
                stop = stop,
                onListeningEnded = {
                    writer.end()
                    haptics.stop()
                    _state.update { it.copy(phase = Phase.TRANSCRIBING) }
                },
                onHeard = { heard ->
                    writer.onHeard(heard.settled, talking = heard.tail.isNotEmpty())
                    _state.update { it.copy(raw = heard.settled, live = writer.show(heard.settled), tail = heard.tail) }
                },
            )
            writing.join()
            writer.settle(captured.transcript)
            showing.cancel()
            captured
        }
        if (captured.transcript.isBlank()) {
            _state.value = DictationState(error = "Didn't catch any speech. Try again a little closer to the mic.")
            return
        }

        val language = if (config.language == Language.AUTO) {
            withContext(Dispatchers.Default) { detectLanguage(captured.transcript) }
        } else {
            config.language
        }
        var style: OutputStyle
        var failure: String? = null
        try {
            // Styles can be switched at any point until the text is ready, so check again at the end.
            do {
                style = settings.current().style
                _state.update {
                    it.copy(phase = Phase.WRITING, raw = captured.transcript, tail = "", language = language, style = style, text = "")
                }
                write(captured.transcript, style, language, writer)
            } while (settings.current().style != style)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Losing what someone just said is worse than untidy text, so keep the transcript.
            Log.e(TAG, "Rewrite failed", e)
            val clean = variants[OutputStyle.CLEAN]
            failure = if (clean != null) {
                "Couldn't write the ${_state.value.style.label} version, so here's the clean one."
            } else {
                "Couldn't tidy this one up, so here's the raw transcript."
            }
            _state.update { it.copy(text = clean ?: captured.transcript, style = OutputStyle.CLEAN) }
        }
        if (captured.problem != null && failure == null) {
            failure = "The model stopped partway, so some of this is a rougher transcript."
        }

        style = _state.value.style
        val text = _state.value.text
        // Measure against the light clean-up: a summary drops words for other reasons.
        val clean = variants[OutputStyle.CLEAN] ?: captured.transcript
        val stats = measure(captured, clean, language, terms, config.typingWpm)
        sessionId = sessions.save(
            SessionEntity(
                createdAt = startedAt,
                rawText = captured.transcript,
                cleanText = text,
                style = style,
                language = language,
                durationMs = captured.durationMs,
                spokenWords = TextStats.countWords(captured.transcript),
                wpm = stats.wpm,
                fillerCount = stats.fillersRemoved,
                vocabFixes = stats.vocabFixes,
            ),
            variants,
        )
        _state.update { it.copy(stats = stats, error = failure) }
        finish()
    }

    /**
     * Streams [style] into the state and [variants]. Always cleans up first and restyles the result:
     * asked to do both at once, a small model turns "Thursday, no, Friday" into two dates.
     */
    private suspend fun write(raw: String, style: OutputStyle, language: Language, begun: LiveWriter? = null) {
        val clean = variants[OutputStyle.CLEAN] ?: if (begun == null) {
            stream(raw, OutputStyle.CLEAN, language)
        } else {
            stream(raw.drop(begun.taken).trim(), OutputStyle.CLEAN, language, begun.clean, begun.gap)
        }
        if (style == OutputStyle.CLEAN) return
        val done = begun?.restyled(style).orEmpty()
        val rest = clean.drop(done.joinToString(LiveWriter.PARAGRAPH) { it.first }.length).trim()
        stream(rest, style, language, done.joinToString(LiveWriter.PARAGRAPH) { it.second }, LiveWriter.PARAGRAPH)
    }

    /** @param already text that comes first and is finished, followed by [gap]. */
    private suspend fun stream(
        input: String,
        style: OutputStyle,
        language: Language,
        already: String = "",
        gap: String = "",
    ): String {
        var latest = already
        if (already.isNotEmpty()) _state.update { it.copy(text = already) }
        if (input.isNotEmpty()) {
            rewriter.rewrite(input, style, language).collect { text ->
                latest = if (already.isEmpty() || text.isEmpty()) already + text else already + gap + text
                _state.update { it.copy(text = latest) }
            }
        }
        check(latest.isNotBlank()) { "The model returned nothing. Try again." }
        variants[style] = latest
        return latest
    }

    private fun measure(
        captured: Capture,
        clean: String,
        language: Language,
        terms: List<VocabTerm>,
        typingWpm: Int,
    ): SessionStats {
        val words = TextStats.countWords(captured.transcript)
        return SessionStats(
            wpm = TextStats.wordsPerMinute(words, captured.durationMs),
            fillersRemoved = Fillers.countRemoved(captured.transcript, clean, language),
            vocabFixes = VocabularyFixer.countFixes(captured.transcript, clean, terms),
            timeSavedMs = TextStats.timeSavedMs(words, captured.durationMs, typingWpm),
        )
    }

    private suspend fun finish() {
        val copy = settings.current().autoCopy
        if (copy) clipboard.copy(_state.value.text)
        haptics.complete()
        _state.update { it.copy(phase = Phase.DONE, copied = copy) }
        finished = _state.value
    }

    private suspend fun guarded(fallback: DictationState? = null, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Dictation failed", e)
            haptics.error()
            _state.update {
                val message = e.message ?: "Something went wrong. Try again."
                val missing = e is ModelMissingException
                (fallback ?: DictationState()).copy(error = message, modelMissing = missing)
            }
        }
    }

    private companion object {
        const val TAG = "Dictation"
    }
}
