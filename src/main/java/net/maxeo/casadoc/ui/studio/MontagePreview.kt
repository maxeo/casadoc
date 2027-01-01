@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.ui.studio

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.transformer.Composition
import androidx.media3.transformer.CompositionPlayer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.studio.ClipSoundProcessor
import net.maxeo.casadoc.studio.DuckCurves
import net.maxeo.casadoc.studio.LayersEffect
import net.maxeo.casadoc.studio.Montage
import net.maxeo.casadoc.studio.MontageExport
import net.maxeo.casadoc.studio.Pace
import net.maxeo.casadoc.studio.SoftMixer
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.studio.without
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.HiddenZone
import net.maxeo.casadoc.video.Keep
import net.maxeo.casadoc.video.ZoneEdits
import net.maxeo.casadoc.video.ZoneKind
import net.maxeo.casadoc.video.ZoneShape
import net.maxeo.casadoc.video.ExportPlan
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.Pose
import net.maxeo.casadoc.video.VideoProject
import java.io.File
import java.util.concurrent.TimeoutException

/** Di quale fermo si tratta. */
private data class StillKey(val file: File, val at: Long, val width: Int, val height: Int, val pose: Pose)

/**
 * L'anteprima del montaggio: lo stesso [Montage] dell'esportazione, suonato da [CompositionPlayer]. Ogni modifica ricostruisce la composizione e
 * riparte dallo stesso punto; se cambiano solo gli effetti o le disposizioni di due riprese basta ridisegnare il fotogramma.
 * [mayPlay] dice se si può suonare.
 */
class MontagePreview(private val context: Context, private val sources: Sources, private val scope: CoroutineScope, private val mayPlay: () -> Boolean = { true }) {
    /** Da 0 a 1: si azzera registrando la voce, se no dall'altoparlante rientrerebbe nel microfono. */
    var volume = 1f
        set(value) {
            field = value
            player.volume = value
        }
    private var player = create()

    /** Il lettore ha già avuto una composizione. */
    private var used = false

    /** Dopo un errore il lettore non è più affidabile. */
    private var spent = false

    /** Quante volte di fila si è ripartiti senza che il lettore fosse pronto. */
    private var retries = 0
    private var built: VideoProject? = null
    private var without = emptySet<File>()
    private var building: Job? = null
    private var ready: Composition? = null
    private var montage: Montage? = null

    /** Quelli di prima, che si possono ancora vedere finché il nuovo non è pronto. */
    private val replaced = ArrayList<Montage>()

    /** La disposizione che si sta provando, con l'id del suo pezzo: la leggono gli effetti, sul thread di OpenGL. */
    @Volatile private var trial: Pair<String, PairLook>? = null

    /** Lo stesso per gli effetti che si stanno provando, per id del pezzo. */
    @Volatile private var effectsTrial: Map<String, List<Effect>>? = null

    /** Lo stesso per le zone nascoste: quelle di un pezzo, col nome di [ZoneEdits.key]. */
    @Volatile private var zonesTrial: Pair<String, List<HiddenZone>>? = null

    /** Il pezzo di cui si stanno disegnando le zone: il disegno le aspetta anche se non ce ne sono ancora. */
    var zoning: String? = null
        set(value) {
            field = value
            zonesTrial = null
        }
    private var builtZoning: String? = null

    /** Lo stesso di [zonesTrial] per la parte da tenere; con [keeping] è lei che si sta scegliendo nel pezzo [zoning]. */
    @Volatile private var keepTrial: Pair<String, Keep>? = null
    var keeping = false
        set(value) {
            field = value
            keepTrial = null
        }
    private var builtKeeping = false
    /** Dove si vuole andare, finché la composizione che si prepara non è installata. */
    private var requestedMs: Long? = null
    private var surface: SurfaceView? = null
    /** Gli ultimi fermi letti: rifacendo la composizione servono quasi sempre gli stessi. */
    private val stills = LruCache<StillKey, Bitmap>(4 * Montage.NEAR)
    private val blank = File(WorkFiles.folder("studio"), "blank.png")

