@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.ui.studio

import android.content.Context
import android.graphics.Bitmap
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.effect.MultipleInputVideoGraph
import androidx.media3.transformer.Composition
import androidx.media3.transformer.CompositionPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.studio.ClipSoundProcessor
import net.maxeo.casadoc.studio.DuckCurves
import net.maxeo.casadoc.studio.Montage
import net.maxeo.casadoc.studio.MontageExport
import net.maxeo.casadoc.studio.MusicProcessor
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.video.ExportPlan
import net.maxeo.casadoc.video.VideoProject
import java.io.File

/**
 * L'anteprima del montaggio: lo stesso [Montage] dell'esportazione, suonato da [CompositionPlayer]. Ogni modifica ricostruisce la composizione e
 * riparte dallo stesso punto.
 */
class MontagePreview(private val context: Context, private val sources: Sources, private val scope: CoroutineScope, private val paired: Boolean) {
    private var player = create()

    /** Il lettore ha già avuto una composizione. */
    private var used = false

    /** Dopo un errore il lettore non è più affidabile. */
    private var spent = false
    private var built: VideoProject? = null
    private var without = emptySet<File>()
    private var building: Job? = null
    private var ready: Composition? = null
    private var pendingSeek: Job? = null
    /** Dove si vuole andare, finché la composizione che si prepara non è installata. */
    private var requestedMs: Long? = null
    private var pairedScrubbing = false
    private var surface: SurfaceView? = null
    private val stills = HashMap<Triple<File, Long, Int>, Bitmap?>()
    private val blank = File(context.cacheDir, "studio-blank.png")

    var playing by mutableStateOf(false)
        private set

    /** Larghezza e altezza del montaggio. */
    var size by mutableStateOf(16 to 9)
        private set

    /** Qualcosa non si riesce a mostrare. */
    var broken by mutableStateOf(false)
        private set

    private var frameDue = false
    private var frameAt = 0L

    /** Le curve della musica che si abbassa, quando sono pronte. */
    var curves: DuckCurves = DuckCurves.NONE

    private fun create(): CompositionPlayer = CompositionPlayer.Builder(context).apply {
        if (paired) setVideoGraphFactory(MultipleInputVideoGraph.Factory())
    }.build().also(::listen)

