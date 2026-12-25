package com.mumble.app.dictation

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.mumble.app.container
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Keeps the process in the foreground from the moment recording starts until the text is ready, so
 * switching apps or turning the screen off doesn't silence the microphone or freeze the model.
 */
class RecordingService : Service() {
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private var watcher: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> container.stopListening()
            ACTION_COPY -> {
                container.liveScene().result.takeIf { it.isNotEmpty() }?.let(container.clipboard::copy)
                getSystemService(NotificationManager::class.java).cancel(DONE_ID)
            }
            else -> return listen()
        }
        // A button on a finished card starts the service just for this.
        if (watcher?.isActive != true) stopSelf(startId)
        return START_NOT_STICKY
    }

    private fun listen(): Int {
        val manager = getSystemService(NotificationManager::class.java)
        val notification = LiveNotification(this)
        val first = container.liveScene()
        manager.cancel(DONE_ID)
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification.build(first),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
        } catch (e: Exception) {
            // Without microphone permission, or from the background. Recording still works on screen.
            Log.w("RecordingService", "Can't run in the foreground", e)
            stopSelf()
            return START_NOT_STICKY
        }
        watcher?.cancel()
        watcher = scope.launch {
            val live = launch { follow(notification, first) }
            container.busy.first { !it }
            live.cancelAndJoin()
            val scene = container.liveScene()
            // Inside the app the result is already on screen.
            val away = !ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            if (away && scene.stage == LiveScene.Stage.DONE && scene.result.isNotEmpty()) {
                manager.notify(DONE_ID, notification.build(scene))
            }
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /**
     * Shows a new stage at once, and a new word count only now and then: One UI rebuilds the card,
     * chip and pill on every update. The timer runs by itself.
     */
    private suspend fun follow(notification: LiveNotification, first: LiveScene) {
        val power = getSystemService(PowerManager::class.java)
        val manager = getSystemService(NotificationManager::class.java)
        var shown = first
        var shownAt = SystemClock.elapsedRealtime()
        while (true) {
            delay(if (power.isInteractive) CHECK_MS else DARK_CHECK_MS)
            val scene = container.liveScene()
            if (scene == shown || scene.stage == LiveScene.Stage.DONE) continue
            val now = SystemClock.elapsedRealtime()
            if (scene.stage != shown.stage || now - shownAt >= FACTS_MS) {
                manager.notify(NOTIFICATION_ID, notification.build(scene))
                shown = scene
                shownAt = now
            }
        }
    }

    companion object {
        private const val NOTIFICATION_ID = 1
        private const val DONE_ID = 2

        private const val CHECK_MS = 250L
        private const val DARK_CHECK_MS = 2_000L
        private const val FACTS_MS = 5_000L
        const val ACTION_STOP = "com.mumble.app.STOP"
        const val ACTION_COPY = "com.mumble.app.COPY"

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, RecordingService::class.java))
            } catch (e: IllegalStateException) {
                Log.w("RecordingService", "Not allowed to start from the background", e)
            }
        }
    }
}