    var playing by mutableStateOf(false)
        private set

    /** Larghezza e altezza del montaggio. */
    var size by mutableStateOf(16 to 9)
        private set

    /** Qualcosa non si riesce a mostrare. */
    var broken by mutableStateOf(false)
        private set

    /** Guardando, qualche pezzo sopra resta fermo: insieme il telefono non li regge. Nel video esportato si muovono tutti. */
    var slowed by mutableStateOf(false)
        private set

    /** Lo stesso di [playing], per gli effetti: lo leggono dal thread di OpenGL. */
    @Volatile private var going = false

    /** Quanti pezzi si muovono insieme vale per tutto il progetto: rifacendo la composizione non si ricomincia da capo. */
    private var pace = Pace()
    private var paced: String? = null

    /** Quanti decodificatori del telefono per i pezzi sopra: di meno, se a Media3 non ne è rimasto uno. */
    private var hardware = Int.MAX_VALUE

    private var frameDue = false
    private var frameAt = 0L

    /** Le curve della musica che si abbassa, quando sono pronte. */
    var curves: DuckCurves = DuckCurves.NONE

    private fun create(): CompositionPlayer = CompositionPlayer.Builder(context)
        // la musica di un'altra app si ferma, come col lettore
        .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
        // tiene il fotogramma che si vede, per ridisegnarlo mentre si prova una disposizione
        .experimentalSetEnableReplayableCache(true)
        .setAudioMixerFactory(SoftMixer.Factory())
        .build().also(::listen).also(net.maxeo.casadoc.developer.PreviewData::follow).also { it.volume = volume }

