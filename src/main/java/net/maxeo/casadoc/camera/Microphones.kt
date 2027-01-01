package net.maxeo.casadoc.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.math.abs
import net.maxeo.casadoc.ui.Reserved

/** Prima della ripresa si leggono solo i picchi. Prima di aprire MediaRecorder si libera il microfono con [stop]. */
internal class Microphones(@Suppress("UNUSED_PARAMETER") reserved: Reserved, private val context: Context) : AutoCloseable {
    private val manager = context.getSystemService(AudioManager::class.java)
    private var input: AudioRecord? = null
    private val samples = ShortArray(24_000)

    fun devices(): List<AudioDeviceInfo> = manager.getDevices(AudioManager.GET_DEVICES_INPUTS)
        .filter { it.type in types }
        .distinctBy { if (it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC) -1 else it.id }
        .sortedBy { it.type != AudioDeviceInfo.TYPE_BUILTIN_MIC }

    fun start(device: AudioDeviceInfo?) {
        stop()
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        try {
            val reader = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.MIC)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(48_000).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
                .setBufferSizeInBytes(samples.size * 2)
                .build()
            input = reader
            if (device != null) reader.setPreferredDevice(device)
            reader.startRecording()
        } catch (_: Exception) {
            // Un microfono occupato non deve impedire di aprire la fotocamera.
            stop()
        }
    }

    fun level(): Float {
        val reader = input ?: return 0f
        val count = reader.read(samples, 0, samples.size, AudioRecord.READ_NON_BLOCKING)
        if (count < 0) stop()
        var peak = 0
        for (i in 0 until count) peak = maxOf(peak, abs(samples[i].toInt()))
        return amplitude(peak)
    }

    fun stop() {
        val reader = input ?: return
        input = null
        runCatching { reader.stop() }
        reader.release()
    }

    override fun close() = stop()

    private companion object {
        val types = setOf(
            AudioDeviceInfo.TYPE_BUILTIN_MIC, AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY,
        )
    }
}

internal fun amplitude(peak: Int) = (peak / 32767f).coerceIn(0f, 1f)
