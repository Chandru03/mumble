package com.mumble.app.text

import java.text.BreakIterator
import java.util.Locale

object TextChunker {
    /**
     * The model writes at most about 1,500 tokens at a time. English needs roughly 1.3 per word, but
     * accented and non-Latin words split into more, so those get shorter chunks.
     */
    private fun wordBudget(text: String): Int {
        val letters = text.count { it.isLetter() }.coerceAtLeast(1)
        val beyondAscii = text.count { it.isLetter() && it.code > 127 }.toFloat() / letters
        return if (beyondAscii < 0.02f) 650 else if (beyondAscii < 0.3f) 400 else 250
    }

    /**
     * Splits [text] at sentence ends so each piece fits the model's context window alongside its
     * own rewrite. Short text comes back as a single piece.
     */
    fun split(text: String, maxWords: Int = wordBudget(text)): List<String> {
        if (TextStats.countWords(text) <= maxWords) return listOf(text)
        val sentences = BreakIterator.getSentenceInstance(Locale.ROOT).apply { setText(text) }
        val chunks = mutableListOf<String>()
        val current = StringBuilder()
        var currentWords = 0
        var start = sentences.first()
        var end = sentences.next()
        while (end != BreakIterator.DONE) {
            for (piece in splitLongSentence(text.substring(start, end), maxWords)) {
                val words = TextStats.countWords(piece)
                if (currentWords > 0 && currentWords + words > maxWords) {
                    chunks += current.toString().trim()
                    current.clear()
                    currentWords = 0
                }
                current.append(piece)
                currentWords += words
            }
            start = end
            end = sentences.next()
        }
        if (current.isNotBlank()) chunks += current.toString().trim()
        return chunks
    }

    /**
     * How much of the start of a growing transcript can be rewritten already, or 0 if it's too soon.
     *
     * Holds back the last sentence, since the next words may change it, and never cuts right before
     * a correction such as "no, wait". Avoids [joints], where two recordings meet: a full stop there
     * may only mean that the recording was cut.
     */
    fun finishedLength(text: String, joints: Set<Int> = emptySet()): Int {
        val total = TextStats.countWords(text)
        if (total < PIECE_WORDS) return 0
        val sentences = BreakIterator.getSentenceInstance(Locale.ROOT).apply { setText(text) }
        var end = sentences.preceding(text.length)
        while (end > 0) {
            val words = TextStats.countWords(text.substring(0, end))
            if (words < PIECE_WORDS / 2) return 0
            val joint = end in joints || end - 1 in joints
            if (!(joint && total < PIECE_WORDS * 2) && !CORRECTION.containsMatchIn(text.substring(end))) return end
            end = sentences.previous()
        }
        return 0
    }

    private const val PIECE_WORDS = 40
    private val CORRECTION = Regex(
        "^\\W*(and |so |but |um,? |uh,? |oh,? )*(no|wait|sorry|actually|i mean|scratch|make that|rather|or rather|ne|palauk|tiksliau|atsiprašau)\\b",
        RegexOption.IGNORE_CASE,
    )

    /** Speech transcripts can run on for pages without a full stop. */
    private fun splitLongSentence(sentence: String, maxWords: Int): List<String> {
        if (TextStats.countWords(sentence) <= maxWords) return listOf(sentence)
        val words = BreakIterator.getWordInstance(Locale.ROOT).apply { setText(sentence) }
        val pieces = mutableListOf<String>()
        var pieceStart = 0
        var count = 0
        var start = words.first()
        var end = words.next()
        while (end != BreakIterator.DONE) {
            if (Character.isLetterOrDigit(sentence[start])) count++
            if (count >= maxWords) {
                pieces += sentence.substring(pieceStart, end)
                pieceStart = end
                count = 0
            }
            start = end
            end = words.next()
        }
        if (pieceStart < sentence.length) pieces += sentence.substring(pieceStart)
        return pieces
    }
}