    private fun listen(player: CompositionPlayer) {
        player.addListener(object : Player.Listener {
            // conta anche mentre carica: se no toccando Play in quel momento non ci si potrebbe fermare
            override fun onEvents(from: Player, events: Player.Events) {
                if (from !== this@MontagePreview.player) return
                playing = from.playWhenReady && from.playbackState != Player.STATE_ENDED && from.playerError == null
                if (playing != going) pace.rest()
                val started = playing && !going
                going = playing
                if (started) tend()
                // da fermo si vedono tutti al loro posto
                if (!playing && slowed) {
                    slowed = false
                    repaint()
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY && player === this@MontagePreview.player) retries = 0
                // mentre si caricava, il video stava fermo
                pace.rest()
                // da fermo la composizione nuova non disegna niente finché non si salta, e il punto di partenza dato a setComposition
                // non sempre viene tenuto (visto su Media3 1.9.5 dopo un cambio di configurazione): si salta al punto giusto
                if (state == Player.STATE_READY && frameDue) {
                    frameDue = false
                    followSoon()
                    replaced.forEach(Montage::leave)
                    replaced.clear()
                    if (!player.playWhenReady || kotlin.math.abs(player.currentPosition - frameAt) > 300) player.seekTo(frameAt)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (player !== this@MontagePreview.player) return
                AppLog.error("CasadocStudio", LogEvent.TRIM, error)
                spent = true
                // cambiando composizione il lettore può metterci troppo a chiudere quella di prima, e resta spento: si riparte con uno nuovo
                val late = error.errorCode == PlaybackException.ERROR_CODE_TIMEOUT || generateSequence<Throwable>(error) { it.cause }.take(8).any { it is TimeoutException }
                if (late && retries < RETRIES) {
                    retries++
                    val play = player.playWhenReady
                    scope.launch {
                        if (spent && building?.isActive != true) {
                            requestedMs = requestedMs ?: frameAt
                            restart(play)
                        }
                    }
                } else if (error.errorCode in DECODING && hardware > 0 && built?.overlays?.isNotEmpty() == true) {
                    hardware = if (hardware > 1) 1 else 0
                    val again = built ?: return
                    val play = player.playWhenReady
                    val at = (requestedMs ?: frameAt) * 1000
                    scope.launch {
                        built = null
                        show(again, at, without)
                        building?.join()
                        if (play) play()
                    }
                } else {
                    broken = true
                    before = null
                }
            }
        })
    }

    private var drawing: Job? = null
    @Volatile private var drawn: CompletableDeferred<Unit>? = null
    private var stale = false
    private var lost = 0

    /** Dopo un salto, l'istante dell'immagine che si vede ancora; null quando è arrivata quella nuova. */
    var behind by mutableStateOf<Long?>(null)
        private set
    private var arriving: Job? = null

    private fun leaveBehind() {
        if (behind == null) behind = player.currentPosition * 1000
        arriving?.cancel()
        arriving = scope.launch {
            // se il punto nuovo è nello stesso fotogramma non si ridisegna niente
            delay(REPAINT * 2)
            behind = null
        }
    }

    /** Dopo una modifica, il montaggio com'è nell'immagine che si vede ancora; null quando è arrivata quella nuova. */
    private var before by mutableStateOf<VideoProject?>(null)
    private var following: Job? = null

    /** La composizione che si aspetta di vedere. */
    @Volatile private var turn = 0

    /** Il montaggio com'è nell'immagine che si vede, se non è ancora [project]: anche appena cambiato, prima che qui lo si sappia. */
    fun pictured(project: VideoProject) = before ?: built?.takeIf { trial == null && !playing && it != project.copy(changed = 0, name = "") }

    private fun leaveBefore(shown: VideoProject?) {
        // quello che si stava provando è già sull'immagine
        if (trial != null) before = null else if (before == null) before = shown
        following?.cancel()
    }

    /** Se sopra non c'è niente da disegnare nessuno avvisa: dopo un po' si va avanti lo stesso. */
    private fun followSoon() {
        if (before == null) return
        following?.cancel()
        following = scope.launch {
            delay(REPAINT * 2)
            before = null
        }
    }

    /** Il fotogramma della composizione [of] è disegnato; da un altro thread. */
    private fun finished(of: Int) {
        if (before != null && of == turn) scope.launch {
            // una composizione nuova disegna già mentre si prepara, ma sullo schermo arriva solo quello che disegna dopo il salto
            if (frameDue) return@launch
            following?.cancel()
            // da disegnato a visibile passa ancora un fotogramma
            delay(BETWEEN)
            if (of == turn) before = null
        }
    }

    /** Un fotogramma si sta disegnando; da un altro thread. */
    private fun drew() {
        drawn?.complete(Unit)
        if (behind != null) scope.launch {
            arriving?.cancel()
            behind = null
        }
    }

    /** Fa vedere [look] nel pezzo [clip] finché il progetto non cambia o si lascia perdere: il fotogramma è lo stesso, disegnato di nuovo. */
    fun attempt(clip: String, look: PairLook) {
        trial = clip to look
        repaint()
    }

    fun attempt(effects: Map<String, List<Effect>>) {
        effectsTrial = effects
        repaint()
    }

    fun attempt(key: String, zones: List<HiddenZone>) {
        zonesTrial = key to zones
        repaint()
    }

    fun attempt(key: String, keep: Keep) {
        keepTrial = key to keep
        repaint()
    }

    fun dropAttempt() {
        if (trial == null && effectsTrial == null && zonesTrial == null && keepTrial == null) return
        keepTrial = null
        zonesTrial = null
        trial = null
        effectsTrial = null
        repaint()
    }

    /** Ridisegna il fotogramma fermo. Uno alla volta: le richieste che arrivano intanto diventano una sola, con l'ultima disposizione. */
    private fun repaint() {
        if (!used || spent || player.playWhenReady) return
        stale = true
        // chi chiede adesso ha tutti i suoi tentativi, anche se altri si sono già persi
        lost = 0
        if (drawing?.isActive == true) return
        drawing = scope.launch {
            // se le richieste si accavallano Media3 resta indietro di un disegno: finita la raffica se ne fa un altro uguale
            var last = false
            while ((stale || !last) && !player.playWhenReady) {
                last = !stale
                stale = false
                val done = CompletableDeferred<Unit>().also { drawn = it }
                // una ricerca sul punto in cui si è già non ridisegna niente: il fotogramma, già decodificato, si ripassa agli effetti
                player.experimentalRedrawLastFrame()
                delay(BETWEEN)
                // chiesto mentre il fotogramma di prima sta ancora uscendo, o mentre il lettore carica, il disegno si perde: si richiede. Dopo un
                // po' si va avanti lo stesso, perché un montaggio senza niente da disegnare sopra non risponde mai
                if (withTimeoutOrNull(REPAINT) { done.await() } != null) lost = 0 else if (++lost < LOST) stale = true
            }
        }
    }

    private var redraw: Job? = null

    /** Da fermo, cambiando grandezza la superficie tiene il fotogramma disegnato per quella di prima: si ridisegna. */
    private val resized = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) = Unit

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            redraw?.cancel()
            redraw = scope.launch {
                delay(150)
                // una composizione in arrivo va da sé al suo punto, e quello di adesso è ancora quello di prima: la si aspetta
                val coming = building?.isActive == true || frameDue
                if (coming) withTimeoutOrNull(SETTLING) { while (building?.isActive == true || frameDue) delay(50) }
                if (player.playWhenReady || player.playbackState == Player.STATE_IDLE) return@launch
                // la superficie nuova fa avanzare di un fotogramma, e sullo stesso millisecondo non si cerca: da quello prima si ritrova il fotogramma giusto
                val ms = player.currentPosition
                if (ms > 0 && !coming) player.seekTo(ms - 1) else repaint()
                // il primo fotogramma può finire in un'immagine ancora della misura vecchia, e su un telefono lento arriva tardi: le zone nascoste
                // si vedrebbero fuori posto. A cose ferme si ridisegna, sempre più di rado
                for (wait in LATER) {
                    delay(wait)
                    repaint()
                }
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
        if (key == built && missing == without && zoning == builtZoning && keeping == builtKeeping) return
        val now = montage
        if (now != null && !spent && building?.isActive != true && missing == without && zoning == builtZoning && keeping == builtKeeping && key.unlooked() == built?.unlooked()) {
            leaveBefore(built)
            built = key
            now.relook(key)
            trial = null
            effectsTrial = null
            zonesTrial = null
            keepTrial = null
            repaint()
            followSoon()
            edges?.cancel()
            // il fermo di dissolvenze e tendine si legge dai file: arriva subito dopo
            edges = scope.launch { if (withContext(reader) { now.renewEdges() }) repaint() }
            return
        }
        if (paced != project.id) {
            paced = project.id
            pace = Pace()
            hardware = Int.MAX_VALUE
        }
        val pace = pace
        val tried = trial
        val triedEffects = effectsTrial
        val triedZones = zonesTrial
        val zoning = zoning
        builtZoning = zoning
        val triedKeep = keepTrial
        val keeping = keeping
        builtKeeping = keeping
        leaveBefore(built)
        val mine = ++turn
        built = key
        without = missing
        building?.cancel()
        building = scope.launch {
            // le modifiche che arrivano a raffica si mettono insieme
            delay(120)
            val begin = requestedMs ?: shownAt(at, project.length, zoning != null)
            val (made, composition) = withContext(Dispatchers.IO) {
                MontageExport.writeBlank(blank)
                val shown = project.without(missing, blank)
                sources.prepare(shown.media)
                // la misura la danno i file che ci sono, non l'immagine vuota
                val plan = ExportPlan.of(shown.copy(clips = shown.clips.filter { it.file != blank }.ifEmpty { shown.clips }), sources::info, light = true) ?: return@withContext null
                // l'anteprima non serve grande: basta il lato corto di 720
                val short = minOf(plan.width, plan.height)
                val scale = if (short > 720) 720f / short else 1f
                val w = (plan.width * scale / 2).toInt() * 2
                val h = (plan.height * scale / 2).toInt() * 2
                size = plan.width to plan.height
                val clips = shown.clips.mapTo(HashSet()) { it.id }
                Montage(shown, w, h, { f, t, pose -> StillKey(f, t, w, h, pose).let { k -> stills.get(k) ?: Sources.frame(f, t, w, h, pose)?.also { stills.put(k, it) } } }, { listOf(ClipSoundProcessor(it.sound)) },
                    curves::processors, true, sources::length, sources::aspect, sources::audio, sources::frameAt, live = true, edgesLater = true,
                    trial = { id ->
                        drew()
                        // una ripresa a due camere non passa dai pezzi sopra, che avvisano da sé
                        if (clips.contains(id)) finished(mine)
                        trial?.takeIf { it.first == id }?.second
                    }, effectsTrial = { id ->
                        drew()
                        effectsTrial?.get(id)
                    }, zonesTrial = { key ->
                        drew()
                        zonesTrial?.takeIf { it.first == key }?.second
                    }, zoning = zoning, keepTrial = { key ->
                        drew()
                        keepTrial?.takeIf { it.first == key }?.second
                    }, keeping = keeping, watching = LayersEffect.Watching(pace, { going }, { on -> if (on != slowed) scope.launch { slowed = on && going } }, { scope.launch { repaint() } }, { finished(mine) }, { !going && before != null }), hardware = hardware).let { it to it.build() }.also { (made, _) ->
                    // quello che si vede subito c'è già; il resto arriva dopo il primo fotogramma
                    while (made.tend(begin * 1000, only = true) != Montage.Tended.NOTHING) ensureActive()
                }
            } ?: return@launch
            ready = composition
            montage?.let(replaced::add)
            montage = made
            // la prova conclusa con questa modifica adesso è nel progetto
            if (trial === tried) trial = null
            if (effectsTrial === triedEffects) effectsTrial = null
            if (zonesTrial === triedZones) zonesTrial = null
            if (keepTrial === triedKeep) keepTrial = null
            install(composition, requestedMs ?: shownAt(at, project.length, zoning != null), player.playWhenReady && player.playbackState != Player.STATE_ENDED)
            tend()
        }
    }

