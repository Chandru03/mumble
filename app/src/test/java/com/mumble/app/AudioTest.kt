package com.mumble.app

import com.mumble.app.audio.FRAME_SAMPLES
import com.mumble.app.audio.SAMPLE_RATE
import com.mumble.app.audio.SpeechSegmenter
import com.mumble.app.audio.Wav
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioTest {
    private val random = Random(7)
    private fun voice(seconds: Double) = ShortArray((seconds * SAMPLE_RATE).toInt()) {
        (6000 * sin(2 * PI * 180 * it / SAMPLE_RATE)).toInt().toShort()
    }
    private fun room(seconds: Double) = ShortArray((seconds * SAMPLE_RATE).toInt()) { random.nextInt(-40, 40).toShort() }

    private fun segment(audio: ShortArray): List<ShortArray> {
        val segmenter = SpeechSegmenter()
        val segments = audio.toList().chunked(FRAME_SAMPLES).mapNotNull { segmenter.add(it.toShortArray()) }
        return segments + listOfNotNull(segmenter.finish())
    }

    @Test fun `short speech is one segment with nothing lost`() {
        val audio = room(0.3) + voice(3.0) + room(0.5)
        assertEquals(listOf(audio.size), segment(audio).map { it.size })
    }

    @Test fun `silence produces nothing to transcribe`() {
        assertTrue(segment(room(20.0)).isEmpty())
        assertNull(SpeechSegmenter().finish())
    }

    @Test fun `cuts inside the pause between sentences`() {
        val segments = segment(voice(12.0) + room(1.0) + voice(5.0))
        assertEquals(2, segments.size)
        assertTrue("cut at ${segments[0].size}", segments[0].size in (12 * SAMPLE_RATE)..(13 * SAMPLE_RATE))
    }

    @Test fun `nonstop speech never exceeds the encoder limit and loses no audio`() {
        val audio = voice(95.0)
        val segments = segment(audio)
        assertTrue(segments.all { it.size <= 30 * SAMPLE_RATE })
        assertEquals(audio.size, segments.sumOf { it.size })
    }

    @Test fun `wav header describes the audio`() {
        val wav = ByteBuffer.wrap(Wav.encode(shortArrayOf(1, -2, 300))).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(44 + 6, wav.capacity())
        assertEquals(SAMPLE_RATE, wav.getInt(24))
        assertEquals(6, wav.getInt(40))
        assertEquals(-2, wav.getShort(46).toInt())
    }
}
