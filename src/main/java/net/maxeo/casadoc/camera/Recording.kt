package net.maxeo.casadoc.camera

import android.content.ContentProviderOperation
import android.content.ContentValues
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.MediaStore.Video.Media
import android.view.Surface
import net.maxeo.casadoc.retouch.VideoSource
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.PairCapture
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.SecondView
import net.maxeo.casadoc.video.VideoProjects
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class Track(val width: Int, val height: Int, val fps: Int, val rotation: Int)

/**
 * Nel secondo video cerchiamo t + offset: se è partito dopo, l'offset è negativo. [starts] dice dove cade il primo fotogramma in ognuno dei
 * due file: nel primo c'è anche l'audio, che comincia un po' prima delle immagini.
 */
internal fun secondOffset(firstNs: Long, secondNs: Long, starts: List<Long> = emptyList()): Long =
    (if (firstNs > 0 && secondNs > 0) (firstNs - secondNs) / 1_000 else 0) + starts.getOrElse(1) { 0L } - starts.getOrElse(0) { 0L }

internal fun recordedClip(
    files: List<File>, end: Long, firstNs: List<Long>, effect: EffectKind?, layout: PairLayout, x: Float, y: Float, swapped: Boolean,
    starts: List<Long> = emptyList(),
): Clip = recordedClip(files, end, firstNs, effect, PairLook(layout, x, y, swapped), starts)

internal fun recordedClip(
    files: List<File>, end: Long, firstNs: List<Long>, effect: EffectKind?, look: PairLook,
    starts: List<Long>, capture: PairCapture? = null,
): Clip {
    // Prima del suo primo fotogramma il video sarebbe nero.
    val start = starts.firstOrNull()?.takeIf { it in 0 until end } ?: 0
    val second = files.getOrNull(1)?.let {
        val offset = secondOffset(firstNs.getOrElse(0) { 0L }, firstNs.getOrElse(1) { 0L }, starts)
        SecondView(it, offset, capture?.initial ?: look, capture?.moves(start, end).orEmpty())
    }
    return Clip(VideoProjects.newId(), files.first(), start, end, second = second,
        effects = if (effect == null) emptyList() else listOf(Effect(effect, 0, end)))
}

private val codecs by lazy { MediaCodecList(MediaCodecList.REGULAR_CODECS) }

private fun supports(mime: String, width: Int, height: Int, fps: Int): Boolean {
    val format = MediaFormat.createVideoFormat(mime, width, height).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        setInteger(MediaFormat.KEY_FRAME_RATE, fps)
    }
    return codecs.findEncoderForFormat(format) != null
}

internal fun canEncode(width: Int, height: Int, fps: Int): Boolean =
    supports(MediaFormat.MIMETYPE_VIDEO_HEVC, width, height, fps) || supports(MediaFormat.MIMETYPE_VIDEO_AVC, width, height, fps)

/**
 * Una ripresa, uno o due filmati. Tutte le operazioni, incluse apertura e chiusura, sullo stesso thread della fotocamera.
 * Solo [finish] pubblica i file, dopo aver controllato entrambi. Uscendo in qualunque altro modo si cancellano anche le righe in sospeso.
 */
