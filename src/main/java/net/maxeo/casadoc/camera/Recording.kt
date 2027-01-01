package net.maxeo.casadoc.camera

import android.content.ContentProviderOperation
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.MediaCodec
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
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.retouch.VideoSource
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.PairCapture
import net.maxeo.casadoc.video.PairLook
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private fun pendingVideo(resolver: ContentResolver, name: String): Uri {
    val values = ContentValues().apply {
        put(Media.DISPLAY_NAME, name)
        put(Media.MIME_TYPE, "video/mp4")
        put(Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/CasaDoc/")
        put(Media.IS_PENDING, 1)
    }
    return checkNotNull(resolver.insert(Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values))
}

/** Porta nella galleria una ripresa che non ha potuto entrare nel suo documento. */
internal fun toGallery(context: Context, file: File) {
    val resolver = context.contentResolver
    val uri = pendingVideo(resolver, file.name)
    try {
        checkNotNull(resolver.openOutputStream(uri, "w")).use { out -> file.inputStream().use { it.copyTo(out) } }
        resolver.update(uri, ContentValues().apply { put(Media.IS_PENDING, 0) }, null, null)
    } catch (e: Exception) {
        resolver.delete(uri, null, null)
        throw e
    }
    file.delete()
}

internal data class Track(val width: Int, val height: Int, val fps: Int, val rotation: Int)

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
 * Una ripresa: un filmato della prima fotocamera e uno per ogni volta che si accende la seconda. [startSecond] e [stopSecond] vanno su un
 * thread a parte, mai insieme tra loro né con [finish]; il resto sullo stesso thread della fotocamera.
 * Solo [finish] pubblica i file, dopo averli controllati. Uscendo in qualunque altro modo si cancellano anche le righe in sospeso.
 */
internal class Recording(
    @Suppress("UNUSED_PARAMETER") reserved: Reserved,
    private val context: Context,
    tracks: List<Track>,
    private val audio: Boolean,
    private val mic: AudioDeviceInfo?,
    private val output: File? = null,
    secondOn: Boolean = tracks.size == 2,
    /** Quanti fotogrammi al secondo si riprendono davvero, se il video è rallentato o accelerato. */
    private val rate: Double? = null,
    private val onSecondError: () -> Unit = {},
    private val onError: () -> Unit,
) : AutoCloseable {
    /** Dove finisce un filmato: una riga di MediaStore in sospeso, o un file privato che prima della pubblicazione sta accanto. */
    private sealed interface Film
    private data class Shared(val uri: Uri) : Film
    private data class Private(val file: File) : Film
    private class Shot(val film: Film, val recorder: MediaRecorder, val fromStart: Boolean, val pauses: Pauses = Pauses())
    private class Done(val film: Film, val length: Long, val firstNs: Long, val lastNs: Long, val fromStart: Boolean, val toEnd: Boolean, val pauses: Pauses)

    private val resolver = context.contentResolver
    private val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS", Locale.ROOT))
    private val secondTrack = tracks.getOrNull(1)
    private var pending: Film? = null
    private var recorder: MediaRecorder? = null
    /** Resta la stessa per tutta la ripresa: a cambiare è il registratore che la legge. */
    private var secondInput: Surface? = null
    @Volatile private var shot: Shot? = null
    private val done = mutableListOf<Done>()
    private var shots = 0
    val surfaces: List<Surface>

    init {
        require(tracks.size in 1..2)
        try {
            val main = prepare(tracks.first(), audio) {
                it.prepareInto(pending ?: newFilm(0).also { film -> pending = film })
            }
            recorder = main
            surfaces = listOfNotNull(main.surface, secondTrack?.let { openInput(it, secondOn) })
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    /** Zero è la prima ripresa, poi le accensioni della seconda. */
    private fun newFilm(number: Int): Film = when {
        output != null -> Private(if (number == 0) output else secondRecording(output, number))
        else -> Shared(pendingVideo(resolver, if (number == 0) "CasaDoc_$stamp.mp4" else "CasaDoc_${stamp}_${number + 1}.mp4"))
    }

    private fun MediaRecorder.prepareInto(film: Film) = when (film) {
        is Shared -> prepareInto(film.uri)
        is Private -> prepareInto(captureAside(film.file))
    }

    // Il descrittore deve restare aperto finché il registratore non è pronto.
    private fun MediaRecorder.prepareInto(uri: Uri) = checkNotNull(resolver.openFileDescriptor(uri, "rwt")).use {
        setOutputFile(it.fileDescriptor)
        prepare()
    }

    private fun MediaRecorder.prepareInto(file: File) {
        setOutputFile(file.path)
        prepare()
    }

    private fun openInput(track: Track, on: Boolean): Surface {
        val input = MediaCodec.createPersistentInputSurface()
        secondInput = input
        if (on) prepareSecond(true) else {
            // La superficie prende la misura dal primo registratore che la usa: la fotocamera la deve già trovare giusta.
            val trial = WorkFiles.file("camera", "mp4")
            try {
                prepare(track, false, input) { it.prepareInto(trial) }.release()
            } finally {
                trial.delete()
            }
        }
        return input
    }

    private fun prepareSecond(fromStart: Boolean) {
        val film = newFilm(++shots)
        try {
            shot = Shot(film, prepare(checkNotNull(secondTrack), false, secondInput) { it.prepareInto(film) }, fromStart)
        } catch (e: Exception) {
            delete(film)
            throw e
        }
    }

    /** Un file nuovo per un'altra accensione; le richieste alla fotocamera partono dopo. */
    fun startSecond() {
        prepareSecond(false)
        try {
            shot!!.recorder.start()
        } catch (e: Exception) {
            dropSecond()
            throw e
        }
    }

    /** Alla fine la seconda era accesa ma il suo filmato non si è potuto tenere. */
    var emptySecond = false
        private set

    /** Chiude il filmato della seconda e lo tiene se è abbastanza lungo e si legge; falso se non c'è rimasto. */
    fun stopSecond(firstNs: Long, lastNs: Long, toEnd: Boolean = false): Boolean {
        val current = shot ?: return true
        shot = null
        try {
            current.recorder.stop()
            check(longEnough(firstNs, lastNs, current.pauses))
            done += Done(current.film, duration(current.film), firstNs, lastNs, current.fromStart, toEnd, current.pauses)
            return true
        } catch (_: Exception) {
            delete(current.film)
            return false
        } finally {
            current.recorder.release()
        }
    }

    private fun dropSecond() {
        val current = shot ?: return
        shot = null
        runCatching { current.recorder.release() }
        delete(current.film)
    }

    private fun delete(film: Film) {
        when (film) {
            is Shared -> runCatching { resolver.delete(film.uri, null, null) }
            is Private -> captureAside(film.file).delete()
        }
    }

    private fun prepare(track: Track, sound: Boolean, input: Surface? = null, output: (MediaRecorder) -> Unit): MediaRecorder {
        if (supports(MediaFormat.MIMETYPE_VIDEO_HEVC, track.width, track.height, track.fps)) {
            try {
                return prepare(track, sound, input, MediaRecorder.VideoEncoder.HEVC, output)
            } catch (e: Exception) {
                // Il secondo encoder HEVC può non essere disponibile anche se il primo è partito.
                if (!supports(MediaFormat.MIMETYPE_VIDEO_AVC, track.width, track.height, track.fps)) throw e
            }
        }
        return prepare(track, sound, input, MediaRecorder.VideoEncoder.H264, output)
    }

    private fun prepare(track: Track, sound: Boolean, input: Surface?, encoder: Int, output: (MediaRecorder) -> Unit): MediaRecorder {
        @Suppress("DEPRECATION")
        val recorder = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
        try {
            if (sound) recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setVideoEncoder(encoder)
            recorder.setVideoSize(track.width, track.height)
            recorder.setVideoFrameRate(track.fps)
            // il registratore riscrive i tempi dei fotogrammi che riceve
            if (rate != null) recorder.setCaptureRate(rate)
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
            val failed = if (input == null) onError else onSecondError
            input?.let(recorder::setInputSurface)
            output(recorder)
            if (sound && mic != null) recorder.setPreferredDevice(mic)
            recorder.setOnErrorListener { _, _, _ -> failed() }
            recorder.setOnInfoListener { _, what, _ ->
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_APPROACHING ||
                    what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED) failed()
            }
            return recorder
        } catch (e: Exception) {
            recorder.release()
            throw e
        }
    }

    fun start() {
        try {
            recorder!!.start()
            shot?.recorder?.start()
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    fun level(): Float = if (!audio) 0f else runCatching { amplitude(recorder!!.maxAmplitude) }.getOrDefault(0f)

    /** Le pause del filmato principale. */
    val pauses = Pauses()

    /** Ferma i filmati senza chiuderli; [now] è l'orologio del sensore. I fotogrammi continuano ad arrivare e il registratore li butta. */
    fun pause(now: () -> Long) {
        pauses.pause(now())
        recorder!!.pause()
        shot?.let {
            it.pauses.pause(now())
            it.recorder.pause()
        }
    }

    fun resume(now: () -> Long) {
        pauses.resume(now())
        recorder!!.resume()
        shot?.let {
            it.pauses.resume(now())
            it.recorder.resume()
        }
    }

    // CameraDevice.close può attendere per secondi un buffer del sensore.
    // Fermiamo subito anche il microfono, prima di sganciare le superfici.
    fun halt() {
        // in pausa un video accelerato perderebbe l'ultimo fotogramma, ed è già senza microfono
        if (rate != null) return
        runCatching { recorder?.pause() }
        runCatching { shot?.recorder?.pause() }
    }

    /** [secondNs] sono il primo e l'ultimo fotogramma della seconda, se era ancora accesa. */
    fun finish(firstNs: Long, secondNs: Pair<Long, Long>, filter: CameraFilter?, look: PairLook, capture: PairCapture?): List<Clip> {
        try {
            recorder!!.stop()
            emptySecond = !stopSecond(secondNs.first, secondNs.second, toEnd = true)
            release()
            val main = pending!!
            val length = duration(main)
            val films = publish(listOf(main) + done.map { it.film })
            val file = films.first()
            val seconds = done.zip(films.drop(1)) { it, f -> SecondShot(f, it.firstNs, it.lastNs, firstFrame(f), it.fromStart, it.toEnd, it.length, it.pauses) }
            val clips = recordedClips(file, length, firstNs, firstFrame(file), filter, look, capture, seconds, pauses)
            pending = null
            done.clear()
            return clips
        } finally {
            close()
        }
    }

    private fun firstFrame(file: File) = VideoSource.frames(context, file, 0).firstOrNull() ?: 0

    /** Tutti i filmati insieme, o nessuno. */
    private fun publish(films: List<Film>): List<File> {
        val rows = films.filterIsInstance<Shared>()
        if (rows.isNotEmpty()) resolver.applyBatch(MediaStore.AUTHORITY, rows.mapTo(ArrayList()) {
            ContentProviderOperation.newUpdate(it.uri).withValue(Media.IS_PENDING, 0).withExpectedCount(1).build()
        })
        return try {
            films.map { film ->
                when (film) {
                    // MediaStore può cambiare il nome alla pubblicazione, per esempio se il nome esiste già.
                    is Shared -> path(film.uri)
                    is Private -> film.file.also(::publishCapture)
                }
            }
        } catch (e: Exception) {
            films.filterIsInstance<Private>().forEach { it.file.delete() }
            throw e
        }
    }

    private fun duration(film: Film) = when (film) {
        is Shared -> duration(film.uri)
        is Private -> duration { setDataSource(captureAside(film.file).path) }
    }

    private fun duration(uri: Uri) = duration {
        checkNotNull(resolver.openFileDescriptor(uri, "r")).use { setDataSource(it.fileDescriptor) }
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
        recorder?.let { runCatching { it.release() } }
        recorder = null
        dropSecond()
        secondInput?.release()
        secondInput = null
    }

    override fun close() {
        release()
        (listOfNotNull(pending) + done.map { it.film }).forEach(::delete)
        pending = null
        done.clear()
    }
}
