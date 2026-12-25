package com.mumble.app.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class MicChoice(val label: String, val summary: String) {
    AUTO("Auto", "Earphones when they're connected, otherwise the phone"),
    PHONE("Phone", "Always the phone's own microphone"),
    HEADSET("Earphones", "Bluetooth, USB or wired"),
    BOTH("Phone and earphones", "Listens to both and uses whichever hears you better"),
}

/** The microphones on this phone and anything plugged into or paired with it. */
class Microphones(private val context: Context, private val choice: suspend () -> MicChoice) : AudioSource {
    private val audio = context.getSystemService(AudioManager::class.java)

    private val _headset = MutableStateFlow<String?>(null)
    /** Name of the connected headset that has a microphone, if any. */
    val headset: StateFlow<String?> = _headset.asStateFlow()

    private val _active = MutableStateFlow<MicKind?>(null)
    /** The microphone being used right now, as reported by the system rather than as requested. */
    val active: StateFlow<MicKind?> = _active.asStateFlow()

    init {
        audio.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = refresh()
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = refresh()
        }, Handler(Looper.getMainLooper()))
    }

    private fun refresh() {
        _headset.value = headsetInput()?.productName?.toString()?.ifBlank { "Earphones" }
    }

    private fun inputs() = audio.getDevices(AudioManager.GET_DEVICES_INPUTS)
    private fun headsetInput() = inputs().filter { it.type in HEADSETS }.minByOrNull { HEADSETS.indexOf(it.type) }
    private fun phoneInput() = inputs().firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }

    override fun frames(): Flow<ShortArray> = channelFlow {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            throw MicUnavailableException("Mumble needs microphone access to dictate.")
        }
        val wanted = choice()
        val headset = if (wanted == MicChoice.PHONE) null else headsetInput()
        // Bluetooth needs a second or so to open its microphone. Recording starts on the phone at
        // once and moves over when the earphones are listening, so the first words aren't lost.
        val phone = open(phoneInput())
        var second: AudioRecord? = null
        var link: BluetoothLink? = null
        try {
            if (headset == null) {
                read(phone) { _, frame -> send(frame) }
                return@channelFlow
            }
            link = if (headset.type in BLUETOOTH) BluetoothLink(headset.type) else null
            val both = wanted == MicChoice.BOTH
            val picker = MicPicker()
            val joined = launch {
                link?.connect()
                if (both) {
                    val record = open(headset).also { second = it }
                    read(record) { kind, frame -> if (kind == MicKind.HEADSET) mix(picker, kind, frame) { send(it) } }
                } else {
                    phone.preferredDevice = headset
                    Log.i(TAG, "Moving to the headset microphone")
                }
            }
            read(phone) { kind, frame -> if (both) mix(picker, MicKind.PHONE, frame) { send(it) } else { _active.value = kind; send(frame) } }
            joined.cancel()
        } finally {
            withContext(NonCancellable) {
                close(phone)
                second?.let(::close)
                link?.disconnect()
                _active.value = null
            }
        }
    }.buffer(256, BufferOverflow.SUSPEND).flowOn(Dispatchers.IO)

    private suspend fun mix(picker: MicPicker, kind: MicKind, frame: ShortArray, use: suspend (ShortArray) -> Unit) {
        val chosen = synchronized(picker) { picker.offer(kind, frame).also { _active.value = picker.current } }
        if (chosen) use(frame)
    }

    private suspend fun read(record: AudioRecord, onFrame: suspend (MicKind, ShortArray) -> Unit) {
        var kind = MicKind.PHONE
        var count = 0
        while (currentCoroutineContext().isActive) {
            val frame = ShortArray(FRAME_SAMPLES)
            val read = record.read(frame, 0, frame.size)
            if (read < 0) throw MicUnavailableException("The microphone stopped working (code $read).")
            if (count++ % ROUTE_CHECK_FRAMES == 0) {
                val now = if (record.routedDevice?.type in HEADSETS) MicKind.HEADSET else MicKind.PHONE
                if (now != kind || count == 1) Log.i(TAG, "Recording from ${record.routedDevice?.type} ($now)")
                kind = now
                if (_active.value == null) _active.value = now
            }
            if (read > 0) onFrame(kind, if (read == frame.size) frame else frame.copyOf(read))
        }
    }

    @SuppressLint("MissingPermission") // Checked in frames().
    private fun open(device: AudioDeviceInfo?): AudioRecord {
        val minBytes = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        val record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBytes, SAMPLE_RATE * 2), // One second of slack in case inference hogs the CPU.
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            throw MicUnavailableException("The microphone isn't available right now.")
        }
        record.preferredDevice = device
        record.startRecording()
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            record.release()
            throw MicUnavailableException("Another app is using the microphone.")
        }
        return record
    }

    private fun close(record: AudioRecord) {
        runCatching { if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop() }
        record.release()
    }

    /** The two-way Bluetooth link that carries a headset's microphone. Music pauses while it's open. */
    private inner class BluetoothLink(private val type: Int) {
        private val connected = CompletableDeferred<Unit>()
        private val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val state = intent.getIntExtra(AudioManager.EXTRA_SCO_AUDIO_STATE, -1)
                if (state == AudioManager.SCO_AUDIO_STATE_CONNECTED) connected.complete(Unit)
            }
        }

        suspend fun connect() {
            context.registerReceiver(receiver, IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED))
            val device = audio.availableCommunicationDevices.firstOrNull { it.type == type }
            val accepted = device != null && audio.setCommunicationDevice(device)
            Log.i(TAG, "Bluetooth microphone requested, accepted=$accepted")
            // Low-energy headsets don't announce themselves this way; give them a moment instead.
            withTimeoutOrNull(if (type == AudioDeviceInfo.TYPE_BLE_HEADSET) 800 else 3_000) { connected.await() }
        }

        fun disconnect() {
            runCatching { context.unregisterReceiver(receiver) }
            audio.clearCommunicationDevice()
        }
    }

    private companion object {
        const val TAG = "Microphones"
        const val ROUTE_CHECK_FRAMES = 5
        val BLUETOOTH = listOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET)
        val HEADSETS = listOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET) + BLUETOOTH
    }
}
