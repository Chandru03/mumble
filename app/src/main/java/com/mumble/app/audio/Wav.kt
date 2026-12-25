package com.mumble.app.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder

object Wav {
    private const val HEADER_BYTES = 44

    /** Wraps 16-bit mono PCM in a WAV container, which is what LiteRT-LM's audio decoder expects. */
    fun encode(pcm: ShortArray, sampleRate: Int = SAMPLE_RATE): ByteArray {
        val dataBytes = pcm.size * 2
        val out = ByteBuffer.allocate(HEADER_BYTES + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".toByteArray()).putInt(36 + dataBytes).put("WAVE".toByteArray())
        out.put("fmt ".toByteArray()).putInt(16)
            .putShort(1) // PCM
            .putShort(1) // mono
            .putInt(sampleRate)
            .putInt(sampleRate * 2)
            .putShort(2)
            .putShort(16)
        out.put("data".toByteArray()).putInt(dataBytes)
        out.asShortBuffer().put(pcm)
        return out.array()
    }
}