    private val reader = Dispatchers.IO.limitedParallelism(1)
    private var edges: Job? = null
    private var tending: Job? = null

    /** Tiene pronti i fermi delle dissolvenze e delle tendine vicine a dove si è, che si stia fermi o si riproduca. */
    private fun tend() {
        if (montage?.tended != true || tending?.isActive == true) return
        tending = scope.launch {
            while (true) {
                val now = montage ?: return@launch
                val at = here
                when (withContext(reader) { now.tend(at) }) {
                    Montage.Tended.SHOWN -> repaint()
                    Montage.Tended.READY -> {}
                    // intanto ci si può essere spostati
                    Montage.Tended.NOTHING -> if (going) delay(TENDING) else if (here != at || montage !== now) delay(BETWEEN) else return@launch
                }
            }
        }
    }

    private val here get() = if (frameDue) frameAt * 1000 else player.currentPosition * 1000

    /** Lo stesso montaggio senza gli effetti, le disposizioni, le zone nascoste e la parte da tenere: se è uguale, la composizione va ancora bene. */
    private fun VideoProject.unlooked() = copy(clips = clips.map { c -> c.copy(effects = emptyList(), second = c.second?.copy(look = PairLook(), moves = emptyList(), zones = c.second.zones.some(), keep = c.second.keep.some()), zones = c.zones.some(c.id), keep = c.keep.some(c.id)) },
        overlays = overlays.map { it.copy(look = PairLook(), moves = emptyList(), effects = emptyList(), zones = it.zones.some(), keep = it.keep.some()) })