internal class Recording(
    private val context: Context,
    tracks: List<Track>,
    private val audio: Boolean,
    private val mic: AudioDeviceInfo?,
    output: File? = null,
    private val onError: () -> Unit,
) : AutoCloseable {
    private val resolver = context.contentResolver
    private val privateFiles = output?.let { if (tracks.size == 1) listOf(it) else listOf(it, secondRecording(it)) }.orEmpty()
    private val pending = mutableListOf<Uri>()
    private val recorders = mutableListOf<MediaRecorder>()
    private val outputs = mutableListOf<Surface>()
    val surfaces: List<Surface> get() = outputs

    init {
        require(tracks.size in 1..2)
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS", Locale.ROOT))
        try {
            tracks.forEachIndexed { index, track ->
                val recorder = if (privateFiles.isEmpty()) {
                    val name = if (index == 0) "CasaDoc_$stamp.mp4" else "CasaDoc_${stamp}_2.mp4"
                    val uri = pendingVideo(name)
                    pending += uri
                    prepare(track, audio && index == 0) {
                        checkNotNull(resolver.openFileDescriptor(uri, "rwt")).use { descriptor ->
                            it.setOutputFile(descriptor.fileDescriptor)
                            it.prepare()
                        }
                    }
                } else {
                    val file = captureAside(privateFiles[index])
                    prepare(track, audio && index == 0) {
                        it.setOutputFile(file.path)
                        it.prepare()
                    }
                }
                recorders += recorder
                outputs += recorder.surface
            }
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    private fun pendingVideo(name: String): Uri {
        val values = ContentValues().apply {
            put(Media.DISPLAY_NAME, name)
            put(Media.MIME_TYPE, "video/mp4")
            put(Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/CasaDoc/")
            put(Media.IS_PENDING, 1)
        }
        return checkNotNull(resolver.insert(Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values))
    }

    private fun prepare(track: Track, sound: Boolean, output: (MediaRecorder) -> Unit): MediaRecorder {
        if (supports(MediaFormat.MIMETYPE_VIDEO_HEVC, track.width, track.height, track.fps)) {
            try {
                return prepare(track, sound, MediaRecorder.VideoEncoder.HEVC, output)
            } catch (e: Exception) {
                // Il secondo encoder HEVC può non essere disponibile anche se il primo è partito.
                if (!supports(MediaFormat.MIMETYPE_VIDEO_AVC, track.width, track.height, track.fps)) throw e
            }
        }
        return prepare(track, sound, MediaRecorder.VideoEncoder.H264, output)
    }

    private fun prepare(track: Track, sound: Boolean, encoder: Int, output: (MediaRecorder) -> Unit): MediaRecorder {
        @Suppress("DEPRECATION")
        val recorder = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
        try {
            if (sound) recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setVideoEncoder(encoder)
            recorder.setVideoSize(track.width, track.height)
            recorder.setVideoFrameRate(track.fps)
            val rate = when {
                track.width >= 3840 -> 45_000_000
                track.width >= 1920 -> 17_000_000
                else -> 9_000_000
            }
            recorder.setVideoEncodingBitRate(if (track.fps == 60) rate * 3 / 2 else rate)
            recorder.setOrientationHint(track.rotation)
            if (sound) {
                recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                recorder.setAudioChannels(1)
                recorder.setAudioSamplingRate(48_000)
                recorder.setAudioEncodingBitRate(128_000)
            }
            output(recorder)
            if (sound && mic != null) recorder.setPreferredDevice(mic)
            recorder.setOnErrorListener { _, _, _ -> onError() }
            recorder.setOnInfoListener { _, what, _ ->
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_APPROACHING ||
                    what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED) onError()
            }
            return recorder
        } catch (e: Exception) {
            recorder.release()
            throw e
        }
    }

    fun start() {
        try {
            recorders.forEach { it.start() }
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    fun level(): Float = if (!audio) 0f else runCatching { amplitude(recorders.first().maxAmplitude) }.getOrDefault(0f)

    // CameraDevice.close può attendere per secondi un buffer del sensore.
    // Fermiamo subito anche il microfono, prima di sganciare le superfici.
    fun pause() {
        recorders.forEach { runCatching { it.pause() } }
    }

    fun finish(firstNs: List<Long>, effect: EffectKind?, look: PairLook, capture: PairCapture?): Clip {
        try {
            recorders.forEach { it.stop() }
            release()
            if (privateFiles.isNotEmpty()) return finishPrivate(firstNs, effect, look, capture)
            val durations = pending.map { uri -> duration {
                checkNotNull(resolver.openFileDescriptor(uri, "r")).use { setDataSource(it.fileDescriptor) }
            } }
            val publish = pending.mapTo(ArrayList()) {
                ContentProviderOperation.newUpdate(it).withValue(Media.IS_PENDING, 0).withExpectedCount(1).build()
            }
            resolver.applyBatch(MediaStore.AUTHORITY, publish)
            // MediaStore può cambiare il nome alla pubblicazione, per esempio se il nome esiste già.
            val files = pending.map { path(it) }
            val clip = recordedClip(files, durations.first(), firstNs, effect, look,
                files.map { VideoSource.frames(context, it, 0).firstOrNull() ?: 0 }, capture)
            pending.clear()
            return clip
        } finally {
            close()
        }
    }

    private fun finishPrivate(firstNs: List<Long>, effect: EffectKind?, look: PairLook, capture: PairCapture?): Clip {
        val durations = privateFiles.map { file -> duration { setDataSource(captureAside(file).path) } }
        try {
            privateFiles.forEach(::publishCapture)
            return recordedClip(privateFiles, durations.first(), firstNs, effect, look,
                privateFiles.map { VideoSource.frames(context, it, 0).firstOrNull() ?: 0 }, capture)
        } catch (e: Exception) {
            privateFiles.forEach { it.delete() }
            throw e
        }
    }

    private fun duration(source: MediaExtractor.() -> Unit): Long {
        val extractor = MediaExtractor()
        try {
            extractor.source()
            val index = (0 until extractor.trackCount).first {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")
            }
            extractor.selectTrack(index)
            check(extractor.sampleSize > 0)
            return extractor.getTrackFormat(index).getLong(MediaFormat.KEY_DURATION).also { check(it > 0) }
        } finally {
            extractor.release()
        }
    }

    @Suppress("DEPRECATION")
    private fun path(uri: Uri): File = checkNotNull(resolver.query(uri, arrayOf(Media.DATA), null, null, null)).use {
        check(it.moveToFirst())
        File(it.getString(0))
    }

    private fun release() {
        recorders.forEach { runCatching { it.release() } }
        recorders.clear()
        outputs.forEach { runCatching { it.release() } }
        outputs.clear()
    }

    override fun close() {
        release()
        pending.forEach { runCatching { resolver.delete(it, null, null) } }
        pending.clear()
        privateFiles.forEach { captureAside(it).delete() }
    }
}
