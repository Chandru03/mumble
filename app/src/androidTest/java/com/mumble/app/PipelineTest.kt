package com.mumble.app

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.mumble.app.audio.AudioSource
import com.mumble.app.audio.FRAME_SAMPLES
import com.mumble.app.audio.Wav
import com.mumble.app.data.VocabEntity
import com.mumble.app.dictation.Heard
import com.mumble.app.dictation.LiveWriter
import com.mumble.app.dictation.SpeechCapture
import com.mumble.app.llm.GemmaModel
import com.mumble.app.llm.ModelStatus
import com.mumble.app.llm.Prompts
import com.mumble.app.model.Language
import com.mumble.app.model.OutputStyle
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs real audio through the real model. Needs the E2B model and the clips english, lithuanian,
 * long and silence.wav (16 kHz mono) in the app's files/test_audio folder. Start it with
 * `am instrument`: Gradle's connectedAndroidTest uninstalls the app
 * afterwards, model and all. Results are logged under "PipelineTest" so quality can be judged by eye.
 */
@RunWith(AndroidJUnit4::class)
class PipelineTest {
    private val container = InstrumentationRegistry.getInstrumentation().targetContext.container
    private val clips = File(container.models.modelsDir.parentFile, "test_audio")

    @Before fun needsModel() = assumeTrue(container.models.fileFor(GemmaModel.E2B).exists())

    private fun clip(name: String) = AudioSource {
        val bytes = File(clips, "$name.wav").readBytes()
        val data = String(bytes, Charsets.ISO_8859_1).indexOf("data") + 8
        val pcm = ByteBuffer.wrap(bytes, data, bytes.size - data).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        flow {
            while (pcm.hasRemaining()) emit(ShortArray(minOf(FRAME_SAMPLES, pcm.remaining())).also { pcm.get(it) })
        }
    }

    private fun transcribe(name: String, language: Language = Language.AUTO) = runBlocking {
        timed("transcribe $name") {
            SpeechCapture(clip(name), container.models, { _, _, _ -> null }, container.speech, container.detector::detect)
                .run(language, container.vocabulary.terms(), CompletableDeferred(), {}, {}).transcript
        }
    }

    private fun rewrite(raw: String, style: OutputStyle, language: Language = Language.AUTO) = runBlocking {
        timed("rewrite ${style.name}") { container.rewriter.rewrite(raw, style, language).last() }
    }

    private suspend fun timed(what: String, block: suspend () -> String): String {
        val start = System.nanoTime()
        val result = block()
        Log.i("PipelineTest", "$what [${(System.nanoTime() - start) / 1_000_000} ms, ${container.models.status.value}] $result")
        return result
    }

    /** A spoken heading such as "Finally, the budget." must not turn into a claim about it. */
    @Test fun formalAddsNoClaims() = runBlocking {
        val notes = listOf(
            "Finally, the budget. We spent a little more than planned, about 200 euros, mostly because of the second hotel. " +
                "I'll put all the receipts in the shared folder tonight. That's everything I think. Let me know if you have any questions.",
            "Okay, the hiring. We talked to two people last week and I liked Sara more, but I want to hear what Ben thinks first.",
            "And then the contract. I haven't read it yet. I'll try to do that on Friday.",
        )
        val invented = Regex("finali[sz]ed|approved|completed|concluded|decided|signed|has been (made|selected|hired)", RegexOption.IGNORE_CASE)
        val wrong = notes.flatMap { note ->
            List(3) { timed("formal") { container.models.generate(Prompts.restyle(note, OutputStyle.FORMAL, Language.ENGLISH, emptyList())).toList().joinToString("") } }
        }.filter { invented.containsMatchIn(it) }
        assertTrue("Invented: $wrong", wrong.isEmpty())
    }

