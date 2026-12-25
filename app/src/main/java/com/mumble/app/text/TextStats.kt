package com.mumble.app.text

import java.text.BreakIterator
import java.util.Locale
import kotlin.math.roundToInt

object TextStats {
    /** Word count that also works for languages written without spaces. */
    fun countWords(text: String, locale: Locale = Locale.ROOT): Int {
        if (text.isBlank()) return 0
        val words = BreakIterator.getWordInstance(locale).apply { setText(text) }
        var count = 0
        var start = words.first()
        var end = words.next()
        while (end != BreakIterator.DONE) {
            if ((start until end).any { Character.isLetterOrDigit(text[it]) }) count++
            start = end
            end = words.next()
        }
        return count
    }

    fun wordsPerMinute(words: Int, durationMs: Long): Int =
        if (durationMs < 500) 0 else (words * 60_000.0 / durationMs).roundToInt()

    /** Time typing [words] would have taken, minus the time spent speaking. Never negative. */
    fun timeSavedMs(words: Int, durationMs: Long, typingWpm: Int): Long =
        (words * 60_000L / typingWpm.coerceAtLeast(1) - durationMs).coerceAtLeast(0)
}
