@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.convert.media

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import androidx.media3.common.C
import androidx.media3.exoplayer.MediaExtractorCompat
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.media.LocalPlayer
import net.maxeo.casadoc.media.Probe
import net.maxeo.casadoc.view.UnreadableException
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException

/** La prima traccia audio di un file, letta come la legge il lettore dell'app. I tempi sono in microsecondi. */
internal class SoundReader(context: Context, private val file: File) : Closeable {
    private val extractor: MediaExtractorCompat = LocalPlayer.extractor(context, file)
    val format: MediaFormat
    val mime: String

    /** Quanto dura il file; 0 se non lo dice. */
    val duration: Long

    init {
        val tracks = (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
        val at = tracks.indexOfFirst { it.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }
        if (at < 0) {
            extractor.release()
            // di un formato che non si conosce si sa almeno il nome
            val probe = Probe.of(file)
            throw UnreadableException(if (probe.audio != null) tr(R.string.convert_codec_unsupported, probe.audio) else tr(R.string.convert_no_audio))
        }
        format = tracks[at]
        mime = format.getString(MediaFormat.KEY_MIME)!!
        duration = tracks.maxOf { it.long(MediaFormat.KEY_DURATION) }
        extractor.selectTrack(at)
    }

    private var last = -1L

    /** Il tempo del campione a cui si è, -1 alla fine. Finito un FLAC, l'estrattore di Media3 ridà all'infinito l'ultimo pezzo, con lo stesso tempo. */
    private fun time(): Long {
        val time = extractor.sampleTime
        if (time < 0 || mime == MediaFormat.MIMETYPE_AUDIO_FLAC && time <= last) return -1
        last = time
        return time
    }

    /** I pezzi compressi così come sono, da [from] a [to] (0 per la fine), coi tempi che ripartono da zero. */
    fun copy(from: Long, to: Long, step: (Long) -> Unit, sample: (ByteBuffer, MediaCodec.BufferInfo) -> Unit) {
        if (from > 0) extractor.seekTo(from, MediaExtractorCompat.SEEK_TO_PREVIOUS_SYNC)
        var data = ByteBuffer.allocate(maxOf(1 shl 16, format.int(MediaFormat.KEY_MAX_INPUT_SIZE)))
        val info = MediaCodec.BufferInfo()
        var first = -1L
        while (true) {
            val time = time()
            if (time < 0 || to in 1..time) return
            val size = extractor.sampleSize.toInt()
            if (size > data.capacity()) data = ByteBuffer.allocate(size)
            data.clear()
            val n = extractor.readSampleData(data, 0)
            if (n < 0) return
            if (time >= from) {
                if (first < 0) first = time
                info.set(0, n, time - first, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                data.position(0).limit(n)
                sample(data, info)
                step(time)
            }
            extractor.advance()
        }
    }

    /** I campioni da [from] a [to]; [open] arriva una volta, quando si sanno frequenza e canali (uno o due). */
    fun decode(from: Long, to: Long, step: (Long) -> Unit, open: (rate: Int, channels: Int) -> Unit, samples: (ShortArray, Int) -> Unit) {
        decode(from, step, Cut(from, to, { rate, channels, _ -> open(rate, channels) }) { b, n -> samples(b, n).let { true } })
    }

    /**
     * Tutti i campioni, dal punto prima di [from] da cui si può cominciare, senza ritagliare niente: [open] sa anche il tempo del primo, che dopo uno spostamento è
     * solo quello che dice il file. Falso da [samples] per smettere.
     */
    fun stream(from: Long, open: (rate: Int, channels: Int, time: Long) -> Unit, samples: (ShortArray, Int) -> Boolean) = decode(from, {}, Cut(0, 0, open, samples))

    private fun decode(from: Long, step: (Long) -> Unit, out: Cut) {
        if (from > 0) extractor.seekTo(from, MediaExtractorCompat.SEEK_TO_PREVIOUS_SYNC)
        if (mime == MediaFormat.MIMETYPE_AUDIO_RAW) return raw(out, step)
        val codec = decoder()
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            run(codec, out, step)
        } catch (e: CancellationException) {
            // è una IllegalStateException anche lei, ma i dati erano buoni: si è annullato
            throw e
        } catch (e: IllegalStateException) {
            // MediaCodec.CodecException compresa: i dati non sono quelli che dice il formato
            throw UnreadableException(tr(R.string.common_damaged_or_unreadable), e)
        } finally {
            runCatching { codec.stop() }
            codec.release()
        }
        if (!out.opened) throw UnreadableException(tr(R.string.convert_no_audio))
    }

    private fun decoder(): MediaCodec {
        val name = MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(MediaFormat.createAudioFormat(mime, format.int(MediaFormat.KEY_SAMPLE_RATE), format.int(MediaFormat.KEY_CHANNEL_COUNT)))
        return try {
            if (name != null) MediaCodec.createByCodecName(name) else MediaCodec.createDecoderByType(mime)
        } catch (e: Exception) {
            throw UnreadableException(tr(R.string.convert_codec_unsupported, Probe.of(file).audio ?: mime.removePrefix("audio/").uppercase()), e)
        }
    }

    private fun raw(out: Cut, step: (Long) -> Unit) {
        val rate = format.int(MediaFormat.KEY_SAMPLE_RATE)
        val channels = format.int(MediaFormat.KEY_CHANNEL_COUNT)
        val kind = kind(format)
        val order = if (encoding(format) in BIG_ENDIAN) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN
        var data = ByteBuffer.allocate(1 shl 16).order(order)
        while (true) {
            val time = time()
            if (time < 0) break
            val size = extractor.sampleSize.toInt()
            if (size > data.capacity()) data = ByteBuffer.allocate(size).order(order)
            data.clear()
            val n = extractor.readSampleData(data, 0)
            if (n < 0) break
            data.position(0).limit(n)
            step(time)
            if (!out.add(data, time, rate, channels, kind)) break
            extractor.advance()
        }
        if (!out.opened) throw UnreadableException(tr(R.string.convert_no_audio))
    }

    private fun run(codec: MediaCodec, out: Cut, step: (Long) -> Unit) {
        val info = MediaCodec.BufferInfo()
        var ended = false
        var idle = 0
        while (true) {
            // si aspetta solo se non c'è altro da fare: con un'attesa a ogni pezzo un'ora di audio ci metteva venti minuti
            var fed = false
            if (!ended) {
                val i = codec.dequeueInputBuffer(0)
                if (i >= 0) {
                    fed = true
                    val time = time()
                    val into = codec.getInputBuffer(i)!!
                    val n = if (time < 0) -1 else extractor.readSampleData(into, 0)
                    if (n < 0) {
                        codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        ended = true
                    } else {
                        codec.queueInputBuffer(i, 0, n, time, 0)
                        extractor.advance()
                        step(time)
                    }
                }
            }
            val i = codec.dequeueOutputBuffer(info, if (fed) 0 else WAIT)
            if (i >= 0) {
                idle = 0
                val f = codec.getOutputFormat(i)
                val data = codec.getOutputBuffer(i)!!
                data.position(info.offset).limit(info.offset + info.size)
                val more = info.size == 0 || out.add(data.order(ByteOrder.nativeOrder()), info.presentationTimeUs, f.int(MediaFormat.KEY_SAMPLE_RATE), f.int(MediaFormat.KEY_CHANNEL_COUNT), kind(f))
                codec.releaseOutputBuffer(i, false)
                if (!more || info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
            } else if (ended) {
                // un codificatore che non finisce mai non deve fermare tutto
                step(-1)
                if (++idle > 1000) throw IOException("decoder")
            }
        }
    }

    override fun close() = extractor.release()

    /** Tiene solo i campioni dentro i limiti, al campione esatto. */
    private class Cut(private val from: Long, private val to: Long, private val open: (Int, Int, Long) -> Unit, private val samples: (ShortArray, Int) -> Boolean) {
        var opened = false
            private set
        private var rate = 0
        private var channels = 0
        private var next = -1L
        private var buffer = ShortArray(0)

        /** Falso quando si è arrivati alla fine. */
        fun add(data: ByteBuffer, time: Long, rate: Int, channels: Int, kind: Samples.Kind): Boolean {
            if (!opened) {
                opened = true
                this.rate = rate
                this.channels = minOf(channels, 2)
                open(rate, this.channels, time)
            }
            // a metà non può cambiare: il file che si scrive ne ha una sola
            if (rate != this.rate || minOf(channels, 2) != this.channels) throw UnreadableException(tr(R.string.common_damaged_or_unreadable))
            val most = data.remaining() / kind.bytes / channels * this.channels
            if (buffer.size < most) buffer = ShortArray(most)
            val n = Samples.convert(data, kind, channels, buffer) / this.channels
            if (next < 0) next = time * rate / 1_000_000
            val begin = (from * rate / 1_000_000 - next).coerceIn(0, n.toLong()).toInt()
            val end = if (to > 0) (to * rate / 1_000_000 - next).coerceIn(0, n.toLong()).toInt() else n
            next += n
            if (end > begin) {
                if (begin > 0) System.arraycopy(buffer, begin * this.channels, buffer, 0, (end - begin) * this.channels)
                if (!samples(buffer, (end - begin) * this.channels)) return false
            }
            return to <= 0 || next < to * rate / 1_000_000
        }
    }

    companion object {
        private const val WAIT = 5_000L

        fun MediaFormat.int(key: String) = if (containsKey(key)) getInteger(key) else 0
        fun MediaFormat.long(key: String) = if (containsKey(key)) getLong(key) else 0L

        private val BIG_ENDIAN = setOf(C.ENCODING_PCM_16BIT_BIG_ENDIAN, C.ENCODING_PCM_24BIT_BIG_ENDIAN, C.ENCODING_PCM_32BIT_BIG_ENDIAN)

        // quelli che Android non ha (gli AIFF) Media3 li scrive solo nella sua chiave
        private fun encoding(f: MediaFormat) = listOf("exo-pcm-encoding-int", MediaFormat.KEY_PCM_ENCODING).firstOrNull(f::containsKey)?.let(f::getInteger) ?: AudioFormat.ENCODING_PCM_16BIT

        private fun kind(f: MediaFormat) = when (encoding(f)) {
            AudioFormat.ENCODING_PCM_8BIT -> Samples.Kind.BITS_8
            AudioFormat.ENCODING_PCM_FLOAT -> Samples.Kind.FLOAT
            // i nomi di questi due ci sono da Android 12
            21, C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> Samples.Kind.BITS_24
            22, C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN -> Samples.Kind.BITS_32
            AudioFormat.ENCODING_PCM_16BIT, C.ENCODING_PCM_16BIT_BIG_ENDIAN -> Samples.Kind.BITS_16
            else -> throw UnreadableException(tr(R.string.common_damaged_or_unreadable))
        }
    }
}
