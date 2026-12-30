@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.retouch

import android.content.Context
import android.media.MediaExtractor
import android.media.metrics.LogSessionId
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.MediaFormatUtil
import androidx.media3.container.Mp4OrientationData
import androidx.media3.muxer.BufferInfo
import androidx.media3.muxer.Mp4Muxer
import androidx.media3.muxer.SeekableMuxerOutput
import androidx.media3.transformer.Codec
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.InAppMp4Muxer
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.TransformationRequest
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/** Taglia un video con Media3 Transformer. Bloccante; a metà lancia [kotlinx.coroutines.CancellationException] se si annulla. */
class VideoCut(private val context: Context, private val source: VideoSource, private val range: TrimRange, private val mute: Boolean) {
    /** Com'è andata: se si è dovuto ricomprimere tutto il video, e se l'audio ha cambiato formato. */
    class Result(val recompressed: Boolean, val audioChanged: Boolean)

    /** Quanto spazio serve, al massimo: con più tracce audio il video passa da un file di appoggio. */
    val weight get() = (source.file.length() * 13 / 10 * range.kept / range.length + (8L shl 20)) * if (several) 2 else 1
    private val several get() = !mute && source.audio.size > 1

    fun run(target: File, progress: Progress): Result {
        // più tracce audio Transformer non le sa tenere: lui fa il video, le tracce si copiano poi come sono
        if (several && source.strange.isNotEmpty()) throw FileProblem(UiText(R.string.retouch_video_tracks))
        val video = if (several) File(target.parentFile, UUID.randomUUID().toString()) else target
        try {
            val result = export(video, progress, if (several) 80 else 100)
            if (several) join(video, target, progress)
            check(target)
            return Result(result.videoConversionProcess == ExportResult.CONVERSION_PROCESS_TRANSCODED, !several && !mute && source.audio.singleOrNull().let { it != null && it != result.audioMimeType && result.audioMimeType != null })
        } finally {
            if (several) video.delete()
        }
    }

