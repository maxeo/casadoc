package net.maxeo.casadoc.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.AudioTimestamp
import android.media.MediaRecorder
import net.maxeo.casadoc.developer.roomLeft
import net.maxeo.casadoc.format.CasadocReader
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.video.VoiceClock
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * Registra la voce in [file] (AAC, un canale, 48 kHz) mentre si guarda un montaggio, dicendo a [clock] quando è entrato ogni campione: per questo non basta
 * MediaRecorder. Il microfono è quello che sceglie Android. Se deve fermarsi da sé chiama [onStop], su un altro thread; il file si chiude con [finish].
 */
class VoiceRecorder(@Suppress("UNUSED_PARAMETER") reserved: Reserved, private val file: File, private val clock: VoiceClock, private val onStop: (Stop) -> Unit) {
    /** Perché si è fermata: il microfono è passato a un'altra app o a una chiamata, manca lo spazio, o un errore. */
    enum class Stop { TAKEN, SPACE, FAILED }

    private var input: AudioRecord? = null
    private var worker: Thread? = null
    private val heard = CountDownLatch(1)
    @Volatile private var going = true
    @Volatile private var saved = false
    @Volatile private var peak = 0

    private val watch = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
            if (going && configs.any { it.isClientSilenced }) onStop(Stop.TAKEN)
        }
    }

    /** Il volume più alto dall'ultima volta, da 0 a 1. */
    fun level(): Float = (peak / 32767f).coerceIn(0f, 1f).also { peak = 0 }

    /** Apre il microfono e comincia; torna quando arriva il primo suono. Falso se il microfono non è disponibile. Bloccante. */
    // il permesso lo chiede chi la usa
    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val record = try {
            AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.MIC)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
                // due secondi: se il telefono è occupato non si perde niente
                .setBufferSizeInBytes(RATE * 2 * 2).build()
        } catch (e: Exception) {
            AppLog.error(TAG, LogEvent.RECORDER_START, e)
            return false
        }
        input = record
        try {
            record.startRecording()
            check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING)
        } catch (e: Exception) {
            AppLog.error(TAG, LogEvent.RECORDER_START, e)
            record.release()
            return false
        }
        record.registerAudioRecordingCallback(Executor { it.run() }, watch)
        open.incrementAndGet()
        worker = thread(name = "voice", priority = Thread.MAX_PRIORITY) { run(record) }
        if (heard.await(3, TimeUnit.SECONDS)) return true
        finish()
        return false
    }

    private fun run(record: AudioRecord) {
        val block = ByteArray(RATE / 50 * 2)
        val stamp = AudioTimestamp()
        var frames = 0L
        var reads = 0
        try {
            SpeechFile(file, BIT_RATE).use { out ->
                try {
                    while (going) {
                        val n = record.read(block, 0, block.size)
                        if (n <= 0) {
                            if (going) stop(Stop.FAILED)
                            break
                        }
                        out.add(block, n, RATE)
                        frames += n / 2
                        for (i in 0 until n - 1 step 2) peak = maxOf(peak, abs((block[i + 1].toInt() shl 8) or (block[i].toInt() and 0xff)))
                        if (reads % 5 == 0) {
                            // senza i tempi veri, almeno quando è arrivato
                            if (record.getTimestamp(stamp, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS && stamp.framePosition > 0) clock.sound(stamp.framePosition, stamp.nanoTime)
                            else if (reads > 0) clock.sound(frames, System.nanoTime())
                        }
                        if (reads++ % 100 == 0 && file.absoluteFile.parentFile!!.roomLeft() < CasadocReader.RESERVE) {
                            stop(Stop.SPACE)
                            break
                        }
                        heard.countDown()
                    }
                } catch (e: Exception) {
                    // quello che è già registrato si chiude e si tiene
                    AppLog.error(TAG, LogEvent.RECORDER, e)
                    stop(Stop.FAILED)
                }
                runCatching { record.stop() }
                out.finish()
                saved = true
            }
        } catch (e: Exception) {
            AppLog.error(TAG, LogEvent.RECORDER, e)
            stop(Stop.FAILED)
        } finally {
            runCatching { record.unregisterAudioRecordingCallback(watch) }
            record.release()
            open.decrementAndGet()
        }
    }

    private fun stop(why: Stop) {
        if (!going) return
        going = false
        onStop(why)
    }

    /** Ferma e chiude il file; falso se non c'è niente che si legge. Bloccante. */
    fun finish(): Boolean {
        going = false
        worker?.join()
        return saved
    }

    companion object {
        private const val TAG = "CasadocVoice"
        const val RATE = 48_000
        private const val BIT_RATE = 128_000

        private val open = AtomicInteger()

        /** Una ha il microfono, da qualunque editor. */
        val running get() = open.get() > 0

        /** Di quanto il codificatore AAC di Android sposta avanti il suono, in µs: 2048 campioni. Lo controlla VoiceDeviceTest. */
        const val DELAY = 2048 * 1_000_000L / RATE
    }
}