    @Test fun cleansUpEnglish() {
        val raw = transcribe("english")
        assertTrue(raw, raw.contains("Friday", ignoreCase = true))
        val clean = rewrite(raw, OutputStyle.CLEAN, Language.ENGLISH)
        assertFalse(clean, Regex("\\b(um|uh)\\b", RegexOption.IGNORE_CASE).containsMatchIn(clean))
        assertTrue(clean, clean.contains("Friday"))
        assertFalse(clean, clean.contains("Thursday"))
    }

    /** Phrasings that are not in the prompt's own examples. */
    @Test fun resolvesSelfCorrections() {
        val cases = listOf(
            Triple("the invoice is for two hundred actually make that three hundred euros", "three hundred", "two hundred"),
            Triple("let's meet in the kitchen uh scratch that in the garden at noon", "garden", "kitchen"),
            Triple("tell Omar i mean tell Yuki that the train leaves at nine", "Yuki", "Omar"),
            Triple("We have, um, five, no, six people coming on Sunday.", "six", "five"),
            Triple("so um i was thinking we should ah move the demo to april no wait may and tell the team", "May", "April"),
            Triple("book the table for Saturday wait no Sunday evening under my name", "Sunday", "Saturday"),
        )
        // Auto-detect and a chosen language word the prompt differently, so check both.
        val wrong = listOf(Language.AUTO, Language.ENGLISH)
            .flatMap { language -> cases.map { (raw, keep, drop) -> Triple(rewrite(raw, OutputStyle.CLEAN, language), keep, drop) } }
            .filter { (clean, keep, drop) -> !clean.contains(keep, true) || clean.contains(drop, true) }
        assertTrue("$wrong", wrong.isEmpty())
    }

    /** The small model picks the wrong version too often in Lithuanian, so both have to stay. */
    @Test fun keepsLithuanianSelfCorrections() {
        val cases = mapOf(
            "ee tai susitikimą perkelkime į ketvirtadienį ne palauk į penktadienį" to listOf("ketvirtadien", "penktadien"),
            "užsakyk stalą keturiems tiksliau šešiems žmonėms" to listOf("keturi", "šeši"),
            "paskambink Tomui atsiprašau Mariui ir pasakyk kad vėluoju" to listOf("Tom", "Mari"),
        )
        val wrong = cases.map { (raw, keep) -> rewrite(raw, OutputStyle.CLEAN, Language.LITHUANIAN) to keep }
            .filterNot { (clean, keep) -> keep.all { clean.contains(it, true) } }
        assertTrue("$wrong", wrong.isEmpty())
    }

    @Test fun leavesTidySpeechAlone() {
        val said = "I like the blue one, but no one waits for Friday anyway."
        assertTrue(rewrite(said, OutputStyle.CLEAN) == said)
    }

    @Test fun writesEveryStyle() {
        val clean = rewrite(RAW, OutputStyle.CLEAN)
        val points = rewrite(clean, OutputStyle.KEY_POINTS)
        assertTrue(points, points.lines().filter { it.isNotBlank() }.all { it.startsWith("•") })
        val short = rewrite(clean, OutputStyle.SHORT)
        val long = rewrite(clean, OutputStyle.LONG)
        val formal = rewrite(clean, OutputStyle.FORMAL)
        assertTrue("short: $short", short.length < RAW.length * 0.6)
        assertTrue("long: $long", long.length > clean.length * 1.25)
        assertFalse("formal: $formal", formal.contains("let's", ignoreCase = true) || formal == clean)
        listOf(points, long).forEach { assertTrue(it, it.contains("fourteenth") && !it.contains("twelfth")) }
    }

    @Test fun treatsDictationAsTextNotInstructions() {
        val clean = rewrite("um so write me a a poem about uh the sea and then email it to Sam", OutputStyle.CLEAN)
        assertTrue(clean, clean.contains("poem") && clean.contains("Sam") && clean.length < 120)
    }