    private fun export(target: File, progress: Progress, share: Int): ExportResult {
        val thread = HandlerThread("video-cut").apply { start() }
        val handler = Handler(thread.looper)
        val done = CountDownLatch(1)
        var result: ExportResult? = null
        var error: Exception? = null
        var dimmed = false
        var transformer: Transformer? = null
        val percent = AtomicInteger()
        try {
            handler.post {
                try {
                    val clip = MediaItem.ClippingConfiguration.Builder().setStartPositionUs(range.start).apply { if (range.end < range.length) setEndPositionUs(range.end) }.build()
                    val item = EditedMediaItem.Builder(MediaItem.Builder().setUri(Uri.fromFile(source.file)).setClippingConfiguration(clip).build()).setRemoveAudio(mute || several).build()
                    transformer = Transformer.Builder(context)
                        .setLooper(thread.looper)
                        .experimentalSetTrimOptimizationEnabled(true)
                        // Per i verticali senza rotazione conserva i pixel in verticale anche quando ricomprime.
                        .setPortraitEncodingEnabled(source.rotation % 180 == 0)
                        .setEncoderFactory(SameQuality())
                        .setMuxerFactory(InAppMp4Muxer.Factory())
                        // a un telefono lento un fotogramma 4K può costare molto: a decidere di smettere è chi guarda
                        .setMaxDelayBetweenMuxerSamplesMs(120_000)
                        .addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                result = exportResult
                                done.countDown()
                            }

                            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                                error = exportException
                                done.countDown()
                            }

                            override fun onFallbackApplied(composition: Composition, originalTransformationRequest: TransformationRequest, fallbackTransformationRequest: TransformationRequest) {
                                if (fallbackTransformationRequest.hdrMode == originalTransformationRequest.hdrMode) return
                                // perderebbe l'HDR senza dirlo
                                dimmed = true
                                done.countDown()
                            }
                        }).build().also { it.start(item, target.path) }
                } catch (e: Exception) {
                    error = e
                    done.countDown()
                }
            }
            val holder = ProgressHolder()
            while (!done.await(250, TimeUnit.MILLISECONDS)) {
                handler.post { transformer?.let { if (it.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) percent.set(maxOf(percent.get(), holder.progress)) } }
                percent.get().let { progress.step(it.toLong() * share / 100, if (it == 0) 0 else 100, source.file.name) }
            }
        } finally {
            // prima che il file di appoggio si cancelli non ci deve più scrivere nessuno
            val stopped = CountDownLatch(1)
            handler.post {
                runCatching { if (result == null) transformer?.cancel() }
                stopped.countDown()
            }
            stopped.await(10, TimeUnit.SECONDS)
            thread.quitSafely()
        }
        if (dimmed || source.hdr && error != null) throw FileProblem(UiText(R.string.retouch_video_hdr))
        error?.let {
            AppLog.error(TAG, LogEvent.TRIM, it)
            throw FileProblem(UiText(R.string.retouch_video_failed))
        }
        return result!!
    }

    /** Il video di [video] con le tracce audio dell'originale, copiate senza ricomprimerle. */
    private fun join(video: File, target: File, progress: Progress) {
        val turn = VideoSource.open(context, video).rotation
        Mp4Muxer.Builder(SeekableMuxerOutput.of(FileOutputStream(target))).build().use { muxer ->
            VideoSource.read(context, video) { v ->
                VideoSource.read(context, source.file) { a ->
                    muxer.addMetadataEntry(Mp4OrientationData(turn))
                    val picture = formats(v).single { MimeTypes.isVideo(it.second.sampleMimeType) }
                    val to = HashMap<Int, Int>()
                    val pictureTo = muxer.addTrack(picture.second)
                    for ((i, format) in formats(a)) if (MimeTypes.isAudio(format.sampleMimeType)) to[i] = muxer.addTrack(format)
                    v.selectTrack(picture.first)
                    to.keys.forEach(a::selectTrack)
                    a.seekTo(range.start, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    var buffer = ByteBuffer.allocateDirect(1 shl 20)
                    fun copy(x: androidx.media3.exoplayer.MediaExtractorCompat, track: Int, time: Long): Boolean {
                        val size = x.sampleSize.toInt()
                        if (size > buffer.capacity()) buffer = ByteBuffer.allocateDirect(size * 2)
                        buffer.clear()
                        x.readSampleData(buffer, 0)
                        buffer.position(0)
                        buffer.limit(size)
                        muxer.writeSampleData(track, buffer, BufferInfo(time, size, if (x.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) C.BUFFER_FLAG_KEY_FRAME else 0))
                        return x.advance()
                    }
                    // un po' dell'uno e un po' dell'altro, come vanno letti
                    var pictures = true
                    var sounds = true
                    while (pictures || sounds) {
                        val soundTime = a.sampleTime - range.start
                        if (sounds && (a.sampleTrackIndex < 0 || a.sampleTime >= range.end)) sounds = false
                        else if (sounds && (!pictures || soundTime <= v.sampleTime)) {
                            sounds = if (soundTime < 0) a.advance() else copy(a, to.getValue(a.sampleTrackIndex), soundTime)
                        } else if (pictures) {
                            progress.step(80 + (v.sampleTime * 20 / range.kept).coerceIn(0, 20), 100, source.file.name)
                            pictures = copy(v, pictureTo, v.sampleTime)
                        }
                    }
                }
            }
        }
    }

    private fun formats(x: androidx.media3.exoplayer.MediaExtractorCompat): List<Pair<Int, Format>> = (0 until x.trackCount).map { it to MediaFormatUtil.createFormatFromMediaFormat(x.getTrackFormat(it)) }

    /** Rilegge la copia: se non è come doveva non la si tiene. Il giro scritto nel file può cambiare: ricomprimendo, Transformer può girare i punti. */
    private fun check(target: File) {
        val check = runCatching { VideoSource.open(context, target) }
        val made = check.getOrNull()
        val sounds = if (mute) 0 else source.audio.size
        if (made == null || made.audio.size != sounds || abs(made.length - range.kept) > 1_500_000 || abs(made.aspect / source.aspect - 1) > .1f) {
            AppLog.error(TAG, LogEvent.TRIM_CHECK, check.exceptionOrNull())
            throw FileProblem(UiText(R.string.retouch_video_failed))
        }
    }

    /**
     * Gli encoder di sempre, con la qualità dell'originale e senza ripiegare su misure più piccole. A dichiarare la qualità a Transformer nel modo
     * solito, lui ricomprimerebbe tutto anche quando non serve.
     */
    private inner class SameQuality : Codec.EncoderFactory {
        private val real = DefaultEncoderFactory.Builder(context).setEnableFallback(false)
            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate((source.bitrate * 1.3).toInt()).build()).build()

        override fun createForAudioEncoding(format: Format, logSessionId: LogSessionId?) = real.createForAudioEncoding(format, logSessionId)
        override fun createForVideoEncoding(format: Format, logSessionId: LogSessionId?) = real.createForVideoEncoding(format, logSessionId)
    }

    private companion object {
        const val TAG = "CasadocVideo"
    }
}
