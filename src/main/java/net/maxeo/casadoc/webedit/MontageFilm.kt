@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.webedit

import android.content.Context
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Metadata
import androidx.media3.common.MimeTypes
import androidx.media3.muxer.BufferInfo
import androidx.media3.muxer.FragmentedMp4Muxer
import androidx.media3.muxer.Muxer
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.google.common.collect.ImmutableList
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.retouch.VideoSource
import net.maxeo.casadoc.studio.ClipSoundProcessor
import net.maxeo.casadoc.studio.DuckCurves
import net.maxeo.casadoc.studio.Montage
import net.maxeo.casadoc.studio.MontageExport
import net.maxeo.casadoc.studio.SoftMixer
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.studio.Rest
import net.maxeo.casadoc.studio.from
import net.maxeo.casadoc.studio.without
import net.maxeo.casadoc.video.ExportPlan
import net.maxeo.casadoc.video.VideoProject
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * L'esportazione che non va in un file ma al browser: lo stesso [Montage] e lo stesso Transformer di [MontageExport], dall'istante [at], più piccola. Va più veloce
 * che può fino a [AHEAD] oltre quello che si sta guardando, e poi aspetta; se nessuno guarda più smette. [before] è quello che si guardava prima, da lasciar finire.
 */
internal class MontageFilm(
    private val context: Context, private val sources: Sources, private val whole: VideoProject, private val at: Long, private val curves: (check: () -> Unit) -> DuckCurves, private var before: MontageFilm?,
) : Film {
    private val rest: Rest = whole.from(at)
    override val from: Long get() = rest.from
    override val offset: Long get() = from - LEAD

    private val chunks = LinkedBlockingQueue<ByteArray>()
    private val lock = Object()
    private var reached = at
    private var reachedAt = System.nanoTime()
    @Volatile private var over = false
    @Volatile private var problem: Exception? = null
    @Volatile private var type: String? = null

    private val ended = CountDownLatch(1)
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var transformer: Transformer? = null
    private var place = false

    // ---------------------------------------------------------------- cominciare

    override fun start(alive: () -> Boolean): String? {
        fun check() {
            if (over || !alive()) throw CancellationException()
        }
        try {
            before?.ended?.await(WAIT, TimeUnit.SECONDS)
            before = null
            check()
            // ognuno tiene occupati un codificatore e i decodificatori dei suoi pezzi
            if (!places.tryAcquire(WAIT, TimeUnit.SECONDS)) throw FileProblem(UiText(R.string.edit_too_many))
            synchronized(lock) {
                if (over) places.release() else place = true
            }
            check()
            val missing = whole.media.filterTo(HashSet()) { !it.isFile }
            val blank = File(WorkFiles.folder("studio"), "blank.png").also(MontageExport::writeBlank)
            val shown = whole.without(missing, blank)
            sources.prepare(shown.media)
            check()
            // la misura è quella del montaggio intero, da qualunque punto si guardi
            val plan = ExportPlan.of(shown.copy(clips = shown.clips.filter { it.file != blank }.ifEmpty { shown.clips }), sources::info, light = true) ?: throw FileProblem(UiText(R.string.studio_export_failed))
            val curves = curves(::check)
            val delay = delay(shown)
            check()
            // chi ferma da qui in poi trova il thread
            synchronized(lock) {
                check()
                val t = HandlerThread("web-film").apply { start() }
                thread = t
                Handler(t.looper).also { handler = it }
            }.post { attempt(rest.project.without(missing, blank), plan, curves, delay, MontageExport.ways(shown, plan.losesHdr)) }
            while (type == null && problem == null && chunks.isEmpty()) {
                check()
                Thread.sleep(20)
            }
            problem?.let { throw FileProblem(UiText(R.string.studio_export_failed)) }
            return type
        } catch (e: CancellationException) {
            close()
            return null
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    /** Il silenzio con cui comincia il suono compresso delle riprese: Transformer non lo toglie, e tutto quello che si sente arriva dopo. Conta quello del primo pezzo che suona. */
    private fun delay(p: VideoProject): Long {
        val starts = p.starts
        val c = p.clips.withIndex().firstOrNull { (i, c) -> starts[i] + c.length > from && !c.still && !c.sound.muted && !p.mutedFirst && sources.audio(c.file) }?.value ?: return 0
        return runCatching {
            VideoSource.read(context, c.file) { x -> (0 until x.trackCount).map(x::getTrackFormat) }.first { MimeTypes.isAudio(it.getString(MediaFormat.KEY_MIME)) }.let { f ->
                if (f.containsKey(MediaFormat.KEY_ENCODER_DELAY)) (f.getInteger(MediaFormat.KEY_ENCODER_DELAY) * 1_000_000L / f.getInteger(MediaFormat.KEY_SAMPLE_RATE) / c.speed).toLong() else 0
            }
        }.getOrDefault(0).coerceIn(0, LEAD / 2)
    }

    // sul thread di Transformer
    private fun attempt(p: VideoProject, plan: ExportPlan, curves: DuckCurves, delay: Long, ways: List<Pair<Int, Int>>) {
        if (over) return end(null)
        val (toneMap, hardware) = ways.first()
        fun failed(e: Exception) {
            // finché non è partito niente si può provare in un altro modo, come esportando
            if (!over && type == null && ways.size > 1) {
                AppLog.info(TAG, LogEvent.TRIM, e)
                attempt(p, plan, curves, delay, ways.drop(1))
            } else end(e)
        }
        try {
            val scale = minOf(1f, SHORT / minOf(plan.width, plan.height))
            val (w, h) = (plan.width * scale / 2).toInt() * 2 to (plan.height * scale / 2).toInt() * 2
            // la curva è nel tempo del montaggio intero
            val montage = Montage(p, w, h, { f, t, pose -> Sources.frame(f, t, w, h, pose) }, { listOf(ClipSoundProcessor(it.sound)) }, { s -> curves.processors(s, from) }, plan.losesHdr, sources::length, sources::aspect,
                sources::audio, sources::frameAt, toneMap, hardware = hardware)
            val encoders = DefaultEncoderFactory.Builder(context).setEnableFallback(true)
                .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(BITRATE).setiFrameIntervalSeconds(PIECE / 1000f).build()).build()
            transformer = Transformer.Builder(context).setLooper(thread!!.looper).setVideoMimeType(MimeTypes.VIDEO_H264).setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setPortraitEncodingEnabled(true)
                .setEncoderFactory(encoders).setAudioMixerFactory(SoftMixer.Factory()).setMuxerFactory(Out(delay))
                // fermo ad aspettare il browser non è bloccato
                .setMaxDelayBetweenMuxerSamplesMs(C.TIME_UNSET)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) = end(null)
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) = failed(exportException)
                }).build().also { it.start(montage.build(), WorkFiles.file("web-film", "mp4").path) }
        } catch (e: Exception) {
            failed(e)
        }
    }

    // ---------------------------------------------------------------- andare avanti, e fermarsi

    private fun end(e: Exception?) {
        if (e != null && !over) {
            problem = e
            AppLog.error(TAG, LogEvent.TRIM, e)
        }
        transformer = null
        chunks += END
        done()
    }

    private fun done() {
        synchronized(lock) {
            if (ended.count == 0L) return
            ended.countDown()
            if (place) places.release()
            // Transformer avvisa su questo thread anche dopo: se non lo trova, cade l'app
            thread?.let { t -> handler?.postDelayed({ t.quitSafely() }, LATE) }
        }
    }

    override fun reached(at: Long) {
        synchronized(lock) {
            reached = at
            reachedAt = System.nanoTime()
            lock.notifyAll()
        }
    }

    override fun close() {
        synchronized(lock) {
            if (over) return
            over = true
            lock.notifyAll()
        }
        chunks += END
        val h = handler ?: return done()
        h.post {
            runCatching { transformer?.cancel() }
            transformer = null
            done()
        }
    }

    override fun write(out: OutputStream, alive: () -> Boolean) {
        while (alive()) {
            val c = chunks.poll(200, TimeUnit.MILLISECONDS) ?: continue
            if (c === END) if (over || problem != null) break else return
            out.write(c)
            if (chunks.isEmpty()) out.flush()
        }
        throw IOException("interrotto", problem)
    }

    private inner class Out(private val delay: Long) : Muxer.Factory {
        override fun create(path: String): Muxer = Pieces(delay)
        override fun getSupportedSampleMimeTypes(trackType: Int): ImmutableList<String> =
            if (trackType == C.TRACK_TYPE_VIDEO) ImmutableList.of(MimeTypes.VIDEO_H264) else if (trackType == C.TRACK_TYPE_AUDIO) ImmutableList.of(MimeTypes.AUDIO_AAC) else ImmutableList.of()
    }

    private inner class Pieces(private val delay: Long) : Muxer {
        private val fragments = Fragments { b ->
            type = type ?: kind
            chunks += b
        }
        private val real = FragmentedMp4Muxer.Builder(fragments).setFragmentDurationMs(PIECE - 60).build()
        private var picture = -1
        private var kind: String? = null

        /** Di quanto spostare il suono, perché quello che si sente a un istante stia a quell'istante più [LEAD]. */
        private var sound = LEAD

        override fun addTrack(format: Format) = real.addTrack(format).also {
            if (MimeTypes.isVideo(format.sampleMimeType)) {
                picture = it
                kind = "video/mp4; codecs=\"${avc(format.initializationData.first())}, mp4a.40.2\""
            } else sound = LEAD - delay - SILENCE * 1_000_000L / format.sampleRate + format.encoderDelay * 1_000_000L / format.sampleRate
        }

        override fun writeSampleData(trackId: Int, byteBuffer: ByteBuffer, bufferInfo: BufferInfo) {
            val time = from + bufferInfo.presentationTimeUs
            synchronized(lock) {
                while (!over && time > reached + AHEAD) {
                    lock.wait(500)
                    // in pausa da molto: si libera il telefono, e ripartendo si ricomincia da lì
                    if (System.nanoTime() - reachedAt > PATIENCE) close()
                }
            }
            // fermato: quello che arriva ancora si butta, senza un errore che si incroci con la chiusura
            if (over) return
            fragments.sample(trackId + 1, bufferInfo.presentationTimeUs + if (trackId == picture) LEAD else sound)
            real.writeSampleData(trackId, byteBuffer, bufferInfo)
        }

        // quello a pezzi li rifiuta con un errore, e al browser non servono
        override fun addMetadataEntry(metadataEntry: Metadata.Entry) {}

        override fun close() = real.close()
    }

    companion object {
        private const val TAG = "CasadocWeb"
        private val END = ByteArray(0)
        private const val BITRATE = 4_000_000
        private const val SHORT = 720f

        /** Quanti si guardano insieme, fra tutti i browser. */
        private val places = Semaphore(2)

        /** Ogni pezzo comincia da un fotogramma intero, e il browser non vede niente prima che il primo sia finito. In millesimi. */
        private const val PIECE = 500L
        private const val AHEAD = 8_000_000L
        private const val PATIENCE = 60_000_000_000L

        /** Il suono compresso comincia con un silenzio, coi tempi sotto lo zero che MSE non accetta: tutto si sposta avanti di questo, e il browser torna indietro. */
        private const val LEAD = 200_000L

        /** Quanto dura davvero quel silenzio col codificatore di Android, in campioni: ne dichiara 1600, ma misurando lampi e bip sono questi. */
        private const val SILENCE = 2048

        private const val WAIT = 8L
        private const val LATE = 10_000L

        /** Il codec come lo vuole il browser, dai primi byte di [head] (l'SPS): profilo, vincoli e livello. */
        internal fun avc(head: ByteArray): String {
            val at = (0..head.size - 7).first { head[it].toInt() == 0 && head[it + 1].toInt() == 0 && head[it + 2].toInt() == 1 && head[it + 3].toInt() and 31 == 7 } + 4
            return "avc1." + (at..at + 2).joinToString("") { "%02x".format(java.util.Locale.ROOT, head[it]) }
        }
    }
}
