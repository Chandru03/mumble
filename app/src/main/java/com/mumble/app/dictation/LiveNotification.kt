package com.mumble.app.dictation

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.graphics.drawable.IconCompat
import com.mumble.app.MainActivity
import com.mumble.app.R

/** What a dictation looks like from outside the app. */
data class LiveScene(
    val stage: Stage,
    /** Such as "128 words". */
    val facts: List<String> = emptyList(),
    val copied: Boolean = false,
    /** The finished text, for the share and copy buttons. It's never shown: anyone can see a lock screen. */
    val result: String = "",
) {
    enum class Stage { LISTENING, WRITING, DONE }
}

/**
 * The live card, the lock screen pill and the status bar chip: a timer, one line of facts and one button.
 *
 * It's an Android Live Update. One UI has its own version of those, with a layout made for recorders
 * that keeps the timer running by itself, so nothing is sent while nothing changes.
 */
class LiveNotification(private val context: Context, private val oneUi: Boolean = isSamsung) {
    private val startedAt = System.currentTimeMillis()
    private val startedAtBoot = SystemClock.elapsedRealtime()

    init {
        val manager = context.getSystemService(NotificationManager::class.java)
        // A channel's lock screen setting can't be changed once it exists, so this one replaced "recording".
        manager.deleteNotificationChannel("recording")
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.recording_channel), NotificationManager.IMPORTANCE_LOW)
                .apply { lockscreenVisibility = Notification.VISIBILITY_PUBLIC },
        )
    }

    private val open = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
    )

    private fun service(action: String) = PendingIntent.getService(
        context, action.hashCode(), Intent(context, RecordingService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE,
    )

    fun build(scene: LiveScene): Notification {
        val listening = scene.stage == LiveScene.Stage.LISTENING
        val done = scene.stage == LiveScene.Stage.DONE
        val status = context.getString(
            when (scene.stage) {
                LiveScene.Stage.LISTENING -> R.string.live_listening
                LiveScene.Stage.WRITING -> R.string.live_writing
                LiveScene.Stage.DONE -> if (scene.copied) R.string.live_copied else R.string.live_ready
            },
        )
        val facts = scene.facts.joinToString(SEPARATOR)
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_mumble)
            .setColor(ACCENT)
            .setContentTitle(status)
            .setContentText(facts.ifEmpty { null })
            .setContentIntent(open)
            .setOngoing(!done)
            .setAutoCancel(done)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setRequestPromotedOngoing(!done)
            .setWhen(startedAt)
            .setShowWhen(listening)
            .setUsesChronometer(listening)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        when {
            listening -> builder.addAction(action(R.drawable.ic_stop, R.string.recording_stop, service(RecordingService.ACTION_STOP)))
            done && scene.copied -> builder.addAction(action(R.drawable.ic_share, R.string.live_share, share(scene.result)))
            done -> builder.addAction(action(R.drawable.ic_content_copy, R.string.live_copy, service(RecordingService.ACTION_COPY)))
        }
        if (done) builder.setTimeoutAfter(DONE_MS)
        if (oneUi) builder.addExtras(oneUi(listening, status, facts))
        return builder.build()
    }

    /**
     * One UI shows the icon alone. It has to name this app as its source: given only a resource
     * number, One UI looks among its own pictures and leaves the button blank.
     */
    private fun action(icon: Int, title: Int, intent: PendingIntent) =
        NotificationCompat.Action.Builder(IconCompat.createWithResource(context, icon), context.getString(title), intent).build()

    /** What One UI reads for its live card, chip and Now Bar. */
    private fun oneUi(listening: Boolean, status: String, facts: String) = Bundle().apply {
        fun key(name: String) = "android.ongoingActivityNoti.$name"
        val icon = Icon.createWithResource(context, R.drawable.ic_mumble)
        putInt(key("style"), 1)
        putParcelable(key("nowbarIcon"), icon)
        putParcelable(key("chipIcon"), icon)
        putInt(key("chipBgColor"), ACCENT)
        putInt(key("actionType"), ICON_BUTTONS)
        putInt(key("actionPrimarySet"), 0)
        putIntegerArrayList(key("actionBgColor"), arrayListOf(ACCENT))
        putCharSequence(key("primaryInfo"), status)
        if (listening) {
            // The running clock takes the place of the title, so the status moves to the second line.
            putCharSequence(key("secondaryInfo"), listOf(status, facts).filter { it.isNotEmpty() }.joinToString(SEPARATOR))
            val clock = RemoteViews(context.packageName, R.layout.live_clock)
            clock.setChronometer(R.id.live_clock, startedAtBoot, null, true)
            putParcelable(key("chronometerRemoteView"), clock)
            putString(key("chronometerRemoteViewTag"), CLOCK_TAG)
            putInt(key("chronometerRemoteViewPosition"), AS_TITLE)
            // Setting nowbarChronometerPosition as well would leave only the clock on the lock screen.
        } else {
            putCharSequence(key("secondaryInfo"), facts)
            putCharSequence(key("chipExpandedText"), status)
        }
    }

    private fun share(text: String): PendingIntent {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        return PendingIntent.getActivity(
            context, 1, Intent.createChooser(send, null), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    companion object {
        private const val CHANNEL = "live"
        private const val SEPARATOR = " · "
        private const val ACCENT = 0xFF3577C2.toInt()
        private const val DONE_MS = 60_000L
        private const val ICON_BUTTONS = 0
        private const val AS_TITLE = 1

        /** The same as in live_clock.xml. */
        const val CLOCK_TAG = "mumble_clock"

        private val isSamsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true)
    }
}
