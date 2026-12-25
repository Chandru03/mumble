package com.mumble.app

import com.mumble.app.data.SearchQuery
import com.mumble.app.llm.Prompts
import com.mumble.app.model.Language
import com.mumble.app.text.Fillers
import com.mumble.app.text.TextChunker
import com.mumble.app.text.TextStats
import com.mumble.app.text.VocabTerm
import com.mumble.app.text.VocabularyFixer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextTest {
    @Test fun `counts fillers that were removed`() {
        val raw = "Um, so I was, like, thinking, uh, you know, we should go. Um."
        assertEquals(5, Fillers.countRemoved(raw, "So I was thinking we should go.", Language.ENGLISH))
    }

    @Test fun `a meaningful like that survives is not a removed filler`() {
        assertEquals(1, Fillers.countRemoved("I like, like, tea", "I like tea", Language.ENGLISH))
    }

    @Test fun `fillers inside words do not count`() {
        assertEquals(0, Fillers.countRemoved("The umbrella summit", "x", Language.ENGLISH))
    }

    @Test fun `Lithuanian has its own fillers`() {
        assertEquals(2, Fillers.countRemoved("Ee, tai, mmm, susitinkam rytoj", "Susitinkam rytoj", Language.LITHUANIAN))
        assertEquals(0, Fillers.countRemoved("Emilija eina namo", "x", Language.LITHUANIAN))
    }

    @Test fun `counts words and speed`() {
        assertEquals(5, TextStats.countWords("Hello, it's 3 o'clock now!"))
        assertEquals(0, TextStats.countWords("  … "))
        assertEquals(150, TextStats.wordsPerMinute(75, 30_000))
        assertEquals(0, TextStats.wordsPerMinute(3, 100))
    }

    @Test fun `time saved compares with typing and never goes negative`() {
        assertEquals(60_000, TextStats.timeSavedMs(words = 80, durationMs = 60_000, typingWpm = 40))
        assertEquals(0, TextStats.timeSavedMs(words = 1, durationMs = 60_000, typingWpm = 40))
    }

    @Test fun `vocabulary fixes distinctive casing and mishearings`() {
        val terms = listOf(VocabTerm("LiteRT"), VocabTerm("Kubernetes", listOf("cooper netties")), VocabTerm("Apple"))
        val fixed = VocabularyFixer.apply("litert runs on cooper netties, not an apple", terms)
        assertEquals("LiteRT runs on Kubernetes, not an apple", fixed)
        assertEquals(2, VocabularyFixer.countFixes("litert on cooper netties", fixed, terms))
    }

    @Test fun `vocabulary terms with regex characters are taken literally`() {
        assertEquals("Use C++20 \$now", VocabularyFixer.apply("Use c++20 \$now", listOf(VocabTerm("C++20"))))
    }

    @Test fun `long text is split without losing words`() {
        val text = (1..400).joinToString(" ") { "Sentence number $it ends here." }
        val chunks = TextChunker.split(text, maxWords = 300)
        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { TextStats.countWords(it) <= 300 })
        assertEquals(text, chunks.joinToString(" "))
    }

    @Test fun `a transcript with no punctuation still splits`() {
        val text = (1..1000).joinToString(" ") { "word$it" }
        val chunks = TextChunker.split(text, maxWords = 300)
        assertTrue(chunks.all { TextStats.countWords(it) <= 300 })
        assertEquals(1000, chunks.sumOf { TextStats.countWords(it) })
    }

    @Test fun `tidies packaging the model sometimes adds`() {
        assertEquals("Hi there.", Prompts.tidy("Here is the cleaned text:\n\nHi there."))
        assertEquals("Hi there.", Prompts.tidy("<transcript>\nHi there.</transcript>"))
        assertEquals("Here is the plan. We go: now.", Prompts.tidy("Here is the plan. We go: now."))
    }

    @Test fun `recognises silence`() {
        assertTrue(Prompts.isNoSpeech("[no speech]"))
        assertTrue(Prompts.isNoSpeech("  "))
        assertFalse(Prompts.isNoSpeech("No speech is perfect"))
    }

    @Test fun `search builds a safe prefix match`() {
        assertEquals("\"meet*\" \"tues*\"", SearchQuery.toFtsMatch("meet tues"))
        assertEquals("\"a*\" \"OR*\" \"b*\"", SearchQuery.toFtsMatch("a\" OR -b*"))
        assertNull(SearchQuery.toFtsMatch("会議"))
        assertNull(SearchQuery.toFtsMatch("?!"))
    }
}
