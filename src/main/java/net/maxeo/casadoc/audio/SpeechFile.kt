package net.maxeo.casadoc.audio

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** Un m4a (AAC, un canale) scritto un pezzo alla volta. La frequenza è quella del primo pezzo: la voce è la stessa per tutti. */
class SpeechFile(private val file: File) : Closeable {
    private val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private var codec: MediaCodec? = null
    private var rate = 0
    private var frames = 0L
    private var track = -1
    private val info = MediaCodec.BufferInfo()

    /** Quanto è lungo finora. */
    val seconds get() = if (rate == 0) 0.0 else frames.toDouble() / rate

    fun add(piece: File, check: () -> Unit) {
        val wave = Wave.read(piece)
        if (codec == null) open(wave.rate)
        if (wave.rate != rate) throw IOException("La voce ha cambiato frequenza")
        RandomAccessFile(piece, "r").use { f ->
            f.seek(wave.from)
            val block = ByteArray(BLOCK * wave.channels)
            var left = wave.size
            while (left > 0) {
                check()
                val n = minOf(left, block.size.toLong()).toInt()
                f.readFully(block, 0, n)
                encode(if (wave.channels == 1) block else mono(block, n), n / wave.channels)
                left -= n
            }
        }
    }

    fun silence(seconds: Double) {
        if (codec == null) return
        var left = (seconds * rate).toInt() * 2
        val nothing = ByteArray(BLOCK)
        while (left > 0) {
            encode(nothing, minOf(left, BLOCK))
            left -= BLOCK
        }
    }

    /** Chiude il file e controlla che si apra e che duri quanto deve. */
    fun finish() {
        val c = codec ?: throw IOException("Non c'è niente da salvare")
        while (true) {
            val i = c.dequeueInputBuffer(WAIT)
            if (i >= 0) {
                c.queueInputBuffer(i, 0, 0, time(), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                break
            }
            drain(false)
        }
        drain(true)
        muxer.stop()
        val length = lengthOf(file)
        if (kotlin.math.abs(length - seconds) > 1 + seconds * 0.005) throw IOException("L'audio dura $length secondi invece di $seconds")
    }

    override fun close() {
        // se non si è finito, il file si butta: gli errori qui non contano
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        runCatching { muxer.release() }
    }

    private fun open(rate: Int) {
        this.rate = rate
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            // a frequenze basse 64 kbit/s non si sentirebbero, e oltre un certo punto non sono ammessi
            setInteger(MediaFormat.KEY_BIT_RATE, minOf(64_000, rate * 3))
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, BLOCK)
        }
        codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).also {
            // assegnato prima di accenderlo: se non parte si libera lo stesso
            codec = it
            it.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            it.start()
        }
    }

    private fun time() = frames * 1_000_000 / rate

    private fun encode(samples: ByteArray, size: Int) {
        val c = codec!!
        var at = 0
        while (at < size) {
            val i = c.dequeueInputBuffer(WAIT)
            if (i >= 0) {
                val into = c.getInputBuffer(i)!!
                into.clear()
                val n = minOf(size - at, into.remaining() and 1.inv())
                into.put(samples, at, n)
                c.queueInputBuffer(i, 0, n, time(), 0)
                at += n
                frames += n / 2
            }
            drain(false)
        }
    }

    /** Porta nel file quello che è pronto; con [all] aspetta fino all'ultimo pezzo. */
    private fun drain(all: Boolean) {
        val c = codec!!
        while (true) {
            val i = c.dequeueOutputBuffer(info, if (all) WAIT else 0)
            when {
                i == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!all) return
                i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    track = muxer.addTrack(c.outputFormat)
                    muxer.start()
                }
                i >= 0 -> {
                    // la configurazione è già nella traccia
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) muxer.writeSampleData(track, c.getOutputBuffer(i)!!, info)
                    c.releaseOutputBuffer(i, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    private fun mono(b: ByteArray, size: Int): ByteArray {
        fun sample(at: Int) = (b[at].toInt() and 0xff or (b[at + 1].toInt() shl 8)).toShort().toInt()
        val out = ByteArray(size / 2)
        for (i in 0 until size / 4) {
            val x = (sample(i * 4) + sample(i * 4 + 2)) / 2
            out[i * 2] = x.toByte()
            out[i * 2 + 1] = (x shr 8).toByte()
        }
        return out
    }

    companion object {
        private const val BLOCK = 8192
        private const val WAIT = 10_000L

        private fun lengthOf(file: File): Double {
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(file.path)
                return extractor.getTrackFormat(0).getLong(MediaFormat.KEY_DURATION) / 1e6
            } finally {
                extractor.release()
            }
        }
    }
}