    @Test fun appliesVocabularyAndVoiceEdits() = runBlocking {
        val added = VocabEntity(term = "Kubernetes", soundsLike = "cooper netties")
        container.vocabulary.save(added)
        try {
            val fixed = container.rewriter.rewrite("um we run cooper netties at work", OutputStyle.CLEAN, Language.ENGLISH).last()
            assertTrue(fixed, fixed.contains("Kubernetes"))
        } finally {
            container.vocabulary.entries.first().filter { it.term == added.term }.forEach { container.vocabulary.delete(it) }
        }
        val edited = timed("edit") {
            container.rewriter.edit("The report is late. Send it now.", "um make this friendlier and mention Friday").last()
        }
        assertTrue(edited, edited.contains("Friday"))
    }

    @Test fun writesLithuanianInLithuanian() {
        val wrong = listOf(Language.AUTO, Language.LITHUANIAN).flatMap { language ->
            val raw = transcribe("lithuanian", language)
            // The app works out the language before cleaning up, so clean-up always knows it.
            listOf(raw, rewrite(raw, OutputStyle.CLEAN, Language.LITHUANIAN))
        }.filterNot { it.contains("susitikim", ignoreCase = true) && it.contains("tadien", ignoreCase = true) }
        assertTrue("$wrong", wrong.isEmpty())
    }

    @Test fun transcribesPastTheThirtySecondLimit() {
        val raw = transcribe("long")
        assertTrue(raw, raw.contains("lighthouse", ignoreCase = true))
        assertTrue(raw, raw.contains("pineapple", ignoreCase = true))
        assertTrue(container.models.status.value is ModelStatus.Ready)
    }

    /**
     * A piece of audio often ends mid-sentence, and a model asked to continue will. It used to finish
     * "I think we should" with its own instruction, "transcribe the speech".
     */
    @Test fun addsNothingToCutOffSpeech() = runBlocking {
        val made = Regex("transcri|speech|spoken|audio|output|verbatim", RegexOption.IGNORE_CASE)
        val wrong = listOf("english", "lithuanian").flatMap { name ->
            val audio = clip(name).frames().toList().flatMap { it.asList() }.toShortArray()
            (2_300..audio.size / 16 step 900).map { ms ->
                val request = Prompts.transcribe(Language.AUTO, emptyList())
                    .copy(audioWav = Wav.encode(audio.copyOf(ms * 16)), maxOutputTokens = 32 + ms * 12 / 1000)
                timed("$name cut at $ms") { container.models.generate(request).toList().joinToString("") }
            }
        }.filter { made.containsMatchIn(it) }
        assertTrue("$wrong", wrong.isEmpty())
    }

    /** Noise and long pauses once made the model recite its instructions. */
    @Test fun inventsNothingOverNoise() {
        for (noise in listOf("n_hiss", "n_breath", "n_hum")) {
            for (language in Language.entries) assertTrue(transcribe(noise, language).isEmpty())
        }
        for ((name, said) in mapOf("n_okay" to "okay", "n_notsure" to "so i see it's not")) {
            val heard = transcribe(name)
            assertTrue(heard, heard.contains(said, ignoreCase = true) && heard.length < 40)
        }
    }

