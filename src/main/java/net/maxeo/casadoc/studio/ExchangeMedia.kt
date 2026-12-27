@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.studio

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.MediaExtractorCompat
import net.maxeo.casadoc.retouch.VideoSource
import net.maxeo.casadoc.video.exchange.MediaInfo
import net.maxeo.casadoc.video.exchange.MediaKind
import java.io.File
import kotlin.math.abs

/** Quello che lo scambio dei progetti con gli altri programmi (`video/exchange/`) vuole sapere di un file vero. */
class ExchangeMedia(private val context: Context, private val sources: Sources = Sources(context)) {
    /** Null se [file] non c'è o non si legge. Bloccante. */
    fun info(file: File): MediaInfo? {
        val known = sources.info(file) ?: return null
        val (width, height, rotation) = known
        if (Sources.isPhoto(file)) return MediaInfo(MediaKind.PHOTO, width = width, height = height, rotation = rotation, bytes = file.length())
        val length = sources.length(file)
        if (length <= 0) return null
        val video = width > 0
        val tracks = runCatching { VideoSource.read(context, file) { read(it, file, length) } }.getOrDefault(Tracks())
        // l'audio c'è anche se non dice come è fatto
        val channels = if (known.audio) tracks.channels.coerceAtLeast(1) else 0
        val sampleRate = tracks.sampleRate.takeIf { it > 0 } ?: 48_000
        return if (video) MediaInfo(MediaKind.VIDEO, length, tracks.cadence.fps, tracks.cadence.variable, width, height, rotation, channels, sampleRate, file.length())
        else MediaInfo(MediaKind.AUDIO, length, channels = channels, sampleRate = sampleRate, bytes = file.length())
    }

    private class Tracks(val cadence: Cadence = Cadence(0.0, false), val channels: Int = 0, val sampleRate: Int = 0)

    private fun read(x: MediaExtractorCompat, file: File, length: Long): Tracks {
        val formats = (0 until x.trackCount).map(x::getTrackFormat)
        fun mime(f: MediaFormat) = f.getString(MediaFormat.KEY_MIME).orEmpty()
        val sound = formats.firstOrNull { MimeTypes.isAudio(mime(it)) }
        val video = formats.indexOfFirst { MimeTypes.isVideo(mime(it)) }
        val cadence = if (video < 0) Cadence(0.0, false) else runCatching {
            x.selectTrack(video)
            val own = formats[video].long(MediaFormat.KEY_DURATION).takeIf { it > 0 } ?: length
            Cadence.of(listOf(0L, own / 2, own * 9 / 10).map { times(x, it) }, count(file), own)
        }.getOrDefault(Cadence(0.0, false))
        return Tracks(cadence, sound.long(MediaFormat.KEY_CHANNEL_COUNT).toInt(), sound.long(MediaFormat.KEY_SAMPLE_RATE).toInt())
    }

    private fun MediaFormat?.long(key: String) = if (this == null || !containsKey(key)) 0 else getNumber(key)?.toLong() ?: 0

    /** Gli istanti di una manciata di fotogrammi di seguito, dal fotogramma intero prima di [at]: leggerli tutti vorrebbe dire leggere tutto il file. */
    private fun times(x: MediaExtractorCompat, at: Long): List<Long> {
        x.seekTo(at, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val all = ArrayList<Long>()
        while (all.size < READ && x.sampleTrackIndex >= 0) {
            all += x.sampleTime
            if (!x.advance()) break
        }
        // nel file possono non essere in ordine di tempo: ai bordi ne mancherebbe qualcuno
        val sorted = all.filter { it >= all[0] }.distinct().sorted()
        return if (all.size < READ) sorted else sorted.dropLast(REORDERED)
    }

    /** Quanti fotogrammi ha il video; 0 se il file non lo dice. */
    private fun count(file: File): Long = runCatching {
        MediaMetadataRetriever().run {
            try {
                setDataSource(file.path)
                extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toLongOrNull() ?: 0
            } finally {
                release()
            }
        }
    }.getOrDefault(0)

    private companion object {
        const val READ = 80
        /** H.264 e HEVC non spostano un fotogramma più di così. */
        const val REORDERED = 16
    }
}

/** A che ritmo vanno i fotogrammi: [fps] in media, 0 se non si sa. */
internal data class Cadence(val fps: Double, val variable: Boolean) {
    companion object {
        /** Dagli istanti di alcuni tratti ([parts], in µs e in ordine), da quanti fotogrammi ci sono in tutto ([count], 0 se non si sa) e da quanto dura il video. */
        fun of(parts: List<List<Long>>, count: Long, length: Long): Cadence {
            val average = if (count > 1 && length > 0) count * 1e6 / length else 0.0
            val steady = parts.filter { it.size >= 3 && it.last() > it.first() }
            if (steady.isEmpty()) return Cadence(average, false)
            val rates = steady.map { (it.size - 1) * 1e6 / (it.last() - it.first()) }
            // il ritmo dei tratti è più esatto della media: la durata dell'ultimo fotogramma spesso è inventata
            val rate = steady.sumOf { it.size - 1 } * 1e6 / steady.sumOf { it.last() - it.first() }
            val variable = steady.any(::uneven) || rates.any { abs(it / rate - 1) > .005 } || average > 0 && abs(count - rate * length / 1e6) > 1.5 + count * .005
            return Cadence(if (variable && average > 0) average else rate, variable)
        }

        /** Un fotogramma lontano dal posto che avrebbe con un ritmo fisso; i piccoli scarti dei telefoni e i tempi al millesimo non contano. */
        private fun uneven(times: List<Long>): Boolean {
            val step = (times.last() - times.first()).toDouble() / (times.size - 1)
            return times.withIndex().any { (i, t) -> abs(t - times[0] - i * step) > step * .3 }
        }
    }
}
