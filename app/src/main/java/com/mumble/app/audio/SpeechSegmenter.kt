package com.mumble.app.audio

import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Cuts a live recording into pieces the model can hear. Gemma's audio encoder takes at most 30 s at
 * a time, so we cut at natural pauses once a piece is long enough, and at the quietest recent
 * moment if the speaker never pauses.
 *
 * Cutting while the user is still talking means most of the transcript is ready before they stop.
 * Pieces with no speech in them are dropped, because models invent words when given silence.
 */
class SpeechSegmenter(
    private val minSegmentMs: Int = 10_000,
    private val maxSegmentMs: Int = 28_000,
    private val pauseMs: Int = 400,
    /** A pause this long ends a shorter piece too, since the speaker has probably finished a thought. */
    private val longPauseMs: Int = Int.MAX_VALUE / 100,
    private val sampleRate: Int = SAMPLE_RATE,
) {
    private var buffer = ShortArray(sampleRate * (maxSegmentMs / 1000 + 1))
    private var size = 0
    private var silentSamples = 0
    private var speechSamples = 0
    private var noiseFloor = INITIAL_NOISE_FLOOR

    // Quietest frame in the back part of the buffer, used when we have to cut mid-speech.
    private var quietestAt = 0
    private var quietestRms = Float.MAX_VALUE
    private var peeked = 0

    /** Adds a frame and returns a finished segment if this frame completed one. */
    @Synchronized
    fun add(frame: ShortArray): ShortArray? {
        if (size + frame.size > buffer.size) buffer = buffer.copyOf(size + frame.size + sampleRate)
        frame.copyInto(buffer, size)
        size += frame.size

        val rms = rms(frame)
        // Follow the room down quickly and up slowly. The cap matters: without it, someone talking
        // nonstop would slowly become "background noise" and their words would be thrown away.
        noiseFloor = if (rms < noiseFloor) noiseFloor * 0.8f + rms * 0.2f else noiseFloor * 0.999f + rms * 0.001f
        noiseFloor = noiseFloor.coerceAtMost(MAX_NOISE_FLOOR)
        if (rms > maxOf(noiseFloor * SPEECH_RATIO, MIN_SPEECH_RMS)) {
            speechSamples += frame.size
            silentSamples = 0
        } else {
            silentSamples += frame.size
        }

        if (size >= samples(maxSegmentMs - FORCED_CUT_WINDOW_MS) && rms < quietestRms) {
            quietestRms = rms
            quietestAt = size - frame.size / 2
        }

        return when {
            size >= samples(minSegmentMs) && silentSamples >= samples(pauseMs) -> cut(size - silentSamples / 2)
            size >= samples(MIN_THOUGHT_MS) && speechSamples >= samples(MIN_SPEECH_MS) && silentSamples >= samples(longPauseMs) ->
                cut(size - silentSamples / 2)
            size >= samples(maxSegmentMs) -> cut(quietestAt)
            else -> null
        }
    }

    /** A copy of the unfinished piece, once it holds speech and at least [minNewMs] more audio than last time. */
    @Synchronized
    fun peek(minNewMs: Int): ShortArray? {
        if (speechSamples < samples(MIN_SPEECH_MS) || size - peeked < samples(minNewMs)) return null
        peeked = size
        return buffer.copyOf(size)
    }

    /** Returns whatever is left when recording stops, or null if nobody spoke. */
    @Synchronized
    fun finish(): ShortArray? = cut(size)

    private fun cut(at: Int): ShortArray? {
        val hadSpeech = speechSamples >= samples(MIN_SPEECH_MS)
        val segment = if (hadSpeech) buffer.copyOf(at) else null
        buffer.copyInto(buffer, 0, at, size)
        size -= at
        // The remainder came after the cut; anything we'd call speech there still counts.
        speechSamples = if (silentSamples >= size) 0 else minOf(speechSamples, size)
        silentSamples = minOf(silentSamples, size)
        quietestRms = Float.MAX_VALUE
        peeked = 0
        return segment
    }

    private fun samples(ms: Int) = (sampleRate / 1000) * ms

    companion object {
        private const val INITIAL_NOISE_FLOOR = 0.004f
        private const val MAX_NOISE_FLOOR = 0.015f
        private const val SPEECH_RATIO = 2.2f
        private const val MIN_SPEECH_RMS = 0.004f
        private const val MIN_SPEECH_MS = 160
        private const val MIN_THOUGHT_MS = 3_000
        private const val FORCED_CUT_WINDOW_MS = 5_000

        fun rms(frame: ShortArray): Float {
            if (frame.isEmpty()) return 0f
            var sum = 0.0
            for (sample in frame) {
                val v = sample / 32768.0
                sum += v * v
            }
            return sqrt(sum / frame.size).toFloat()
        }

        /** Maps loudness to 0..1 on a decibel scale, so quiet speech still moves the waveform. */
        fun level(frame: ShortArray): Float {
            val db = 20f * log10(rms(frame).coerceAtLeast(1e-5f))
            return ((db + 52f) / 40f).coerceIn(0f, 1f)
        }
    }
}
