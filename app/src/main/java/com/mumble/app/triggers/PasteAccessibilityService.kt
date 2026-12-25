package com.mumble.app.triggers

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.delay

/**
 * Types finished dictation into whatever text field has focus. It reacts to no events and reads
 * nothing on its own; it only looks for the focused field at the moment Mumble has text to insert.
 */
class PasteAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    /** Waits briefly for the previous app to get focus back, then inserts [text] at the cursor. */
    private suspend fun insert(text: String, clipboardHoldsText: Boolean): Boolean {
        repeat(FOCUS_ATTEMPTS) {
            val field = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (field != null && field.isEditable && field.packageName != packageName) {
                if (field.isPassword) return false
                if (clipboardHoldsText && field.performAction(AccessibilityNodeInfo.ACTION_PASTE)) return true
                return field.setTextAtCursor(text)
            }
            delay(FOCUS_POLL_MS)
        }
        return false
    }

    private fun AccessibilityNodeInfo.setTextAtCursor(text: String): Boolean {
        val existing = if (isShowingHintText) "" else this.text?.toString().orEmpty()
        val start = textSelectionStart.takeIf { it in 0..existing.length } ?: existing.length
        val end = textSelectionEnd.takeIf { it in start..existing.length } ?: start
        val updated = existing.replaceRange(start, end, text)
        val arguments = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, updated)
        }
        return performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
    }

    companion object {
        private const val FOCUS_ATTEMPTS = 15
        private const val FOCUS_POLL_MS = 100L

        @Volatile private var instance: PasteAccessibilityService? = null

        suspend fun paste(text: String, clipboardHoldsText: Boolean): Boolean =
            instance?.insert(text, clipboardHoldsText) ?: false

        fun isEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ).orEmpty()
            val self = ComponentName(context, PasteAccessibilityService::class.java)
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == self }
        }
    }
}
