package com.mumble.app.audio

import kotlinx.coroutines.flow.Flow

const val SAMPLE_RATE = 16_000

/** 40 ms of audio: short enough for a lively waveform, long enough to keep overhead trivial. */
const val FRAME_SAMPLES = SAMPLE_RATE / 25

class MicUnavailableException(message: String) : Exception(message)

/** A cold stream of 16 kHz mono PCM frames. Collecting starts capture; cancelling stops it. */
fun interface AudioSource {
    fun frames(): Flow<ShortArray>
}
