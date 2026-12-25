package com.mumble.app

import com.mumble.app.audio.FRAME_SAMPLES
import com.mumble.app.audio.MicKind
import com.mumble.app.audio.MicPicker
import com.mumble.app.audio.SAMPLE_RATE
import com.mumble.app.audio.AudioSource
import com.mumble.app.dictation.Heard
import com.mumble.app.dictation.LiveWords
import com.mumble.app.dictation.LiveWriter
import com.mumble.app.dictation.SpeechCapture
import com.mumble.app.llm.Prompts
import com.mumble.app.llm.TextGenerator
import com.mumble.app.model.Language
import com.mumble.app.model.OutputStyle
import com.mumble.app.speech.Ears
import com.mumble.app.text.LiveMerge
import com.mumble.app.text.TextChunker
import com.mumble.app.text.VocabTerm
import com.mumble.app.text.VocabularyFixer
import com.mumble.app.ui.components.WordFader
import java.io.IOException
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LiveTest {
    // region Merging rough and accurate words

    @Test fun `accurate text replaces the rough words it covers`() {
        val merge = LiveMerge()
        merge.onLive("so I was like thinking we should move that the meeting to Friday and can you ask")
        merge.onSettled("So I was, like, thinking we should move the meeting to Friday.")
        assertEquals("So I was, like, thinking we should move the meeting to Friday.", merge.settled)
        assertEquals("and can you ask", merge.tail)
    }

    @Test fun `split and misheard words still line up`() {
        val merge = LiveMerge()
        merge.onLive("can you ask create to update the cuber needs dashboard before then we")
        merge.onSettled("Can you ask Priya to update the Kubernetes dashboard?")
        assertEquals("before then we", merge.tail)
    }

    @Test fun `tells a rough version from invented words`() {
        val merge = LiveMerge()
        merge.onLive("we started the trip with the old light house on the coast where the wind was strong enough to Steel ahead after that")
        assertTrue(merge.agrees("We started the trip at the old lighthouse on the coast, where the wind was strong enough to steal a hat."))
        merge.onLive("can you ask create to update the cuber needs dashboard before then")
        assertTrue(merge.agrees("um, can you ask Priya to update the Kubernetes dashboard before then?"))
        assertTrue(!merge.agrees("fasma čakė"))
        assertTrue(!merge.agrees("I'm not sure what you mean."))
    }

    @Test fun `keeps lining up over many sentences`() {
        val merge = LiveMerge()
        merge.onLive("the wind was strong enough to Steel ahead after that we drove in one for about 2 hours past the farms")
        merge.onSettled("The wind was strong enough to steal a hat.")
        assertEquals("after that we drove in one for about 2 hours past the farms", merge.tail)
        merge.onSettled("After that we drove inland for about two hours")
        assertEquals("past the farms", merge.tail)
    }

    @Test fun `rough words are kept when the accurate version never comes`() {
        val merge = LiveMerge()
        merge.onLive("one two three")
        merge.onSettled("One two")
        merge.acceptTail()
        assertEquals("One two three", merge.settled)
        assertEquals("", merge.tail)
    }

    @Test fun `half an hour of speech merges quickly`() {
        val sentence = "and then we talked about the plans for next year and somebody suggested a longer trip"
        val merge = LiveMerge()
        merge.onLive(List(300) { sentence }.joinToString(" "))
        val start = System.nanoTime()
        repeat(299) { merge.onSettled("$sentence.") }
        assertEquals(sentence, merge.tail)
        assertTrue((System.nanoTime() - start) / 1_000_000 < 3_000)
    }

    // endregion
    // region Two microphones

    private fun tone(loudness: Int) = ShortArray(FRAME_SAMPLES) { (loudness * sin(2 * PI * 180 * it / SAMPLE_RATE)).toInt().toShort() }

    @Test fun `moves to the microphone that hears the speaker better`() {
        val picker = MicPicker()
        repeat(200) { i ->
            val talking = i % 25 < 18
            picker.offer(MicKind.PHONE, tone(if (talking) 300 else 100))
            picker.offer(MicKind.HEADSET, tone(if (talking) 6000 else 60))
        }
        assertEquals(MicKind.HEADSET, picker.current)
    }

    @Test fun `stays put when both hear equally well`() {
        val picker = MicPicker()
        repeat(200) { i ->
            val frame = tone(if (i % 25 < 18) 4000 else 60)
            assertTrue(picker.offer(MicKind.PHONE, frame))
            assertTrue(!picker.offer(MicKind.HEADSET, frame))
        }
    }

    @Test fun `switches at once when the current microphone goes away`() {
        val picker = MicPicker()
        repeat(20) { picker.offer(MicKind.PHONE, tone(3000)) }
        val used = (1..20).count { picker.offer(MicKind.HEADSET, tone(3000)) }
        assertTrue("used $used", used >= 12)
    }

    // endregion
    // region Recording

    private fun talking(seconds: Int, paceMs: Long = 1) = AudioSource {
        flow { repeat(seconds * 25) { emit(tone(6000)); if (it % 25 == 0) delay(paceMs) } }
    }

    private fun capture(seconds: Int, live: LiveWords, model: TextGenerator): Pair<Result<com.mumble.app.dictation.Capture>, List<Heard>> {
        val seen = mutableListOf<Heard>()
        val result = runCatching {
            runBlocking {
                SpeechCapture(talking(seconds), model, live) { Language.ENGLISH }
                    .run(Language.ENGLISH, emptyList(), CompletableDeferred(), {}) { synchronized(seen) { seen += it } }
            }
        }
        return result to seen
    }

    private val says = LiveWords { _, _, _ -> flow { emit("hello there my friend"); awaitCancellation() } }

    @Test fun `a model that breaks never loses the recording`() {
        val (result, _) = capture(3, says) { flow { delay(50); throw IOException("gone") } }
        assertEquals("hello there my friend", result.getOrThrow().transcript)
        assertTrue(result.getOrThrow().problem is IOException)
    }

    @Test fun `failing with nothing heard is an error`() {
        val (result, _) = capture(3, { _, _, _ -> null }) { flow { throw IOException("gone") } }
        if (result.isSuccess) fail("expected an error, got ${result.getOrNull()}")
    }

    @Test fun `keeps what was transcribed before the model broke`() {
        var calls = 0
        val (result, _) = capture(60, { _, _, _ -> null }) { flow { if (calls++ == 0) emit("First part.") else throw IOException("gone") } }
        assertTrue(result.getOrThrow().transcript.startsWith("First part."))
    }

    @Test fun `languages without instant words get the accurate transcript`() {
        val (result, _) = capture(3, { _, _, _ -> null }) { flowOf("Labas", " rytas.") }
        assertEquals("Labas rytas.", result.getOrThrow().transcript)
        assertEquals(null, result.getOrThrow().problem)
    }

    @Test fun `a speech model does all the listening`() {
        val drafts = mutableListOf<Boolean>()
        val ears = object : Ears {
            override fun prepare(language: Language) = true
            override suspend fun hear(audio: ShortArray, language: Language, draft: Boolean): String {
                synchronized(drafts) { drafts += draft }
                return if (draft) "hello there" else "Hello there."
            }
        }
        val seen = mutableListOf<Heard>()
        val capture = runBlocking {
            val unused = LiveWords { _, _, _ -> error("The rough recogniser isn't needed") }
            SpeechCapture(talking(3, paceMs = 100), { error("Gemma isn't needed") }, unused, ears) { Language.ENGLISH }
                .run(Language.AUTO, emptyList(), CompletableDeferred(), {}) { synchronized(seen) { seen += it } }
        }
        assertEquals("Hello there.", capture.transcript)
        assertEquals(null, capture.problem)
        assertEquals(1, drafts.count { !it })
        assertTrue(seen.any { it.tail == "hello there" })
    }

    private val request = Prompts.transcribe(Language.AUTO, emptyList())

    @Test fun `instructions repeated back are never taken for speech`() {
        assertEquals(null, Prompts.heard("Okay. ${request.system}", request, 10f))
        assertEquals(null, Prompts.heard("Transcribe. The audio is in English or Lithuanian.", request, 10f))
        assertEquals(null, Prompts.heard(List(40) { "um, like," }.joinToString(" "), request, 28f))
        assertEquals(null, Prompts.heard("I'm just saying that this is a lot of words", request, 0.5f))
        assertEquals("", Prompts.heard("[no speech]", request, 5f))
        assertEquals("", Prompts.heard("Uh, uh.", request, 5f))
        assertEquals("The audio is in the car.", Prompts.heard("The audio is in the car.", request, 3f))
    }

    @Test fun `words only the model heard are thrown away`() {
        val (invented, _) = capture(3, says) { flowOf("I'm not sure what you mean.") }
        assertEquals("hello there my friend", invented.getOrThrow().transcript)
        val (echoed, _) = capture(3, says) { flowOf(it.system) }
        assertEquals("hello there my friend", echoed.getOrThrow().transcript)
        val (agreed, _) = capture(3, says) { flowOf("Hello there, my friend!") }
        assertEquals("Hello there, my friend!", agreed.getOrThrow().transcript)
    }

    // endregion

    @Test fun `a correct name is not doubled by one of its mishearings`() {
        val terms = listOf(VocabTerm("Łukasz Nowak", listOf("Nowak", "Lucas Novak")))
        assertEquals("Ask Łukasz Nowak.", VocabularyFixer.apply("Ask Łukasz Nowak.", terms))
        assertEquals("Ask Łukasz Nowak.", VocabularyFixer.apply("Ask Nowak.", terms))
        assertEquals("Ask Łukasz Nowak.", VocabularyFixer.apply("Ask lucas novak.", terms))
    }

    private val talk = List(12) { "This is sentence number $it and it has exactly eleven words." }

    @Test fun `only whole sentences are written early`() {
        assertEquals(0, TextChunker.finishedLength(talk.take(3).joinToString(" ")))
        val text = talk.take(6).joinToString(" ")
        val end = TextChunker.finishedLength(text)
        assertEquals(talk[5], text.substring(end))
        // A cut in the recording is no place to stop, nor is just before a change of mind.
        val earlier = TextChunker.finishedLength(text, setOf(end - 1))
        assertEquals("${talk[4]} ${talk[5]}", text.substring(earlier))
        val corrected = "$text No, wait, thirteen."
        assertTrue(corrected.substring(TextChunker.finishedLength(corrected)).startsWith(talk[5]))
        assertEquals(0, TextChunker.finishedLength(List(300) { "word" }.joinToString(" ")))
    }

    @Test fun `a long dictation is written while it is spoken`() = runBlocking {
        val writer = LiveWriter({ Language.ENGLISH }, { OutputStyle.FORMAL }) { text, style, _ -> "$style($text)" }
        val job = launch { writer.run() }
        val all = (talk + talk).joinToString(" ")
        for (end in all.indices.filter { all[it] == '.' }.filterIndexed { i, _ -> i % 3 == 2 }) {
            writer.onHeard(all.substring(0, end + 1), talking = true)
            delay(5)
        }
        writer.end()
        job.join()
        writer.settle(all)
        assertTrue(writer.clean, writer.clean.split("CLEAN(").size > 3)
        val inside = writer.clean.replace("CLEAN(", "").replace(")", "").replace("\n\n", " ")
        assertEquals(all, "$inside ${all.drop(writer.taken).trim()}")
        val styled = writer.restyled(OutputStyle.FORMAL)
        assertTrue(styled.isNotEmpty() && styled.all { (clean, formal) -> formal == "FORMAL($clean)" })
        assertTrue(writer.clean.startsWith(styled.joinToString("\n\n") { it.first }))
    }

    @Test fun `a correction shows before the recording ends`() = runBlocking {
        val asked = mutableListOf<String>()
        val writer = LiveWriter({ Language.ENGLISH }, { OutputStyle.CLEAN }) { text, _, _ ->
            asked += text
            delay(50)
            text.replace("Thursday, no, Friday", "Friday")
        }
        val job = launch { writer.run() }
        val first = "Let's meet on Thursday, no, Friday."
        writer.onHeard("", talking = true)
        delay(400)
        assertTrue(asked.isEmpty())
        writer.onHeard(first, talking = false)
        delay(500)
        assertEquals("Let's meet on Friday.", writer.show(first))
        assertEquals(0, writer.taken)
        // More words leave the fix on screen, and are tidied together with it at the next pause.
        val more = "$first Bring the, the slides."
        writer.onHeard(first, talking = true)
        writer.onHeard(more, talking = true)
        assertEquals("Let's meet on Friday. Bring the, the slides.", writer.show(more))
        writer.onHeard(more, talking = false)
        delay(500)
        assertEquals(listOf(first, more), asked)
        // Nothing followed, so there is nothing left to write.
        writer.end()
        job.join()
        writer.settle(more)
        assertEquals(more.length, writer.taken)
        assertEquals("Let's meet on Friday. Bring the, the slides.", writer.clean)
    }

    @Test fun `words that come during a draft make it start over`() = runBlocking {
        val writer = LiveWriter({ Language.ENGLISH }, { OutputStyle.CLEAN }) { text, _, _ -> delay(300); "[$text]" }
        val job = launch { writer.run() }
        writer.onHeard("One.", talking = false)
        delay(350)
        writer.onHeard("One. Two.", talking = true)
        delay(300)
        assertEquals("One. Two.", writer.show("One. Two."))
        writer.end()
        job.join()
        writer.settle("One. Two.")
        assertEquals(0, writer.taken)
        assertEquals("", writer.clean)
    }

    @Test fun `fades cover whole words, never parts of them`() {
        val fader = WordFader()
        for (text in listOf("क्या", "क्या रिकॉर्ड", "क्या रिकॉर्ड पुट", "क्या रिकॉर्डिंग पुट प्रेस")) {
            for (fade in fader.update(text, 0L)) {
                assertTrue(fade.start == 0 || text[fade.start - 1] == ' ')
                assertTrue(fade.end == text.length || text[fade.end] == ' ')
            }
        }
    }
}
