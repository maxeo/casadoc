@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.studio

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.InAppMp4Muxer
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import net.maxeo.casadoc.R
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.retouch.TrimRange
import net.maxeo.casadoc.retouch.VideoCut
import net.maxeo.casadoc.retouch.VideoSource
import net.maxeo.casadoc.video.ExportPlan
import net.maxeo.casadoc.video.VideoProject
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/** Il montaggio diventa un MP4 nuovo, in Film/CasaDoc. Bloccante; a metà lancia [java.util.concurrent.CancellationException] se si annulla. */
class MontageExport(
    private val context: Context, private val sources: Sources, private val project: VideoProject, private val light: Boolean,
    /** Dove va il video: Film/CasaDoc nella memoria del telefono. */
    private val folder: File = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "CasaDoc"),
) {
    val plan = ExportPlan.of(project, sources::info, light) ?: throw FileProblem(UiText(R.string.studio_export_failed))

    fun run(progress: Progress): File {
        if (project.clips.any { !it.file.isFile } || project.clips.any { it.second?.file?.isFile == false } || project.overlays.any { !it.file.isFile } || project.sounds.any { !it.file.isFile }) throw FileProblem(UiText(R.string.studio_missing_export))
        val name = Library.fileName(project.name.ifBlank { "Video" }, ".mp4")
        val volume = if (folder.path.startsWith(context.filesDir.path)) context.filesDir else Environment.getExternalStorageDirectory()
        val made = NewPlace.Phone(folder, volume).create(name, plan.bytes * 13 / 10 + (8L shl 20)) { target ->
            write(target, progress)
        }
        MediaScannerConnection.scanFile(context, arrayOf(made.path), arrayOf("video/mp4"), null)
        return made
    }

    /** Scrive il risultato per chi ha chiesto la ripresa, fuori dalla galleria. */
    internal fun writeTo(file: File, progress: Progress) {
        write(file, progress)
    }

    private fun write(target: File, progress: Progress) {
        val copied = plan.plainCut && try {
            cut(target, progress)
            true
        } catch (e: FileProblem) {
            // un formato che non si può copiare (WebM, per esempio) si ricomprime; gli altri problemi si dicono
            if (!e.text.isAbout(R.string.retouch_video_codec) && !e.text.isAbout(R.string.retouch_video_container)) throw e
            AppLog.info(TAG, LogEvent.TRIM, e)
            false
        }
        if (!copied) encode(target, progress)
        check(target)
    }

    /** Un tratto solo di un file: lo copia senza ricomprimerlo, se si può. */
    private fun cut(target: File, progress: Progress) {
        val c = project.clips.single()
        val source = VideoSource.open(context, c.file)
        VideoCut(context, source, TrimRange(c.start, c.end, source.length), false).run(target, progress)
    }

    private fun encode(target: File, progress: Progress) {
        progress.step(0, 100, project.name)
        val curves = DuckCurves.compute(context, project, progress)
        fun composition(toneMap: Int, hardware: Int) = Montage(project, plan.width, plan.height, { f, t -> Sources.frame(f, t, plan.width, plan.height) },
            { listOf(ClipSoundProcessor(it.sound)) }, { s -> listOf(MusicProcessor(s.gain, curves.of(s))) }, plan.losesHdr, sources::length, sources::aspect, sources::audio, toneMap, hardware = hardware).build()
        // la conversione da HDR a SDR con OpenGL non c'è su tutti i telefoni: allora la fa il decodificatore; se non c'è nemmeno quella,
        // i colori si prendono come SDR (un po' spenti) piuttosto che non esportare
        val modes = if (plan.losesHdr) listOf(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL, Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_MEDIACODEC,
            Composition.HDR_MODE_EXPERIMENTAL_FORCE_INTERPRET_HDR_AS_SDR)
        else listOf(Composition.HDR_MODE_KEEP_HDR)
        // con tante tracce i decodificatori del telefono possono non bastare: quelli dei pezzi sopra passano al software, più lento ma senza limiti
        val hardware = if (project.overlays.isEmpty() && project.clips.none { it.second != null }) listOf(Int.MAX_VALUE) else listOf(Int.MAX_VALUE, 1, 0)
        val ways = hardware.flatMap { h -> modes.map { it to h } }
        for ((i, way) in ways.withIndex()) {
            failure = null
            try {
                transform(composition(way.first, way.second), target, progress)
                return
            } catch (e: FileProblem) {
                if (i == ways.lastIndex || failure !is ExportException || (failure as ExportException).errorCode == ExportException.ERROR_CODE_MUXING_FAILED) throw e
                AppLog.info(TAG, LogEvent.TRIM, failure)
            }
        }
    }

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
                        .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(plan.bitrate.toInt()).build()).build()
                    transformer = Transformer.Builder(context)
                        .setLooper(thread.looper)
                        .setVideoMimeType(MimeTypes.VIDEO_H264)
                        .setAudioMimeType(MimeTypes.AUDIO_AAC)
                        .setEncoderFactory(encoders)
                        .setAudioMixerFactory(SoftMixer.Factory())
                        .setMuxerFactory(InAppMp4Muxer.Factory())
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

    /** Rilegge il video fatto: se non dura quanto deve non lo si tiene. */
    private fun check(target: File) {
        val made = runCatching { sources.length(target) }.getOrDefault(0)
        if (abs(made - project.length) > 1_500_000) {
            AppLog.error(TAG, LogEvent.TRIM_CHECK, IllegalStateException("$made ${project.length}"))
            throw FileProblem(UiText(R.string.studio_export_failed))
        }
    }

    companion object {
        private const val TAG = "CasadocStudio"

        /** Un'immagine piccola e trasparente, al posto dei file che mancano nell'anteprima. */
        fun writeBlank(file: File) {
            if (file.isFile && file.length() > 0) return
            val b = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            val aside = File(file.parentFile, file.name + ".tmp")
            aside.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            aside.renameTo(file)
        }
    }
}
