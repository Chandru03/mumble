package com.mumble.app.text

/** A term the user wants spelled exactly this way, plus optional "sounds like" mishearings. */
data class VocabTerm(val term: String, val soundsLike: List<String> = emptyList())

object VocabularyFixer {
    private fun wordRegex(phrase: String, ignoreCase: Boolean): Regex {
        val options = if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()
        return Regex("(?<![\\p{L}\\p{M}\\p{N}])${Regex.escape(phrase)}(?![\\p{L}\\p{M}\\p{N}])", options)
    }

    /** "LiteRT" or "GPT4" can only be the term; "Apple" could be fruit, so leave that to the model. */
    private fun hasDistinctiveCasing(term: String) = term.drop(1).any { it.isUpperCase() || it.isDigit() }

    /** Safety net after the model: applies spellings that don't need any judgement. */
    fun apply(text: String, terms: List<VocabTerm>): String = terms.fold(text) { acc, entry ->
        val heardAs = entry.soundsLike.map { it.trim() }.filter { it.isNotEmpty() }
        if (heardAs.isEmpty() && !hasDistinctiveCasing(entry.term)) return@fold acc
        // One pass, longest first, with the right spelling included: otherwise "Nowak" as a mishearing
        // of "Łukasz Nowak" would match inside a name that's already correct and double it.
        val any = (heardAs + entry.term).distinct().sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }
        val pattern = Regex("(?<![\\p{L}\\p{M}\\p{N}])(?:$any)(?![\\p{L}\\p{M}\\p{N}])", RegexOption.IGNORE_CASE)
        pattern.replace(acc) { match ->
            val justTheTerm = match.value.equals(entry.term, ignoreCase = true) && !hasDistinctiveCasing(entry.term)
            if (justTheTerm) match.value else entry.term
        }
    }

    /** How many times a custom spelling shows up in [output] that wasn't already right in [raw]. */
    fun countFixes(raw: String, output: String, terms: List<VocabTerm>): Int = terms.sumOf { entry ->
        val exact = wordRegex(entry.term, ignoreCase = false)
        (exact.findAll(output).count() - exact.findAll(raw).count()).coerceAtLeast(0)
    }
}
