@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.retouch

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.MediaExtractorCompat
import androidx.media3.muxer.Mp4Muxer
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.media.Probe
import java.io.File
import java.io.IOException

/** Quello che serve sapere di un video per tagliarlo. */
class VideoSource(val file: File, val length: Long, val audio: List<String>, val hdr: Boolean, val bitrate: Int, val rotation: Int, private val width: Int, private val height: Int) {
    /** Le tracce audio di cui l'mp4 non sa niente. */
    val strange get() = audio.filter { it !in Mp4Muxer.SUPPORTED_AUDIO_SAMPLE_MIME_TYPES }

    /** Come si vede, contando il giro: larghezza su altezza. */
    val aspect get() = if (rotation % 180 == 0) width.toFloat() / height else height.toFloat() / width

    companion object {
        /** Legge [file], o dice perché non si può tagliare. */
        fun open(context: Context, file: File): VideoSource {
            val formats = try {
                read(context, file) { x -> (0 until x.trackCount).map(x::getTrackFormat) }
            } catch (e: Exception) {
                throw FileProblem(UiText(R.string.retouch_video_container))
            }
            fun mime(f: MediaFormat) = f.getString(MediaFormat.KEY_MIME).orEmpty()
            val video = formats.firstOrNull { MimeTypes.isVideo(mime(it)) } ?: throw FileProblem(UiText(R.string.retouch_video_container))
            if (mime(video) !in Mp4Muxer.SUPPORTED_VIDEO_SAMPLE_MIME_TYPES) throw FileProblem(UiText(R.string.retouch_video_codec, Probe.mimeName(mime(video))))
            val (length, rotation) = runCatching {
                MediaMetadataRetriever().run {
                    setDataSource(file.path)
                    fun number(key: Int) = extractMetadata(key)?.toLongOrNull() ?: 0
                    (number(MediaMetadataRetriever.METADATA_KEY_DURATION) * 1000 to number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION).toInt()).also { release() }
                }
            }.getOrDefault(0L to 0)
            if (length < TrimRange.LEAST / 2) throw FileProblem(UiText(if (length > 0) R.string.retouch_video_short else R.string.retouch_video_container))
            val sounds = formats.filter { MimeTypes.isAudio(mime(it)) }
            val total = file.length() * 8_000_000 / length
            val transfer = if (video.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) video.getInteger(MediaFormat.KEY_COLOR_TRANSFER) else 0
            return VideoSource(file, length, sounds.map(::mime), transfer == MediaFormat.COLOR_TRANSFER_HLG || transfer == MediaFormat.COLOR_TRANSFER_ST2084,
                (total - sounds.size * 128_000).coerceIn(300_000, 200_000_000).toInt(), rotation, video.getInteger(MediaFormat.KEY_WIDTH), video.getInteger(MediaFormat.KEY_HEIGHT))
        }

        fun <T> read(context: Context, file: File, block: (MediaExtractorCompat) -> T): T {
            val x = MediaExtractorCompat(context)
            try {
                x.setDataSource(file.path)
                return block(x)
            } finally {
                x.release()
            }
        }

        /** Gli istanti dei fotogrammi intorno a [at], in ordine. */
        fun frames(context: Context, file: File, at: Long): List<Long> = try {
            read(context, file) { x ->
                val track = (0 until x.trackCount).first { MimeTypes.isVideo(x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)) }
                x.selectTrack(track)
                x.seekTo(maxOf(0, at - 1000), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                buildList {
                    // nel file possono non essere in ordine di tempo: si va un po' oltre
                    while (size < 3000) {
                        val time = x.sampleTime
                        if (x.sampleTrackIndex < 0 || time > at + 1_000_000) break
                        add(time)
                        if (!x.advance()) break
                    }
                }.sorted()
            }
        } catch (e: IOException) {
            emptyList()
        } catch (e: RuntimeException) {
            emptyList()
        }
    }
}
