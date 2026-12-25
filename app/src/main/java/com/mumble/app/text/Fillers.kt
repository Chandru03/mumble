package com.mumble.app.text

import com.mumble.app.model.Language

/**
 * Per-language filler words. The lists are separate on purpose: "um" is a filler in English but a
 * real word in German and Portuguese, and "er" means "he" in German.
 *
 * [Set.hard] words are never meaningful. [Set.soft] words ("like", "you know") often are, so they
 * only count as removed when the cleaned text dropped them.
 */
object Fillers {
    class Set(hard: List<String>, soft: List<String>) {
        val hard = matchers(hard)
        val soft = matchers(soft)

        private fun matchers(phrases: List<String>): List<Regex> {
            // \b is ASCII-minded; these lookarounds also hold for Lithuanian letters.
            return phrases.map { phrase ->
                val body = Regex.escape(phrase).replace(" ", "\\E\\s+\\Q")
                Regex("(?<![\\p{L}\\p{M}\\p{N}])$body(?![\\p{L}\\p{M}\\p{N}])", RegexOption.IGNORE_CASE)
            }
        }
    }

    private val english = Set(
        hard = listOf("um", "umm", "uh", "uhh", "uhm", "er", "erm", "hmm", "mhm", "ah"),
        soft = listOf("like", "you know", "I mean", "sort of", "kind of", "basically", "actually", "literally"),
    )

    private val byLanguage = mapOf(
        Language.ENGLISH to english,
        Language.LITHUANIAN to Set(listOf("ee", "em", "mmm", "aa"), listOf("žinai", "nu", "ta prasme", "vat")),
    )

    fun forLanguage(language: Language): Set = byLanguage[language] ?: english

    /**
     * Fillers present in [raw] and gone from [output], which should be the light clean-up: a summary
     * drops "like" along with whole sentences, and that isn't filler removal.
     */
    fun countRemoved(raw: String, output: String, language: Language): Int {
        val set = forLanguage(language)
        return (set.hard + set.soft).sumOf { (it.findAll(raw).count() - it.findAll(output).count()).coerceAtLeast(0) }
    }

    /** Ranges of never-meaningful fillers in [raw], for striking them through in the Raw view. */
    fun hardRanges(raw: String, language: Language): List<IntRange> =
        forLanguage(language).hard.flatMap { m -> m.findAll(raw).map { it.range } }.sortedBy { it.first }
}
