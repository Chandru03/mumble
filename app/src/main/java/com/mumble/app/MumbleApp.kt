package com.mumble.app

import android.app.Application
import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.mumble.app.audio.Microphones
import com.mumble.app.audio.microphone
import com.mumble.app.data.MumbleDatabase
import com.mumble.app.data.SessionRepository
import com.mumble.app.data.SettingsRepository
import com.mumble.app.data.VocabularyRepository
import com.mumble.app.dictation.DictationController
import com.mumble.app.dictation.LiveRecognizer
import com.mumble.app.dictation.RecordingService
import com.mumble.app.dictation.SpeechCapture
import com.mumble.app.dictation.VoiceEditController
import com.mumble.app.llm.GeminiClient
import com.mumble.app.llm.ModelManager
import com.mumble.app.llm.Rewriter
import com.mumble.app.speech.SpeechEngine
import com.mumble.app.triggers.Clipboard
import com.mumble.app.triggers.Haptics
import com.mumble.app.dictation.LiveScene
import com.mumble.app.text.TextStats
import com.mumble.app.ui.components.formatDuration
import com.mumble.app.dictation.Phase
import com.mumble.app.triggers.LanguageDetector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MumbleApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(ModelLifecycle(container))
    }
}

val Context.container: AppContainer get() = (applicationContext as MumbleApp).container

/** Hand-wired dependencies. Everything here lives as long as the process. */
class AppContainer(app: Application) {
    // Main-confined so controller state has a single writer; heavy work switches dispatcher itself.
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val settings = SettingsRepository(app, scope)
    private val database = MumbleDatabase.create(app)
    val sessions = SessionRepository(database.sessions())
    val vocabulary = VocabularyRepository(database.vocabulary())

    val models = ModelManager(app, settings, scope)
    val rewriter = Rewriter(models, GeminiClient(app, settings), settings, vocabulary)
    val microphones = Microphones(app) { settings.current().mic }
    val live = LiveRecognizer(app)
    val detector = LanguageDetector(app)
    val speech = SpeechEngine({ models.modelsDir }, scope, detector::detect)
    val capture = SpeechCapture(microphone(app, microphones), models, live::listen, speech, detector::detect)

    val clipboard = Clipboard(app)
    private val haptics = Haptics(app, settings)

    val dictation = DictationController(
        scope, capture, rewriter, models, sessions, vocabulary, settings,
        detector::detect, clipboard, haptics,
        onBusy = { RecordingService.start(app) },
    )
    val voiceEdit = voiceEditor(app)

    /** For text sent from other apps, kept apart so it can't overwrite what's in the Voice edit tab. */
    val selectionEdit = voiceEditor(app)

    private fun voiceEditor(app: Application) = VoiceEditController(
        scope, capture, rewriter, models, vocabulary, settings, clipboard, haptics,
        onBusy = { RecordingService.start(app) },
    )

    val busy: Flow<Boolean> = combine(dictation.state, voiceEdit.state, selectionEdit.state) { a, b, c ->
        a.phase.isBusy || b.phase.isBusy || c.phase.isBusy
    }
        .distinctUntilChanged()

    /** What's being said, written or finished right now, wherever in the app that is. */
    fun liveScene(): LiveScene {
        fun stage(phase: Phase) = when {
            phase == Phase.LISTENING -> LiveScene.Stage.LISTENING
            phase.isBusy -> LiveScene.Stage.WRITING
            else -> LiveScene.Stage.DONE
        }
        val edit = listOf(voiceEdit, selectionEdit).map { it.state.value }.firstOrNull { it.phase.isBusy }
        if (edit != null) return LiveScene(stage(edit.phase), listOf("Voice edit"))
        val state = dictation.state.value
        val stage = stage(state.phase)
        val words = TextStats.countWords(state.text.takeIf { stage == LiveScene.Stage.DONE } ?: state.raw)
        return LiveScene(
            stage = stage,
            facts = listOfNotNull(
                (if (words == 1) "1 word" else "$words words").takeIf { words > 0 },
                state.style.label.takeIf { stage == LiveScene.Stage.WRITING },
                state.stats?.takeIf { stage == LiveScene.Stage.DONE && it.timeSavedMs >= 60_000 }
                    ?.let { "${formatDuration(it.timeSavedMs)} saved" },
            ),
            copied = state.copied,
            result = if (stage == LiveScene.Stage.DONE) state.text else "",
        )
    }

    fun stopListening() {
        dictation.stop()
        voiceEdit.stop()
        selectionEdit.stop()
    }
}

/** Has the model ready while the app is in use and gives its memory back once it isn't. */
private class ModelLifecycle(private val container: AppContainer) : DefaultLifecycleObserver {
    private var unload: Job? = null

    override fun onStart(owner: LifecycleOwner) {
        unload?.cancel()
        container.models.warmUp()
        container.scope.launch {
            container.speech.warmUp(container.settings.current().language)
            container.live.refresh()
        }
    }

    override fun onStop(owner: LifecycleOwner) {
        unload = container.scope.launch {
            container.busy.first { !it }
            delay(KEEP_WARM_MS)
            container.models.unload()
            container.speech.unload()
        }
    }

    private companion object {
        const val KEEP_WARM_MS = 5 * 60_000L
    }
}
