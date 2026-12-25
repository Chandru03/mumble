package com.mumble.app.audio

import android.content.Context
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/**
 * Debug builds only: if files/test_audio/mic.wav exists, it is "spoken" in real time in place of the
 * microphone, then silence follows until recording stops. Lets the whole UI be tested hands-free.
 */
fun microphone(context: Context, real: AudioSource): AudioSource {
    return AudioSource {
        flow {
            val file = File(context.getExternalFilesDir("test_audio"), "mic.wav")
            if (!file.exists()) {
                emitAll(real.frames())
                return@flow
            }
            val bytes = file.readBytes()
            val data = String(bytes, Charsets.ISO_8859_1).indexOf("data") + 8
            val pcm = ByteBuffer.wrap(bytes, data, bytes.size - data).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            while (true) {
                val frame = ShortArray(FRAME_SAMPLES)
                pcm.get(frame, 0, minOf(FRAME_SAMPLES, pcm.remaining()))
                emit(frame)
                delay(40)
            }
        }
    }
}
