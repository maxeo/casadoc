@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.studio

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaFormat
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import net.maxeo.casadoc.R
import net.maxeo.casadoc.convert.media.GifMaker
import net.maxeo.casadoc.convert.media.Mp4Samples
import net.maxeo.casadoc.convert.media.Mp4ToMkv
import net.maxeo.casadoc.convert.media.SoundSink
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.MediaScan
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.retouch.TrimRange
import net.maxeo.casadoc.retouch.VideoCut
import net.maxeo.casadoc.retouch.VideoSource
import net.maxeo.casadoc.video.ExportPlan
import net.maxeo.casadoc.video.SaveFormat
import net.maxeo.casadoc.video.SaveGroup
import net.maxeo.casadoc.video.VideoCodec
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.soundBytes
import kotlin.math.abs
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Il montaggio diventa un file nuovo, in Film/CasaDoc o in Musica/CasaDoc: un video in [format], compresso con [codec], o solo il suo audio. Bloccante; a metà
 * lancia [java.util.concurrent.CancellationException] se si annulla.
 */
class MontageExport(
    private val context: Context, private val sources: Sources, private val project: VideoProject, light: Boolean,
    /** Dove va il file, nella memoria del telefono. */
    private val folder: File? = null, private val format: SaveFormat = SaveFormat.MP4, private val codec: VideoCodec = VideoCodec.H264,
) {
    private val shown = if (format.group == SaveGroup.SOUND) null else ExportPlan.of(project, sources::info, light, format, codec) ?: throw FileProblem(UiText(R.string.studio_export_failed))
    val plan get() = checkNotNull(shown)

    /** Quanto spazio serve dove si lavora, oltre a quello del risultato. */
    private val aside = when (format) {
        SaveFormat.MKV -> plan.bytes * 13 / 10
        SaveFormat.GIF -> plan.width * plan.height * 4L * GifMaker.PER_SECOND * (project.length / 1_000_000 + 1)
        else -> 0
    } + (8L shl 20)

    fun run(progress: Progress): File {
        if (project.media.any { !it.isFile }) throw FileProblem(UiText(R.string.studio_missing_export))
        val name = Library.fileName(project.name.ifBlank { "Video" }, "." + format.extension)
        val to = folder ?: File(Environment.getExternalStoragePublicDirectory(if (format.group == SaveGroup.SOUND) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES), "CasaDoc")
        val volume = if (to.path.startsWith(context.filesDir.path)) context.filesDir else Environment.getExternalStorageDirectory()
        val size = shown?.bytes ?: soundBytes(format, project.length)
        val made = NewPlace.Phone(to, volume).create(name, size * 13 / 10 + (8L shl 20)) { target -> writeTo(target, progress) }
        MediaScan.scan(context, arrayOf(made.path), arrayOf(FileTypes.mimeOf(made.name)))
        return made
    }

    /** Scrive il risultato per chi ha chiesto la ripresa, fuori dalla galleria. */
    internal fun writeTo(file: File, progress: Progress) = when (format) {
        SaveFormat.MKV -> working { work ->
            val middle = File(work, "middle.mp4")
            val most = progress.part(0, 90)
            val rest = progress.part(90, 100)
            fun wrap() = Mp4ToMkv.copy(middle, file) { done, total -> rest.step(done, total, project.name) }
            val copied = plan.plainCut && copied(middle, most) && try {
                wrap()
                true
            } catch (e: Mp4Samples.Unsupported) {
                // una traccia che in un Matroska non si sa mettere com'è si ricomprime
                AppLog.info(TAG, LogEvent.TRIM, e)
                false
            }
            if (!copied) {
                encode(middle, most)
                wrap()
            }
            check(file)
        }
        SaveFormat.GIF -> working { work ->
            val middle = File(work, "middle.mp4")
            encode(middle, progress.part(0, 60))
            check(middle)
            val rest = progress.part(60, 100)
            GifMaker.write(middle, file, work, project.length) { done, total -> rest.step(done, total, project.name) }
        }
        else -> {
            if (format.group == SaveGroup.SOUND) working { sound(file, File(it, "sound.m4a"), progress) }
            else if (!plan.plainCut || !copied(file, progress)) encode(file, progress)
            check(file)
        }
    }

    /** Dà una cartella provvisoria nostra. */
    private fun working(block: (File) -> Unit) {
        val all = WorkFiles.folder("save-as")
        all.deleteRecursively()
        val work = File(all, UUID.randomUUID().toString())
        try {
            if (!work.mkdirs() || work.usableSpace < aside) throw FileProblem(FileOperations.NO_SPACE)
            block(work)
        } finally {
            all.deleteRecursively()
        }
    }

    /** Un avanzamento che va da [from] a [to] per cento di questo. */
    private fun Progress.part(from: Int, to: Int) = Progress { done, total, name -> step(if (total > 0) from + done * (to - from) / total else from.toLong(), 100, name) }

    /** Falso se il tratto non si è potuto copiare così com'è. */
    private fun copied(target: File, progress: Progress): Boolean = try {
        cut(target, progress)
        true
    } catch (e: FileProblem) {
        // un formato che non si può copiare (WebM, per esempio) si ricomprime; gli altri problemi si dicono
        if (!e.text.isAbout(R.string.retouch_video_codec) && !e.text.isAbout(R.string.retouch_video_container)) throw e
        AppLog.info(TAG, LogEvent.TRIM, e)
        false
    }

    /** Un tratto solo di un file: lo copia senza ricomprimerlo, se si può. */
    private fun cut(target: File, progress: Progress) {
        val c = project.clips.single()
        val source = VideoSource.open(context, c.file)
        VideoCut(context, source, TrimRange(c.start, c.end, source.length), false).run(target, progress)
    }

    private fun montage(curves: DuckCurves, toneMap: Int, hardware: Int) = (shown?.let { it.width to it.height } ?: (2 to 2)).let { (w, h) ->
        Montage(project, w, h, { f, t, pose -> Sources.frame(f, t, w, h, pose) }, { listOf(ClipSoundProcessor(it.sound)) }, curves::processors, shown?.losesHdr == true, sources::length, sources::aspect,
            sources::audio, sources::frameAt, toneMap, hardware = hardware)
    }

    /** Il suono, uguale a quello del video, arriva a [SoundTap] prima di essere compresso; l'AAC che Transformer vuole scrivere comunque finisce in [spare]. */
    private fun sound(target: File, spare: File, progress: Progress) {
        progress.step(0, 100, project.name)
        val curves = DuckCurves.compute(context, project, progress)
        val kbps = if (format == SaveFormat.M4A) 160 else if (format == SaveFormat.OPUS) 128 else 192
        SoundTap(project.length) { rate, channels -> SoundSink.open(target, format.sound, rate, channels, kbps) }.use { tap ->
            try {
                transform(montage(curves, 0, 0).sound(tap), spare, progress)
            } catch (e: FileProblem) {
                throw tap.problem ?: e
            }
            tap.finish()
        }
    }

    private fun encode(target: File, progress: Progress) {
        progress.step(0, 100, project.name)
        val curves = DuckCurves.compute(context, project, progress)
        val ways = ways(project, plan.losesHdr)
        for ((i, way) in ways.withIndex()) {
            failure = null
            try {
                transform(montage(curves, way.first, way.second).build(), target, progress)
                return
            } catch (e: FileProblem) {
                if (i == ways.lastIndex || failure !is ExportException || (failure as ExportException).errorCode == ExportException.ERROR_CODE_MUXING_FAILED) throw e
                AppLog.info(TAG, LogEvent.TRIM, failure)
            }
        }
    }

    private val webm get() = format == SaveFormat.WEBM

    /** L'ultimo errore dell'esportazione, per decidere se riprovare in un altro modo. */
    private var failure: Exception? = null

    private fun transform(composition: Composition, target: File, progress: Progress): ExportResult {
        val thread = HandlerThread("montage").apply { start() }
        val handler = Handler(thread.looper)
        val done = CountDownLatch(1)
        var result: ExportResult? = null
        var error: Exception? = null
        var transformer: Transformer? = null
        val percent = AtomicInteger()
        try {
            handler.post {
                try {
                    val encoders = DefaultEncoderFactory.Builder(context).setEnableFallback(true)
                        .apply { shown?.let { setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(it.bitrate.toInt()).build()) } }.build()
                    transformer = Transformer.Builder(context)
                        .setLooper(thread.looper)
                        .setAssetLoaderFactory(ExactSound.loaders(context))
                        .setVideoMimeType(codec.mime)
                        .setAudioMimeType(if (webm) MimeTypes.AUDIO_OPUS else MimeTypes.AUDIO_AAC)
                        // un MP4 dice da sé che il video va girato; negli altri non tutti lo leggono
                        .setPortraitEncodingEnabled(webm || format == SaveFormat.MKV)
                        .setEncoderFactory(encoders)
                        .setAudioMixerFactory(SoftMixer.Factory())
                        .setMuxerFactory(ChosenMuxers(codec, webm))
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
                        }).build().also { it.start(composition, target.path) }
                } catch (e: Exception) {
                    error = e
                    done.countDown()
                }
            }
            val holder = ProgressHolder()
            while (!done.await(250, TimeUnit.MILLISECONDS)) {
                handler.post { transformer?.let { if (it.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) percent.set(maxOf(percent.get(), holder.progress)) } }
                progress.step(10 + percent.get() * 90L / 100, 100, project.name)
            }
        } finally {
            val stopped = CountDownLatch(1)
            handler.post {
                runCatching { if (result == null) transformer?.cancel() }
                stopped.countDown()
            }
            stopped.await(10, TimeUnit.SECONDS)
            thread.quitSafely()
        }
        error?.let {
            failure = it
            AppLog.error(TAG, LogEvent.TRIM, it)
            if ((it as? ExportException)?.errorCode == ExportException.ERROR_CODE_MUXING_FAILED && target.parentFile!!.usableSpace < (64L shl 20)) throw FileProblem(net.maxeo.casadoc.files.FileOperations.NO_SPACE)
            throw FileProblem(UiText(R.string.studio_export_failed))
        }
        return result!!
    }

    /** Rilegge il file fatto: se non dura quanto deve, o il video non è compresso come si è scelto, non lo si tiene. */
    private fun check(target: File) {
        val made = runCatching { sources.length(target) }.getOrDefault(0)
        val video = if (shown == null) null else runCatching { VideoSource.read(context, target) { x -> (0 until x.trackCount).mapNotNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME) } } }.getOrDefault(emptyList())
        if (abs(made - project.length) > 1_500_000 || video != null && codec.mime !in video) {
            AppLog.error(TAG, LogEvent.TRIM_CHECK, IllegalStateException("$made ${project.length} $video"))
            throw FileProblem(UiText(R.string.studio_export_failed))
        }
    }

    companion object {
        private const val TAG = "CasadocStudio"

        /** I modi di comporre [project], dal migliore: come si passa da HDR a SDR, se [losesHdr], e quanti decodificatori del telefono per quello che sta sopra. */
        internal fun ways(project: VideoProject, losesHdr: Boolean): List<Pair<Int, Int>> {
            // la conversione da HDR a SDR con OpenGL non c'è su tutti i telefoni: allora la fa il decodificatore; se non c'è nemmeno quella,
            // i colori si prendono come SDR (un po' spenti) piuttosto che non esportare
            val modes = if (losesHdr) listOf(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL, Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_MEDIACODEC,
                Composition.HDR_MODE_EXPERIMENTAL_FORCE_INTERPRET_HDR_AS_SDR)
            else listOf(Composition.HDR_MODE_KEEP_HDR)
            // con tante tracce i decodificatori del telefono possono non bastare: quelli dei pezzi sopra passano al software, più lento ma senza limiti
            val hardware = if (project.overlays.isEmpty() && project.clips.none { it.second != null }) listOf(Int.MAX_VALUE) else listOf(Int.MAX_VALUE, 1, 0)
            return hardware.flatMap { h -> modes.map { it to h } }
        }

        /** Un'immagine piccola e trasparente, al posto dei file che mancano nell'anteprima. */
        fun writeBlank(file: File) {
            if (file.isFile && file.length() > 0) return
            val b = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            file.parentFile!!.mkdirs()
            val aside = File(file.parentFile, file.name + ".tmp")
            aside.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            aside.renameTo(file)
        }
    }
}
