package com.mumble.app.text

/**
 * Joins two transcripts of the same speech: a quick, rough one that's always up to date, and an
 * accurate one that arrives a sentence at a time. Shows the accurate text followed by the rough
 * words it hasn't reached yet.
 */
class LiveMerge {
    private var live = ""
    private var covered = 0 // How much of [live] the accurate transcript already includes.

    var settled = ""
        private set

    /** Rough words that come after [settled]. */
    val tail: String get() = live.drop(covered).trim()

    fun onLive(text: String) {
        live = text
    }

    /** Adds the accurate version of the next stretch of speech. */
    fun onSettled(text: String) {
        settled = join(settled, text)
        covered = (covered + matchLength(text, live.drop(covered))).coerceAtMost(live.length)
    }

    /** Whether [text] is plausibly the same speech as the rough words waiting to be checked. */
    fun agrees(text: String): Boolean = match(text, live.drop(covered)).difference < MAX_DIFFERENCE

    /** Forgets the rough words, keeping what is settled. */
    fun reset() {
        live = ""
        covered = 0
    }

    /** Accepts the rough words as they are, for when the accurate version isn't coming. */
    fun acceptTail() {
        settled = join(settled, tail)
        covered = live.length
    }

    companion object {
        fun join(a: String, b: String) = if (a.isEmpty() || b.isEmpty()) a + b else "$a $b"

        /**
         * How much of the start of [rough] says the same as [accurate]: the prefix with the smallest
         * edit distance. Compares letters rather than words, since "Kubernetes" may be "cuber needs".
         */
        fun matchLength(accurate: String, rough: String): Int = match(accurate, rough).length

        /** @param difference 0 for the same letters, 1 for nothing in common. */
        private class Match(val length: Int, val difference: Float)

        private const val MAX_DIFFERENCE = 0.6f

        private fun match(accurate: String, rough: String): Match {
            val target = accurate.filter { it.isLetterOrDigit() }.lowercase()
            if (target.isEmpty() || rough.isEmpty()) return Match(0, if (target.isEmpty()) 0f else 1f)
            val letters = ArrayList<Int>() // Position in [rough] of each letter we compare.
            for (i in rough.indices) {
                if (rough[i].isLetterOrDigit()) letters += i
                if (letters.size >= target.length * 2 + 20) break
            }
            var previous = IntArray(letters.size + 1) { it }
            var current = IntArray(letters.size + 1)
            for (i in 1..target.length) {
                current[0] = i
                for (j in 1..letters.size) {
                    val same = target[i - 1] == rough[letters[j - 1]].lowercaseChar()
                    current[j] = minOf(previous[j - 1] + if (same) 0 else 1, previous[j] + 1, current[j - 1] + 1)
                }
                previous = current.also { current = previous }
            }
            // Only stop at the end of a word, or a half-matched one would be left behind on screen.
            // Languages written without spaces have no such ends, so anywhere will do.
            val spaced = rough.any { it.isWhitespace() }
            fun endsWord(count: Int): Boolean {
                if (!spaced || count == 0) return true
                val after = letters[count - 1] + 1
                return after >= rough.length || !(rough[after].isLetterOrDigit() || rough[after] in "'’")
            }
            val best = (0..letters.size).filter(::endsWord).minBy { previous[it] }
            return Match(if (best == 0) 0 else letters[best - 1] + 1, previous[best].toFloat() / target.length)
        }
    }
}
