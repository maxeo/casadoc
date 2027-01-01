package net.maxeo.casadoc.soundedit

import android.content.Context
import android.media.MediaFormat
import net.maxeo.casadoc.convert.media.Mp4Samples
import net.maxeo.casadoc.convert.media.SoundSink
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.studio.sound
import net.maxeo.casadoc.video.SaveFormat
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Un audio tagliato diventa un file nuovo: si ricomprime sempre, perché copiando i pezzi compressi si taglierebbe solo dove vogliono loro. */
object SoundExport {
    /** I formati che questo telefono sa scrivere, nell'ordine in cui si propongono. */
    fun formats() = net.maxeo.casadoc.studio.abilities.sounds.sorted()

    /** Il formato da proporre per [file]: il suo, se si può, o M4A. */
    fun like(file: File): SaveFormat = formats().let { all ->
        val extension = when (file.extension.lowercase()) {
            "ogg", "oga" -> "opus"
            "aif", "aiff" -> "wav"
            else -> file.extension.lowercase()
        }
        all.find { it.extension == extension } ?: all.find { it == SaveFormat.M4A } ?: all.first()
    }

    /** Quanto pesa, circa, [project] in [format], che qui si fa a [rate] Hz e con [channels] canali. */
    fun bytes(format: SaveFormat, length: Long, rate: Int, channels: Int): Long = when (format) {
        SaveFormat.WAV -> 44 + length * rate / 1_000_000 * channels * 2
        SaveFormat.FLAC -> length * rate / 1_000_000 * channels * 2 * 6 / 10
        else -> length * kbps(format) / 8000 * (channels + 1) / 3
    }

    private fun kbps(format: SaveFormat) = when (format) {
        SaveFormat.M4A -> 192
        SaveFormat.OPUS -> 160
        else -> 256
    }

    /** Scrive [project] in [file]; [source] dà i file da cui viene, letti al campione. Bloccante, e lungo. */
    fun write(context: Context, file: File, project: SoundProject, format: SaveFormat, tags: SoundTags, source: (File) -> SoundSource, name: String, progress: Progress) {
        val mix = SoundMix(project, source)
        SoundSink.open(file, format.sound, mix.rate, mix.channels, kbps(format)).use { sink ->
            var done = 0L
            mix.write { b, count ->
                sink.write(b, count)
                done += count / mix.channels
                progress.step(done * 1000 / mix.frames.coerceAtLeast(1), 1000, name)
            }
            // il codificatore AAC si tiene l'ultimo pezzo: dietro ci vuole altro, e si perde quello
            if (format == SaveFormat.M4A) sink.write(ShortArray(TAIL * mix.channels), TAIL * mix.channels)
            sink.finish()
        }
        tags.put(file, format, project.length, if (format == SaveFormat.M4A) gap(file, mix.frames, mix.rate) else null)
    }

    /** Dove sta il suono nell'M4A [file], che ne ha [frames] fotogrammi a [rate] Hz; null se non si sa quanto silenzio mette questo codificatore. */
    private fun gap(file: File, frames: Long, rate: Int): SoundGap? {
        if (SoundSink.encoder(MediaFormat.MIMETYPE_AUDIO_AAC)?.let { it.startsWith("c2.android.") || it.startsWith("OMX.google.") } != true) return null
        val t = try {
            Mp4Samples(file).use { it.tracks.single() }
        } catch (e: IOException) {
            return null
        }
        val real = frames * t.rate / rate
        val after = t.sizes.size * 1024L - SILENCE - real
        return if (after < 0) null else SoundGap(SILENCE, after.toInt(), real)
    }

    /** Quanto silenzio mette all'inizio il codificatore AAC di Android, e quanto gliene si dà in fondo, in fotogrammi. */
    private const val SILENCE = 2048
    private const val TAIL = 3072
}

/** Il suono intero come se fosse un file WAV, senza scriverlo: se ne può chiedere un pezzo qualunque, e si calcola adesso. Lo ascoltano il telefono e il browser. */
class SoundStream(private val mix: SoundMix) {
    private val frame = mix.channels * 2
    val size = HEAD + mix.frames * frame

    private val head: ByteArray by lazy {
        val data = mix.frames * frame
        ByteBuffer.allocate(HEAD.toInt()).order(ByteOrder.LITTLE_ENDIAN).put("RIFF".toByteArray()).putInt((data + 36).toInt()).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(mix.channels.toShort())
            .putInt(mix.rate).putInt(mix.rate * frame).putShort(frame.toShort()).putShort(16).put("data".toByteArray()).putInt(data.toInt()).array()
    }

    /** I [length] byte da [from] in poi. */
    fun write(from: Long, length: Long, out: OutputStream) {
        val to = minOf(from + length, size)
        if (from < HEAD) out.write(head, from.toInt(), (minOf(to, HEAD) - from).toInt())
        val begin = maxOf(0, from - HEAD)
        val end = to - HEAD
        if (end <= begin) return
        var at = begin / frame * frame
        var bytes = ByteArray(0)
        mix.write(begin / frame, (end + frame - 1) / frame) { b, count ->
            if (bytes.size < count * 2) bytes = ByteArray(count * 2)
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(b, 0, count)
            // il primo e l'ultimo fotogramma si possono chiedere a metà
            val skip = (begin - at).coerceAtLeast(0).toInt()
            out.write(bytes, skip, minOf(count * 2L, end - at).toInt() - skip)
            at += count * 2
        }
    }

    companion object {
        const val HEAD = 44L
    }
}