    private fun listen(player: CompositionPlayer) {
        player.addListener(object : Player.Listener {
            // conta anche mentre carica: se no toccando Play in quel momento non ci si potrebbe fermare
            override fun onEvents(from: Player, events: Player.Events) {
                if (from !== this@MontagePreview.player) return
                playing = from.playWhenReady && from.playbackState != Player.STATE_ENDED && from.playerError == null
            }

            override fun onPlaybackStateChanged(state: Int) {
                // da fermo la composizione nuova non disegna niente finché non si salta, e il punto di partenza dato a setComposition
                // non sempre viene tenuto (visto su Media3 1.9.5 dopo un cambio di configurazione): si salta al punto giusto
                if (state == Player.STATE_READY && frameDue) {
                    frameDue = false
                    if (!player.playWhenReady || kotlin.math.abs(player.currentPosition - frameAt) > 300) player.seekTo(frameAt)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (player !== this@MontagePreview.player) return
                AppLog.error("CasadocStudio", LogEvent.TRIM, error)
                spent = true
                // cambiando composizione il lettore può metterci troppo a chiudere quella di prima, e resta spento: si riparte con uno nuovo
                if (error.errorCode == PlaybackException.ERROR_CODE_TIMEOUT) {
                    val play = player.playWhenReady
                    scope.launch {
                        if (spent && building?.isActive != true) {
                            requestedMs = requestedMs ?: frameAt
                            restart(play)
                        }
                    }
                } else broken = true
            }
        })
    }

    private var redraw: Job? = null

    /** Da fermo, cambiando grandezza la superficie tiene il fotogramma disegnato per quella di prima: si ridisegna. */
    private val resized = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) = Unit

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            redraw?.cancel()
            redraw = scope.launch {
                delay(150)
                if (!paired && !player.playWhenReady && player.playbackState != Player.STATE_IDLE) seek(position)
            }
        }

        override fun surfaceDestroyed(holder: SurfaceHolder) = Unit
    }

    fun attach(view: SurfaceView) {
        surface?.let(::detach)
        surface = view
        player.setVideoSurfaceView(view)
        view.holder.addCallback(resized)
    }

    fun detach(view: SurfaceView) {
        if (surface != view) return
        surface = null
        redraw?.cancel()
        view.holder.removeCallback(resized)
        player.clearVideoSurfaceView(view)
    }

    /** Mostra [project] all'istante [at]; se è uguale a quello già pronto non fa niente. */
    fun show(project: VideoProject, at: Long, missing: Set<File>) {
        val key = project.copy(changed = 0, name = "")
        if (key == built && missing == without) return
        built = key
        without = missing
        building?.cancel()
        pendingSeek?.cancel()
        building = scope.launch {
            // le modifiche che arrivano a raffica si mettono insieme
            delay(120)
            val composition = withContext(Dispatchers.IO) {
                MontageExport.writeBlank(blank)
                // un pezzo che manca è nero, una seconda ripresa o una musica che manca non c'è
                val shown = project.copy(clips = project.clips.map { c ->
                    if (c.file in missing) c.copy(file = blank, still = true, second = null, framing = null, start = 0, end = c.length)
                    else if (c.second?.file in missing) c.copy(second = null) else c
                }, sounds = project.sounds.filter { it.file !in missing })
                // la misura la danno i file che ci sono, non l'immagine vuota
                val plan = ExportPlan.of(shown.copy(clips = shown.clips.filter { it.file != blank }.ifEmpty { shown.clips }), sources::info, light = true) ?: return@withContext null
                // l'anteprima non serve grande: basta il lato corto di 720
                val short = minOf(plan.width, plan.height)
                val scale = if (short > 720) 720f / short else 1f
                val w = (plan.width * scale / 2).toInt() * 2
                val h = (plan.height * scale / 2).toInt() * 2
                size = plan.width to plan.height
                Montage(shown, w, h, { f, t -> stills.getOrPut(Triple(f, t, w)) { Sources.frame(f, t, w, h) } }, { listOf(ClipSoundProcessor(it.sound)) },
                    { s -> listOf(MusicProcessor(s.gain, curves.of(s))) }, blank, true, sources::length, sources::aspect).build()
            } ?: return@launch
            ready = composition
            install(composition, requestedMs ?: shownAt(at, project.length), player.playWhenReady)
        }
    }

    private fun install(composition: Composition, at: Long, play: Boolean) {
        requestedMs = null
        // Il grafo a più ingressi di Media3 1.9.5 non arriva mai pronto alla seconda composizione: si ricomincia con un lettore nuovo.
        if (used && paired || spent) renew()
        spent = false
        used = true
        broken = false
        frameDue = !paired
        frameAt = at
        player.setComposition(composition, at)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.playWhenReady = play
    }

    private fun renew() {
        surface?.let(player::clearVideoSurfaceView)
        player.release()
        player = create()
        surface?.let(player::setVideoSurfaceView)
    }

    /** Rifà la composizione anche se il progetto è uguale: per esempio quando sono pronte le curve della musica. */
    fun rebuild(project: VideoProject, at: Long, missing: Set<File>) {
        built = null
        show(project, at, missing)
    }

    val position get() = player.currentPosition * 1000

    fun seek(at: Long) {
        val ms = shownAt(at, built?.length ?: Long.MAX_VALUE)
        if (!used) {
            // appena aperto non c'è ancora niente da spostare: si partirà da qui
            requestedMs = ms
            return
        }
        if (!paired && !spent) {
            // una composizione in preparazione, o appena messa, deve partire da qui e non da dove si era
            if (building?.isActive == true) requestedMs = ms
            frameAt = ms
            player.seekTo(ms)
            return
        }
        // Il grafo a più ingressi di Media3 1.9.5 può tenere il vecchio fotogramma dopo seekTo.
        // Gli passiamo una composizione con il nuovo punto di partenza quando la striscia si ferma.
        requestedMs = ms
        pendingSeek?.cancel()
        pendingSeek = scope.launch {
            delay(if (pairedScrubbing) 250 else 80)
            if (building?.isActive != true) restart(player.playWhenReady)
        }
    }

    private fun restart(play: Boolean): Boolean {
        val composition = ready ?: return false
        val ms = requestedMs ?: return false
        pendingSeek?.cancel()
        install(composition, ms, play)
        return true
    }

    /**
     * I millisecondi a cui saltare per vedere l'istante [at]: su un taglio si arrotonda in su, se no si vede ancora la clip di prima, e in fondo ci
     * si ferma appena prima, dove c'è ancora un fotogramma da mostrare.
     */
    private fun shownAt(at: Long, length: Long) = ((at + 999) / 1000).coerceAtMost(length / 1000 - 40).coerceAtLeast(0)

    fun scrubbing(on: Boolean) {
        if (paired) pairedScrubbing = on
        else if (player.isScrubbingModeEnabled != on) player.setScrubbingModeEnabled(on)
    }

    fun play() {
        if (player.playbackState == Player.STATE_ENDED) seek(0)
        if (spent && requestedMs == null) requestedMs = frameAt
        if (!paired && !spent || building?.isActive == true || !restart(true)) player.play()
    }

    fun pause() = player.pause()

    fun release() {
        building?.cancel()
        pendingSeek?.cancel()
        surface?.let(::detach)
        player.release()
    }
}
