package com.mumble.app

import android.app.Notification
import android.app.NotificationManager
import android.widget.Chronometer
import android.widget.RemoteViews
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mumble.app.dictation.LiveNotification
import com.mumble.app.dictation.LiveScene
import com.mumble.app.dictation.LiveScene.Stage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LiveCardTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val live = LiveNotification(context, oneUi = true)

    private fun Notification.info(name: String) = extras.getCharSequence("android.ongoingActivityNoti.$name")?.toString()

    /** One UI casts the outermost view to a clock and looks it up by its tag. */
    @Test fun theClockIsWhatOneUiLooksFor() {
        val posted = live.build(LiveScene(Stage.LISTENING, listOf("31 words")))
        assertEquals("Listening · 31 words", posted.info("secondaryInfo"))
        val views = posted.extras.getParcelable("android.ongoingActivityNoti.chronometerRemoteView", RemoteViews::class.java)!!
        instrumentation.runOnMainSync {
            val clock = views.apply(context, null)
            assertTrue(clock is Chronometer)
            assertEquals(clock, clock.findViewWithTag(posted.info("chronometerRemoteViewTag")))
        }
    }

    /** The system draws the button, from its own process and with its own resources. */
    @Test fun theSystemCanDrawEveryButton() {
        val system = context.createPackageContext("com.android.systemui", 0)
        for (scene in listOf(LiveScene(Stage.LISTENING), LiveScene(Stage.DONE), LiveScene(Stage.DONE, copied = true))) {
            val icon = live.build(scene).actions.single().getIcon()
            assertEquals(context.packageName, icon.resPackage)
            assertNotNull("$scene", icon.loadDrawable(system))
        }
    }

    /** With this set, One UI's lock screen pill drops the line under the clock. */
    @Test fun thePillKeepsItsSecondLine() {
        val extras = live.build(LiveScene(Stage.LISTENING)).extras
        assertFalse(extras.containsKey("android.ongoingActivityNoti.nowbarChronometerPosition"))
        assertEquals("Listening", extras.getCharSequence("android.ongoingActivityNoti.secondaryInfo").toString())
    }

    @Test fun whatWasSaidIsNeverShown() {
        val done = live.build(LiveScene(Stage.DONE, listOf("2 words"), copied = true, result = "secret plan"))
        assertEquals("Copied", done.info("primaryInfo"))
        assertEquals("2 words", done.info("secondaryInfo"))
        assertFalse(done.extras.keySet().any { "secret" in done.extras.get(it).toString() })
    }

    @Test fun theSystemAcceptsIt() {
        val manager = context.getSystemService(NotificationManager::class.java)
        try {
            for (stage in Stage.entries) {
                manager.notify(99, live.build(LiveScene(stage, listOf("31 words"))))
                Thread.sleep(400)
                assertNotNull("$stage", manager.activeNotifications.firstOrNull { it.id == 99 })
            }
        } finally {
            manager.cancel(99)
        }
    }
}