    /** Il disegno delle zone c'è solo dove serve: conta se ce n'è almeno una, non quali; nel pezzo [key] di cui si stanno disegnando, sempre. */
    private fun List<HiddenZone>.some(key: String? = null) = if (isEmpty() && (key == null || key != zoning)) this else ZONED

    /** Lo stesso per la parte da tenere. */
    private fun Keep?.some(key: String? = null) = if (this == null && !(keeping && key != null && key == zoning)) null else KEPT

    private fun install(composition: Composition, at: Long, play: Boolean) {
        requestedMs = null
        if (spent) renew()
        spent = false
        used = true
        broken = false
        frameDue = true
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

    /** Il video sta andando davvero, non sta caricando. */
    val moving get() = player.isPlaying

    /** Fermato da un'altra app o da una chiamata, che dopo un momento lo lasciano ripartire. */
    val held get() = player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE

    /** Aspetta che l'ultima modifica sia pronta da guardare; falso se non ci riesce. */
    suspend fun settled(): Boolean {
        building?.join()
        // basta che sia stata pronta una volta: da fermo, dopo un salto, può restare in caricamento finché non si fa partire
        withTimeoutOrNull(SETTLING) { while (!used || spent || frameDue) delay(20) }
        return used && !spent
    }

    /** [exact]: [at] è di un fotogramma che c'è, e deve vedersi anche se è l'ultimo. */
    fun seek(at: Long, exact: Boolean = false) {
        val ms = shownAt(at, built?.length ?: Long.MAX_VALUE, exact)
        if (!used) {
            // appena aperto non c'è ancora niente da spostare: si partirà da qui
            requestedMs = ms
            return
        }
        if (!spent) {
            // una composizione in preparazione, o appena messa, deve partire da qui e non da dove si era
            if (building?.isActive == true) requestedMs = ms
            frameAt = ms
            if (ms != player.currentPosition) leaveBehind()
            player.seekTo(ms)
            tend()
            return
        }
        requestedMs = ms
        if (building?.isActive != true) restart(false)
    }

    private fun restart(play: Boolean): Boolean {
        val composition = ready ?: return false
        val ms = requestedMs ?: return false
        install(composition, ms, play)
        return true
    }

    /**
     * I millisecondi a cui saltare per vedere l'istante [at]: su un taglio si arrotonda in su, se no si vede ancora la clip di prima, e in fondo ci
     * si ferma appena prima, dove c'è ancora un fotogramma da mostrare.
     */
    private fun shownAt(at: Long, length: Long, exact: Boolean = false) = ((at + 999) / 1000).coerceAtMost(length / 1000 - if (exact) 1 else 40).coerceAtLeast(0)

    fun scrubbing(on: Boolean) {
        if (player.isScrubbingModeEnabled != on) player.setScrubbingModeEnabled(on)
    }

    fun play() {
        if (!mayPlay()) return pause()
        if (player.playbackState == Player.STATE_ENDED) seek(0)
        if (spent && requestedMs == null) requestedMs = frameAt
        if (!spent || building?.isActive == true || !restart(true)) player.play()
    }

    fun pause() = player.pause()

    fun release() {
        building?.cancel()
        drawing?.cancel()
        edges?.cancel()
        tending?.cancel()
        surface?.let(::detach)
        player.release()
        (replaced + listOfNotNull(montage)).forEach(Montage::leave)
        replaced.clear()
        stills.evictAll()
    }

    private companion object {
        val KEPT = Keep(ZoneShape.OVAL, emptyList(), emptyList())
        val ZONED = listOf(HiddenZone("", 0, 0, ZoneKind.COVER, ZoneShape.OVAL, emptyList(), emptyList()))

        /** Quello che dice Media3 quando non riesce ad avere un decodificatore. */
        val DECODING = PlaybackException.ERROR_CODE_DECODER_INIT_FAILED..PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED

        /** Dopo quanto si ridisegna ancora, cambiata la grandezza, in millisecondi. */
        val LATER = longArrayOf(400, 1_000, 2_500)

        /** Quanto si aspetta al massimo un fotogramma ridisegnato, in millisecondi. */
        const val REPAINT = 700L

        /** Quante volte di fila si richiede un disegno che non arriva. */
        const val LOST = 6

        /** Quanto passa almeno fra due ridisegni, in millisecondi: prima il lettore deve mostrare quello di adesso. */
        const val BETWEEN = 33L

        /** Quanto si aspetta al massimo che il montaggio sia pronto, in millisecondi: dopo si prova a farlo partire lo stesso. */
        const val SETTLING = 5_000L

        /** Ogni quanto, riproducendo, si guarda quali fermi servono, in millisecondi. */
        const val TENDING = 500L

        /** Quante volte di fila si riparte da soli dopo un lettore bloccato. */
        const val RETRIES = 3
    }
}
