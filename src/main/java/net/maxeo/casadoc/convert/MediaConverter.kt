package net.maxeo.casadoc.convert

import android.content.Context
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import net.maxeo.casadoc.R
import net.maxeo.casadoc.convert.data.Notes
import net.maxeo.casadoc.convert.media.GifMaker
import net.maxeo.casadoc.convert.media.SoundReader
import net.maxeo.casadoc.convert.media.SoundSink
import net.maxeo.casadoc.convert.media.VideoMaker
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import java.io.File

/** Audio fra i formati che il telefono sa scrivere, e video in MP4, GIF o solo audio. */
object MediaConverter : Converter {
    // formati che né Android né il lettore dell'app sanno leggere, e suonerie fatte di note e non di suoni
    private val CLOSED = setOf("wma", "ra", "mid", "midi", "imy", "ota", "xmf", "mxmf", "rtttl", "rtx", "wmv", "asf", "rm", "rmvb", "ogv")
    private val SOUNDS = listOf(Target.MP3, Target.M4A, Target.OPUS, Target.FLAC, Target.WAV)

    override fun targets(context: Context, extension: String): List<Target> {
        if (extension in CLOSED) return emptyList()
        val sounds = SOUNDS.filter { it.extension != extension && SoundSink.can(it) }
        return when (FileTypes.of("a.$extension")?.kind) {
            FileKind.AUDIO -> sounds
            FileKind.VIDEO -> listOf(Target.MP4, Target.GIF) + sounds
            else -> emptyList()
        }
    }

    override fun convert(context: Context, source: File, target: Target, options: ConvertOptions, folder: File, progress: Progress): List<UiText> = reading {
        val notes = Notes()
        val file = File(folder, "${source.nameWithoutExtension}.${target.extension}")
        val step = { done: Long, total: Long -> progress.step(done, total, source.name) }
        step(0, 0)
        when (target) {
            Target.MP4 -> VideoMaker.write(context, source, file, options.longest, options.from, options.to, notes, step = step)
            Target.GIF -> gif(context, source, file, folder, options, notes, step)
            else -> SoundReader(context, source).use { sound(it, target, file, options, step) }
        }
        notes.all
    }

    /** Si passa da un MP4 provvisorio già corto e piccolo: va bene per tutti i video che l'app sa leggere, e i fotogrammi arrivano in fila. */
    private fun gif(context: Context, source: File, file: File, folder: File, options: ConvertOptions, notes: Notes, step: (Long, Long) -> Unit) {
        val longest = GifMaker.MAX_SECONDS * 1000L
        // un decimo in più dice se il video andava avanti
        val end = if (options.to > 0) minOf(options.to, options.from + longest + 100) else options.from + longest + 100
        val middle = File(folder, "middle.mp4")
        try {
            VideoMaker.write(context, source, middle, if (options.longest > 0) options.longest else GifMaker.SIDE, options.from, end, notes, true) { done, total -> step(done, total * 2) }
            val made = lengthOf(middle)
            if (made > longest) notes.add(UiText(R.string.convert_note_gif_cut, GifMaker.MAX_SECONDS))
            GifMaker.write(middle, file, folder, minOf(made, longest) * 1000) { done, total -> step(total + done, total * 2) }
        } finally {
            middle.delete()
        }
    }

    private fun sound(reader: SoundReader, target: Target, file: File, options: ConvertOptions, step: (Long, Long) -> Unit) {
        val from = options.from * 1000
        val to = options.to * 1000
        if (reader.duration in 1..from) throw UnreadableException(tr(R.string.convert_range_outside))
        val end = (if (to > 0) to else reader.duration).coerceAtLeast(from)
        val at = { time: Long -> if (time < 0 || end == 0L) step(0, 0) else step((time - from).coerceIn(0, end - from), end - from) }
        // lo stesso suono in un altro contenitore: non si perde niente
        if (target == Target.M4A && reader.mime == MediaFormat.MIMETYPE_AUDIO_AAC && copy(reader, file, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4, from, to, at)) return
        if (target == Target.OPUS && reader.mime == MediaFormat.MIMETYPE_AUDIO_OPUS && copy(reader, file, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG, from, to, at)) return
        if (target == Target.MP3 && reader.mime == MediaFormat.MIMETYPE_AUDIO_MPEG) {
            file.outputStream().buffered().use { out -> reader.copy(from, to, at) { data, _ -> while (data.hasRemaining()) out.write(data.get().toInt()) } }
            return
        }
        var sink: SoundSink? = null
        try {
            reader.decode(from, to, at, { rate, channels -> sink = SoundSink.open(file, target, rate, channels, kbps(target, options.quality)) }) { samples, n -> sink!!.write(samples, n) }
            sink!!.finish()
        } finally {
            sink?.close()
        }
    }

    /** Falso se il telefono non accetta quella traccia così com'è: allora si ricodifica. */
    private fun copy(reader: SoundReader, file: File, container: Int, from: Long, to: Long, step: (Long) -> Unit): Boolean {
        val muxer = MediaMuxer(file.path, container)
        try {
            val track = try {
                muxer.addTrack(reader.format).also { muxer.start() }
            } catch (_: IllegalStateException) {
                return false
            } catch (_: IllegalArgumentException) {
                return false
            }
            reader.copy(from, to, step) { data, info -> muxer.writeSampleData(track, data, info) }
            muxer.stop()
            return true
        } finally {
            runCatching { muxer.release() }
        }
    }

    /** La qualità scelta in kbit al secondo, per due canali. */
    private fun kbps(target: Target, quality: Int): Int {
        val steps = if (target == Target.OPUS) listOf(64, 128, 192) else if (target == Target.M4A) listOf(96, 160, 256) else listOf(128, 192, 320)
        return steps[if (quality < 70) 0 else if (quality < 95) 1 else 2]
    }

    /** In millisecondi. */
    private fun lengthOf(video: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(video.path)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
        } catch (e: RuntimeException) {
            throw UnreadableException(tr(R.string.convert_video_unsupported), e)
        } finally {
            retriever.release()
        }
    }
}