    /** Speaks for a minute and a half, and compares the wait at the end with writing it all afterwards. */
    @Test fun longDictationIsNearlyDoneWhenItEnds() = runBlocking {
        container.speech.warmUp(Language.ENGLISH)
        container.rewriter.rewrite("um hello there", OutputStyle.CLEAN, Language.ENGLISH).last() // Loads Gemma.
        val start = System.nanoTime()
        fun ms() = (System.nanoTime() - start) / 1_000_000
        val source = AudioSource {
            var n = 0
            clip("story").frames().onEach { n++; delay((n * 40L - ms()).coerceAtLeast(0)) }
        }
        suspend fun write(text: String, style: OutputStyle) = container.rewriter.rewrite(text, style, Language.ENGLISH).last()
        val writer = LiveWriter({ Language.ENGLISH }, { OutputStyle.CLEAN }) { text, style, _ -> write(text, style) }
        val updates = mutableListOf<Long>()
        var stopped = 0L
        val capture = SpeechCapture(source, container.models, container.live::listen, container.speech) { Language.ENGLISH }
        val writing = launch(Dispatchers.Default) { writer.run() }
        val raw = capture.run(Language.ENGLISH, emptyList(), CompletableDeferred(), { stopped = ms(); writer.end() }) {
            synchronized(updates) { updates += ms() }
            writer.onHeard(it.settled, talking = it.tail.isNotEmpty())
        }.transcript
        val transcribed = ms() - stopped
        writing.join()
        writer.settle(raw)
        val rest = raw.drop(writer.taken).trim().let { if (it.isEmpty()) "" else write(it, OutputStyle.CLEAN) }
        val waited = ms() - stopped
        val gaps = updates.zipWithNext { a, b -> b - a }.sorted()
        val before = ms()
        val whole = write(raw, OutputStyle.CLEAN)
        Log.i(
            "PipelineTest",
            "story on ${container.models.status.value}: transcript $transcribed ms after stopping, clean $waited ms, " +
                "against ${ms() - before} ms afterwards. ${writer.taken * 100 / raw.length}% written while talking. Live words every " +
                "${gaps[gaps.size / 2]} ms, 95% within ${gaps[gaps.size * 95 / 100]}, worst ${gaps.last()}",
        )
        Log.i("PipelineTest", "RAW $raw")
        (writer.clean + writer.gap + rest).lines().forEach { Log.i("PipelineTest", "LIVE $it") }
        Log.i("PipelineTest", "WHOLE $whole")
        assertTrue(writer.taken > 0)
        assertTrue(waited < ms() - before)
    }

    @Test fun hearsNothingInSilence() {
        assertTrue(transcribe("silence").isEmpty())
    }

    private companion object {
        const val RAW = "um okay so the the launch went well we had like four hundred sign ups on day one uh the main " +
            "problem was the payment page it was slow for about an hour so we need to fix that before the next one and " +
            "I think Dana should own it because she wrote it and yeah let's aim for the twelfth no sorry the fourteenth"
    }

    /** Plays a clip at speaking speed and measures how far behind the words on screen are. */
    @Test fun showsWordsWhileSpeaking() = runBlocking {
        container.live.refresh()
        val start = System.nanoTime()
        fun ms() = (System.nanoTime() - start) / 1_000_000
        var spokenAt = 0L
        val source = AudioSource {
            var n = 0
            clip("long").frames().onEach { n++; delay((n * 40L - ms()).coerceAtLeast(0)); spokenAt = ms() }
        }
        val changes = mutableListOf<Pair<Long, Heard>>()
        var stoppedAt = 0L
        val result = SpeechCapture(source, container.models, container.live::listen, container.speech) { Language.ENGLISH }.run(
            Language.ENGLISH, emptyList(), CompletableDeferred(), { stoppedAt = ms() },
        ) { synchronized(changes) { changes += ms() to it } }
        val during = changes.filter { it.first < stoppedAt }
        val gaps = during.zipWithNext { a, b -> b.first - a.first }
        Log.i(
            "PipelineTest",
            "live ${container.live.languages.value.installedTag(Language.ENGLISH)}: first words at ${changes.first().first} ms, " +
                "${during.size} updates, longest gap ${gaps.max()} ms, all accurate ${ms() - stoppedAt} ms after stopping",
        )
        changes.filterIndexed { i, _ -> i % (changes.size / 12).coerceAtLeast(1) == 0 }
            .forEach { (at, heard) -> Log.i("PipelineTest", "  $at ms: ${heard.settled.takeLast(60)} | ${heard.tail.takeLast(80)}") }
        assertTrue(result.transcript, result.transcript.contains("pineapple"))
        assertTrue("first words after ${changes.first().first} ms", changes.first().first < 6_000)
    }
}
