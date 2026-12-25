package com.mumble.app.audio

enum class MicKind { PHONE, HEADSET }

/**
 * Listens to two microphones and passes on whichever hears the speaker better.
 *
 * Their sound can't simply be added up: Bluetooth arrives a fraction of a second late, so every word
 * would be doubled. Instead this compares how far speech stands out from each mic's own background
 * noise and switches between words, when the current mic is quiet.
 */
class MicPicker(private val framesToSwitch: Int = 10, private val stalledFrames: Int = 8) {
    private class Ear {
        var clarity = 1f
        private var floor = 0.004f

        fun hear(rms: Float) {
            floor = (if (rms < floor) floor * 0.8f + rms * 0.2f else floor * 0.998f + rms * 0.002f).coerceIn(0.0005f, 0.02f)
            // Rises with a word and fades over about a second, so a pause between words doesn't count.
            clarity = maxOf(rms / floor, clarity * 0.96f)
        }
    }

    private val ears = mapOf(MicKind.PHONE to Ear(), MicKind.HEADSET to Ear())
    private var better = 0
    private var sinceCurrent = 0

    var current = MicKind.PHONE
        private set

    /** Returns whether this frame should be used. */
    fun offer(kind: MicKind, frame: ShortArray): Boolean {
        val rms = SpeechSegmenter.rms(frame)
        ears.getValue(kind).hear(rms)
        if (kind == current) {
            sinceCurrent = 0
            val other = ears.getValue(if (current == MicKind.PHONE) MicKind.HEADSET else MicKind.PHONE)
            val mine = ears.getValue(current)
            better = if (other.clarity > mine.clarity * SWITCH_RATIO) better + 1 else 0
            val betweenWords = rms < QUIET_RMS
            if (better >= framesToSwitch && (betweenWords || better >= framesToSwitch * 5)) switchTo(other(kind))
            return true
        }
        // The current mic has gone away, so don't wait for a polite moment.
        if (++sinceCurrent >= stalledFrames) {
            switchTo(kind)
            return true
        }
        return false
    }

    private fun other(kind: MicKind) = if (kind == MicKind.PHONE) MicKind.HEADSET else MicKind.PHONE

    private fun switchTo(kind: MicKind) {
        current = kind
        better = 0
        sinceCurrent = 0
    }

    private companion object {
        const val SWITCH_RATIO = 1.6f
        const val QUIET_RMS = 0.006f
    }
}
