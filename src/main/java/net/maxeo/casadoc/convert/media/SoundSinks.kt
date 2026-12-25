package net.maxeo.casadoc.convert.media

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import net.maxeo.casadoc.convert.Target
import net.maxeo.casadoc.convert.mp3.Mp3Encoder
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** Dove si scrive un suono: campioni a 16 bit coi canali intercalati. Senza [finish] il file resta a metà. */
internal interface SoundSink : Closeable {
    fun write(samples: ShortArray, count: Int)
    fun finish()

    companion object {
        /** Se questo telefono sa scrivere [target]. */
        fun can(target: Target): Boolean = when (target) {
            Target.MP3, Target.WAV -> true
            Target.M4A -> encoder(MediaFormat.MIMETYPE_AUDIO_AAC) != null
            Target.OPUS -> encoder(MediaFormat.MIMETYPE_AUDIO_OPUS) != null
            Target.FLAC -> encoder(MediaFormat.MIMETYPE_AUDIO_FLAC) != null
            else -> false
        }

        private val infos by lazy { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos }

        fun encoder(mime: String): String? = infos.firstOrNull { it.isEncoder && mime in it.supportedTypes }?.name

        /** Un file [target] da campioni a [rate] Hz; se il formato non ammette quella frequenza si passa alla più vicina. [kbps] è per due canali. */
        fun open(file: File, target: Target, rate: Int, channels: Int, kbps: Int): SoundSink {
            val wanted = rateFor(target, rate)
            val sink = when (target) {
                Target.WAV -> WavSink(file, wanted, channels)
                Target.MP3 -> Mp3Sink(Mp3Encoder(file, wanted, channels, if (channels == 1) mono(kbps) else kbps))
                Target.FLAC -> FlacSink(file, wanted, channels)
                Target.OPUS -> CodecSink(file, MediaFormat.MIMETYPE_AUDIO_OPUS, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG, wanted, channels, kbps * 1000 * (channels + 1) / 3)
                else -> CodecSink(file, MediaFormat.MIMETYPE_AUDIO_AAC, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4, wanted, channels, kbps * 1000 * (channels + 1) / 3)
            }
            return if (wanted == rate) sink else Resampled(sink, Resampler(rate, wanted, channels))
        }

        private fun mono(kbps: Int) = when {
            kbps >= 256 -> 160
            kbps >= 192 -> 112
            else -> 80
        }

        private fun rateFor(target: Target, rate: Int): Int = when (target) {
            Target.MP3 -> if (rate in setOf(32_000, 44_100, 48_000)) rate else if (rate % 11_025 == 0) 44_100 else if (rate < 32_000) 32_000 else 48_000
            Target.OPUS -> 48_000
            Target.M4A -> if (rate in setOf(8_000, 11_025, 12_000, 16_000, 22_050, 24_000, 32_000, 44_100, 48_000)) rate else if (rate % 11_025 == 0) 44_100 else 48_000
            else -> rate
        }
    }
}

private class Resampled(private val to: SoundSink, private val resampler: Resampler) : SoundSink {
    override fun write(samples: ShortArray, count: Int) = resampler.write(samples, count, to::write)
    override fun finish() {
        resampler.finish(to::write)
        to.finish()
    }
    override fun close() = to.close()
}

private class Mp3Sink(private val encoder: Mp3Encoder) : SoundSink {
    override fun write(samples: ShortArray, count: Int) = encoder.write(samples, count)
    override fun finish() = encoder.finish()
    override fun close() = encoder.close()
}

internal class WavSink(file: File, private val rate: Int, private val channels: Int) : SoundSink {
    private val out = RandomAccessFile(file, "rw").apply { setLength(0) }
    private var bytes = ByteArray(8192)
    private var size = 0L

    init {
        header()
    }

    override fun write(samples: ShortArray, count: Int) {
        if (bytes.size < count * 2) bytes = ByteArray(count * 2)
        for (i in 0 until count) {
            bytes[i * 2] = samples[i].toByte()
            bytes[i * 2 + 1] = (samples[i].toInt() shr 8).toByte()
        }
        // la misura nel formato ha 32 bit
        if (size + count * 2 > 0xFFFFFFFFL - 44) throw IOException("wav")
        out.write(bytes, 0, count * 2)
        size += count * 2
    }

    override fun finish() {
        out.seek(0)
        header()
    }

    private fun header() {
        fun text(s: String) = out.write(s.toByteArray())
        fun int(n: Long) = out.writeInt(Integer.reverseBytes(n.toInt()))
        fun short(n: Int) = out.writeShort(java.lang.Short.reverseBytes(n.toShort()).toInt())
        text("RIFF")
        int(size + 36)
        text("WAVEfmt ")
        int(16)
        short(1)
        short(channels)
        int(rate.toLong())
        int(rate.toLong() * channels * 2)
        short(channels * 2)
        short(16)
        text("data")
        int(size)
    }

    override fun close() = out.close()
}

/** Un codificatore di Android; [ready] riceve i pezzi compressi e il formato con cui sono scritti. */
private abstract class Encoded(mime: String, protected val rate: Int, protected val channels: Int, bitrate: Int?) : SoundSink {
    private val codec = MediaCodec.createByCodecName(SoundSink.encoder(mime) ?: throw IOException(mime))
    private val info = MediaCodec.BufferInfo()
    protected var frames = 0L
        private set

