package com.mumble.app.dictation

import android.util.Log
import com.mumble.app.data.SettingsRepository
import com.mumble.app.data.VocabularyRepository
import com.mumble.app.llm.ModelManager
import com.mumble.app.llm.ModelMissingException
import com.mumble.app.llm.Rewriter
import com.mumble.app.triggers.Clipboard
import com.mumble.app.triggers.Haptics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class VoiceEditState(
    val phase: Phase = Phase.IDLE,
    val document: String = "",
    /** What the user asked for, as heard. */
    val command: String = "",
    val undo: List<String> = emptyList(),
    val copied: Boolean = false,
    val error: String? = null,
    val modelMissing: Boolean = false,
)

/** "Make this shorter and friendlier": records a spoken instruction and applies it to some text. */
class VoiceEditController(
    private val scope: CoroutineScope,
    private val capture: SpeechCapture,
    private val rewriter: Rewriter,
    private val models: ModelManager,
    private val vocabulary: VocabularyRepository,
    private val settings: SettingsRepository,
    private val clipboard: Clipboard,
    private val haptics: Haptics,
    private val onBusy: () -> Unit,
) {
    private val _state = MutableStateFlow(VoiceEditState())
    val state: StateFlow<VoiceEditState> = _state.asStateFlow()

    private var job: Job? = null
    private var stopSignal: CompletableDeferred<Unit>? = null

    /** Replaces the working text, for example with something pasted or sent from another app. */
    fun load(text: String) {
        job?.cancel()
        _state.value = VoiceEditState(document = text)
    }

    fun onTyped(text: String) {
        if (!_state.value.phase.isBusy) _state.update { it.copy(document = text, copied = false) }
    }

    /** Starts listening for an instruction. An empty [selection] means the whole text. */
    fun start(selection: IntRange?): Boolean {
        val before = _state.value
        if (before.phase.isBusy || before.document.isBlank() || !capture.isFree) return false
        val stop = CompletableDeferred<Unit>().also { stopSignal = it }
        _state.update { it.copy(phase = Phase.LISTENING, command = "", copied = false, error = null) }
        job = scope.launch(start = CoroutineStart.LAZY) { guarded(before.document) { edit(before.document, selection, stop) } }.also {
            capture.claim(it)
            it.start()
        }
        onBusy()
        return true
    }

    fun stop() {
        stopSignal?.complete(Unit)
    }

    fun cancel() {
        job?.cancel()
        _state.update { current ->
            // Only a half-written edit needs rolling back.
            val restored = if (current.phase == Phase.WRITING) current.undo.lastOrNull() else null
            current.copy(
                phase = Phase.IDLE,
                command = "",
                document = restored ?: current.document,
                undo = if (restored != null) current.undo.dropLast(1) else current.undo,
            )
        }
    }

    fun undo() = _state.update { current ->
        val previous = current.undo.lastOrNull()
        if (previous == null || current.phase.isBusy) return@update current
        current.copy(phase = Phase.IDLE, document = previous, undo = current.undo.dropLast(1), command = "", copied = false)
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    private suspend fun edit(original: String, selection: IntRange?, stop: CompletableDeferred<Unit>) {
        val config = settings.current()
        if (!models.fileFor(config.model).exists()) throw ModelMissingException(config.model)
        models.warmUp()
        haptics.start()
        val captured = capture.run(
            language = config.language,
            vocabulary = vocabulary.terms(),
            stop = stop,
            onListeningEnded = {
                haptics.stop()
                _state.update { it.copy(phase = Phase.TRANSCRIBING) }
            },
            onHeard = { heard -> _state.update { it.copy(command = heard.all) } },
        )
        if (captured.transcript.isBlank()) {
            _state.update { it.copy(phase = Phase.IDLE, error = "Didn't catch an instruction. Try again.") }
            return
        }

        val range = selection?.takeIf { !it.isEmpty() && it.last < original.length } ?: original.indices
        val head = original.substring(0, range.first)
        val tail = original.substring(range.last + 1)
        _state.update { it.copy(phase = Phase.WRITING, command = captured.transcript, undo = it.undo + original) }
        var edited = ""
        rewriter.edit(original.substring(range), captured.transcript).collect { text ->
            edited = text
            _state.update { it.copy(document = head + text + tail) }
        }
        check(edited.isNotBlank()) { "The edit came back empty. Try saying it another way." }

        if (config.autoCopy) clipboard.copy(head + edited + tail)
        haptics.complete()
        _state.update { it.copy(phase = Phase.DONE, copied = config.autoCopy) }
    }

    private suspend fun guarded(original: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("VoiceEdit", "Edit failed", e)
            haptics.error()
            _state.update {
                it.copy(
                    phase = Phase.IDLE,
                    document = original,
                    undo = if (it.undo.lastOrNull() == original) it.undo.dropLast(1) else it.undo,
                    error = e.message ?: "Something went wrong. Try again.",
                    modelMissing = e is ModelMissingException,
                )
            }
        }
    }
}
