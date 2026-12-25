package com.mumble.app.triggers

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.VibrationEffect
import android.os.VibratorManager
import com.mumble.app.model.Language
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextLanguage
import com.mumble.app.data.SettingsRepository

class Clipboard(private val context: Context) {
    fun copy(text: String) {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Mumble", text))
    }
}

/** Short, distinct ticks for start, stop and done. Works with the screen off or from other apps. */
class Haptics(context: Context, private val settings: SettingsRepository) {
    private val vibrator = context.getSystemService(VibratorManager::class.java).defaultVibrator

    fun start() = play(VibrationEffect.EFFECT_CLICK)
    fun stop() = play(VibrationEffect.EFFECT_TICK)
    fun complete() = play(VibrationEffect.EFFECT_DOUBLE_CLICK)
    fun error() = play(VibrationEffect.EFFECT_HEAVY_CLICK)

    private fun play(effect: Int) {
        if (settings.state.value.haptics) vibrator.vibrate(VibrationEffect.createPredefined(effect))
    }
}

/** On-device language identification that ships with Android. */
class LanguageDetector(private val context: Context) {
    fun detect(text: String): Language = runCatching {
        val classifier = context.getSystemService(TextClassificationManager::class.java).textClassifier
        val result = classifier.detectLanguage(TextLanguage.Request.Builder(text).build())
        // Most likely first; skip any that Mumble doesn't offer.
        (0 until result.localeHypothesisCount).firstNotNullOfOrNull { Language.fromCode(result.getLocale(it).language) }
    }.getOrNull() ?: Language.AUTO
}

fun Context.shareText(text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    startActivity(Intent.createChooser(send, null))
}