    init {
        try {
            codec.configure(MediaFormat.createAudioFormat(mime, rate, channels).apply {
                if (bitrate != null) setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                if (mime == MediaFormat.MIMETYPE_AUDIO_AAC) setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                if (mime == MediaFormat.MIMETYPE_AUDIO_FLAC) setInteger(MediaFormat.KEY_FLAC_COMPRESSION_LEVEL, 5)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
            }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
        } catch (e: Exception) {
            codec.release()
            throw IOException(mime, e)
        }
    }

    protected abstract fun format(format: MediaFormat)
    protected abstract fun ready(data: java.nio.ByteBuffer, info: MediaCodec.BufferInfo)

    private fun time() = frames * 1_000_000 / rate

    private var full = false

    override fun write(samples: ShortArray, count: Int) {
        var at = 0
        while (at < count) {
            // pieno vuol dire quasi sempre che c'è qualcosa da ritirare: si riprova subito
            val i = codec.dequeueInputBuffer(if (full) 1_000 else 0)
            full = i < 0
            if (i >= 0) {
                val into = codec.getInputBuffer(i)!!.order(java.nio.ByteOrder.nativeOrder())
                into.clear()
                val n = minOf(count - at, into.remaining() / 2 / channels * channels)
                into.asShortBuffer().put(samples, at, n)
                codec.queueInputBuffer(i, 0, n * 2, time(), 0)
                at += n
                frames += n / channels
            }
            drain(false)
        }
    }

    override fun finish() {
        while (true) {
            val i = codec.dequeueInputBuffer(WAIT)
            if (i >= 0) {
                codec.queueInputBuffer(i, 0, 0, time(), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                break
            }
            drain(false)
        }
        drain(true)
    }

    private fun drain(all: Boolean) {
        while (true) {
            val i = codec.dequeueOutputBuffer(info, if (all) WAIT else 0)
            when {
                i == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!all) return
                i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> format(codec.outputFormat)
                i >= 0 -> {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) ready(codec.getOutputBuffer(i)!!.also { it.position(info.offset).limit(info.offset + info.size) }, info)
                    codec.releaseOutputBuffer(i, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    override fun close() {
        runCatching { codec.stop() }
        codec.release()
    }

    private companion object {
        const val WAIT = 10_000L
    }
}

private class CodecSink(file: File, mime: String, container: Int, rate: Int, channels: Int, bitrate: Int) : Encoded(mime, rate, channels, bitrate) {
    private val muxer = MediaMuxer(file.path, container)
    private var track = -1

    override fun format(format: MediaFormat) {
        track = muxer.addTrack(format)
        muxer.start()
    }

    override fun ready(data: java.nio.ByteBuffer, info: MediaCodec.BufferInfo) = muxer.writeSampleData(track, data, info)

    override fun finish() {
        super.finish()
        if (track < 0) throw IOException("vuoto")
        muxer.stop()
    }

    override fun close() {
        super.close()
        runCatching { muxer.release() }
    }
}

/** Un FLAC: l'intestazione che dà il codificatore e poi i suoi blocchi. Alla fine ci si scrive la durata, che all'inizio non si sa. */
private class FlacSink(file: File, rate: Int, channels: Int) : Encoded(MediaFormat.MIMETYPE_AUDIO_FLAC, rate, channels, null) {
    private val out = RandomAccessFile(file, "rw").apply { setLength(0) }
    private val bytes = java.nio.channels.Channels.newOutputStream(out.channel).buffered(1 shl 16)
    private var started = false

    override fun format(format: MediaFormat) {
        val head = format.getByteBuffer("csd-0") ?: throw IOException("flac")
        val b = ByteArray(head.remaining()).also { head.duplicate().get(it) }
        // certi telefoni danno solo le misure, senza la firma e l'intestazione del blocco
        val info = if (b.size >= 42 && String(b, 0, 4, Charsets.ISO_8859_1) == "fLaC") b.copyOfRange(8, 42) else if (b.size == 34) b else throw IOException("flac")
        bytes.write("fLaC".toByteArray() + byteArrayOf(0x80.toByte(), 0, 0, 34) + info)
        started = true
    }

    override fun ready(data: java.nio.ByteBuffer, info: MediaCodec.BufferInfo) {
        if (!started) throw IOException("flac")
        val b = ByteArray(data.remaining()).also { data.get(it) }
        // la firma può arrivare anche qui, come primo blocco
        if (b.size >= 4 && String(b, 0, 4, Charsets.ISO_8859_1) == "fLaC") return
        bytes.write(b)
    }

    override fun finish() {
        super.finish()
        if (!started) throw IOException("vuoto")
        bytes.flush()
        // 36 bit a metà del byte 21, dopo frequenza, canali e profondità
        out.seek(21)
        val high = out.read()
        out.seek(21)
        out.write(high and 0xF0 or (frames shr 32 and 15).toInt())
        out.writeInt(frames.toInt())
        // l'impronta dei campioni a zero vuol dire «non calcolata»
        out.write(ByteArray(16))
    }

    override fun close() {
        super.close()
        out.close()
    }
}
