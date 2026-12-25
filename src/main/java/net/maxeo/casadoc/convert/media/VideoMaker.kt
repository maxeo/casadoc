@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.convert.media

import android.content.Context
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Clock
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultAssetLoaderFactory
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import net.maxeo.casadoc.R
import net.maxeo.casadoc.convert.data.Notes
import net.maxeo.casadoc.convert.media.SoundReader.Companion.int
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.media.LocalPlayer
import net.maxeo.casadoc.media.Probe
import net.maxeo.casadoc.view.UnreadableException
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Un MP4 che si apre ovunque: le tracce che lo sono già si copiano senza ricodificarle, le altre diventano H.264 e AAC. */
internal object VideoMaker {
    private val COPIED = setOf(MimeTypes.VIDEO_H264, MimeTypes.VIDEO_H265)

    /**
     * Da [from] a [to] in millisecondi; [to] è 0 per arrivare in fondo e [longest] è 0 per non cambiare misura. Con [still] serve solo a prenderne i
     * fotogrammi: niente audio, e sempre H.264.
     */
    fun write(context: Context, source: File, target: File, longest: Int, from: Long, to: Long, notes: Notes, still: Boolean = false, step: (Long, Long) -> Unit) {
        val extractor = LocalPlayer.extractor(context, source)
        val tracks = try {
            (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
        } finally {
            extractor.release()
        }
        fun mime(f: MediaFormat) = f.getString(MediaFormat.KEY_MIME).orEmpty()
        val video = tracks.firstOrNull { mime(it).startsWith("video/") } ?: throw UnreadableException(Probe.of(source).video?.let { tr(R.string.convert_codec_unsupported, it) } ?: tr(R.string.convert_video_unsupported))
        val audio = tracks.firstOrNull { mime(it).startsWith("audio/") }
        val turned = video.int(MediaFormat.KEY_ROTATION) % 180 != 0
        val width = video.int(if (turned) MediaFormat.KEY_HEIGHT else MediaFormat.KEY_WIDTH)
        val height = video.int(if (turned) MediaFormat.KEY_WIDTH else MediaFormat.KEY_HEIGHT)
        val smaller = longest > 0 && maxOf(width, height) > longest
        // con una traccia che il telefono non sa leggere si salva almeno il resto
        val silent = !still && audio != null && mime(audio) != MimeTypes.AUDIO_AAC && mime(audio) != MimeTypes.AUDIO_RAW && !canDecode(audio)
        if (silent) notes.add(UiText(R.string.convert_note_audio_lost))

        val item = MediaItem.Builder().setUri(LocalPlayer.uriOf(source)).setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder().setStartPositionMs(from).setEndPositionMs(if (to > 0) to else C.TIME_END_OF_SOURCE).build()).build()
        val edited = EditedMediaItem.Builder(item).setRemoveAudio(silent || still).apply {
            if (smaller) setEffects(Effects(emptyList(), listOf(Presentation.createForHeight(even(height.toDouble() * longest / maxOf(width, height))))))
        }.build()
        val transfer = if (video.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) video.getInteger(MediaFormat.KEY_COLOR_TRANSFER) else 0
        val bright = transfer == MediaFormat.COLOR_TRANSFER_HLG || transfer == MediaFormat.COLOR_TRANSFER_ST2084
        val encodes = mime(video) !in COPIED || smaller || from > 0 || still && mime(video) != MimeTypes.VIDEO_H264
        val composition = Composition.Builder(EditedMediaItemSequence.Builder(edited).build()).apply {
            // H.264 non porta le luci in più dei video HDR
            if (bright && encodes) setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
        }.build()
        if (bright && encodes) notes.add(UiText(R.string.convert_note_hdr_lost))

        // Transformer vuole un thread che riceva i suoi messaggi: quello di lavoro aspetta e basta
        val thread = HandlerThread("mp4").apply { start() }
        val handler = Handler(thread.looper)
        val done = CountDownLatch(1)
        var problem: Exception? = null
        var transformer: Transformer? = null
        try {
            handler.post {
                try {
                    transformer = Transformer.Builder(context).setLooper(thread.looper)
                        .setAssetLoaderFactory(DefaultAssetLoaderFactory(context, DefaultDecoderFactory.Builder(context).setEnableDecoderFallback(true).build(), Clock.DEFAULT, LocalPlayer.sources(context), DataSourceBitmapLoader.Builder(context).build()))
                        .apply {
                            if (encodes) setVideoMimeType(MimeTypes.VIDEO_H264)
                            if (audio != null && !still && mime(audio) != MimeTypes.AUDIO_AAC) setAudioMimeType(MimeTypes.AUDIO_AAC)
                        }
                        .addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, result: ExportResult) = done.countDown()
                            override fun onError(composition: Composition, result: ExportResult, e: ExportException) {
                                problem = e
                                done.countDown()
                            }
                        }).build().also { it.start(composition, target.path) }
                } catch (e: Exception) {
                    problem = e
                    done.countDown()
                }
            }
            val holder = ProgressHolder()
            var percent = 0
            while (!done.await(300, TimeUnit.MILLISECONDS)) {
                handler.post { transformer?.let { if (it.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) percent = holder.progress } }
                step(percent.toLong(), 100)
            }
        } finally {
            handler.post {
                transformer?.cancel()
                thread.quitSafely()
            }
            thread.join(5000)
        }
        problem?.let { throw explained(it) }
    }

    private fun explained(e: Exception): Exception = when ((e as? ExportException)?.errorCode) {
        ExportException.ERROR_CODE_DECODER_INIT_FAILED, ExportException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED, ExportException.ERROR_CODE_ENCODER_INIT_FAILED, ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED ->
            UnreadableException(tr(R.string.convert_video_unsupported), e)
        // chi scrive nella memoria piena deve sentirsi dire quello
        ExportException.ERROR_CODE_MUXING_FAILED -> IOException("mp4", e)
        else -> UnreadableException(tr(R.string.common_damaged_or_unreadable), e)
    }

    private fun canDecode(f: MediaFormat): Boolean = try {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(MediaFormat.createAudioFormat(f.getString(MediaFormat.KEY_MIME)!!, f.int(MediaFormat.KEY_SAMPLE_RATE), f.int(MediaFormat.KEY_CHANNEL_COUNT))) != null
    } catch (_: IllegalArgumentException) {
        false
    }

    private fun even(n: Double) = (Math.round(n / 2) * 2).toInt().coerceAtLeast(16)
}
