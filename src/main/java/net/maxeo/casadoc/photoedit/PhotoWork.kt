package net.maxeo.casadoc.photoedit

import android.graphics.Bitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.R
import net.maxeo.casadoc.commands.Command
import net.maxeo.casadoc.commands.Order
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.photoedit.gl.Painter
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.Box
import net.maxeo.casadoc.retouch.RetouchPhoto
import java.io.File
import kotlin.math.floor
import net.maxeo.casadoc.photoedit.Job as BrushJob

/** Che cosa si disegna sotto il dito, finché è appoggiato. */
sealed interface Trace {
    /** Una linea: del lazo, che si chiude, o di un pennello largo [radius] punti dell'immagine. */
    class Line(val points: List<Spot>, val radius: Double = 0.0) : Trace
    class Rectangle(val box: Box) : Trace
    class Ellipse(val box: Box) : Trace
}

/** Un lavoro sui punti non ancora finito: intanto si vede così. */
class Waiting(val trace: Trace?, val show: ((PhotoProject) -> PhotoProject)?)

/** Chi tiene aperta un'immagine: dove finiscono la bozza, gli avvisi e gli errori. Si chiama dal thread principale. */
interface PhotoHost {
    /** L'immagine è cambiata: la bozza si riscrive. */
    fun keep(w: PhotoWork)
    fun say(text: UiText)

    /** Un lavoro che può non riuscire: gli errori li dice chi ospita. */
    fun task(block: suspend () -> Unit): Job

    /** Fa [block] su un altro thread, e se dura fa vedere che si aspetta. */
    suspend fun <T> waiting(label: UiText, block: () -> T): T

    /** Fa [use] col file che chi ospita chiama [name], e col titolo da dare al suo livello; bloccante. */
    fun <T> reading(name: String, use: (File, String) -> T): T

    /** I punti di una foto da aggiungere; bloccante. */
    fun bring(w: PhotoWork, file: File): PixelRef

    /** Il soggetto toccato in [at] del livello [layer], dai punti com'erano; bloccante. */
    fun cut(w: PhotoWork, p: PhotoProject, layer: String, tap: CutTap, near: Boolean): PhotoProject
}

/** Chi guarda una sessione, e si aggiorna. */
interface PhotoWatcher {
    fun changed()

    /** Si è scelto un livello, anche lo stesso di prima. */
    fun chosen() = changed()
}

/**
 * Un'immagine a livelli aperta, senza schermata: i passi fatti, il livello scelto, i lavori in corso. La usano l'editor del telefono e quello nel browser, e si
 * cambia solo coi comandi di [PhotoCommands]. Tutto dal thread principale; i punti si cambiano su [painter].
 */
class PhotoWork(host: PhotoHost, val id: String, val store: PixelStore, start: PhotoProject, info: DraftInfo) {
    /** Cambia quando la sessione passa dal telefono al browser, o al contrario. */
    var host = host
        internal set
    private val watchers = LinkedHashSet<PhotoWatcher>()
    fun watch(w: PhotoWatcher) { watchers += w }
    fun unwatch(w: PhotoWatcher) { watchers -= w }
    private fun told() = watchers.toList().forEach { it.changed() }

    /** Falso appena la si chiude: i lavori ancora in corso si buttano. */
    var open = true
        internal set

    var history = History(start)
        private set(v) {
            field = v
            told()
        }
    val project get() = history.now

    /** Com'era quando si è aperta. */
    val start = start

    var info = info
        internal set(v) {
            field = v
            told()
        }

    var selected: String? = start.layers.lastOrNull()?.id
        set(v) {
            field = v
            watchers.toList().forEach { it.chosen() }
        }
    val layer get() = project.find(selected)

    var waiting = emptyList<Waiting>()
        private set(v) {
            field = v
            told()
        }

    /** Come cambia l'immagine mentre si lavora, e che cosa si disegna sotto il dito. */
    var preview: ((PhotoProject) -> PhotoProject)? = null
        set(v) {
            field = v
            told()
        }
    var trace: Trace? = null
        set(v) {
            field = v
            told()
        }

    /** Come sta cambiando il testo o la forma di un livello, finché non è ridisegnato davvero. */
    var sketch: Pair<String, Art>? = null
        private set(v) {
            field = v
            told()
        }

    /** Quanto è ingrandita l'immagine per chi la guarda: testi e forme in prova si disegnano così fini. */
    var zoom = 1f

    /** L'immagine con quello che si sta facendo. */
    val shown get() = awaited.let { p -> preview?.invoke(p) ?: p }

    /** Lo stesso, senza il gesto che si sta facendo adesso. */
    internal val awaited get() = waiting.fold(project) { p, w -> w.show?.invoke(p) ?: p }

    // ---------------------------------------------------------------- i passi

    private var before: PhotoProject? = null

    /** Com'era all'inizio del gesto in corso: ogni movimento parte da qui. */
    val base get() = before ?: project

    /** Durante un gesto: si vede, ma il passo è uno solo, quando finisce ([settle]). */
    internal fun live(next: PhotoProject) {
        if (before == null) before = project
        history = history.copy(now = next)
    }

    fun settle() {
        val b = before ?: return
        before = null
        if (project == b) return
        history = history.add(project, b)
        changed(b)
    }

    /** Il gesto in corso si lascia perdere: torna com'era. */
    fun cancel() {
        val b = before
        preview = null
        trace = null
        sketch = null
        if (b != null) {
            before = null
            history = history.copy(now = b)
        }
    }

    internal fun step(next: PhotoProject) {
        settle()
        val b = project
        if (next == b) return
        history = history.add(next)
        changed(b)
    }

    fun undo() = turn(History::undo)
    fun redo() = turn(History::redo)

    private fun turn(way: (History) -> History) {
        if (waiting.isNotEmpty()) return
        settle()
        val b = project
        history = way(history)
        sketch = null
        preview = null
        changed(b)
    }

    private fun changed(before: PhotoProject) {
        if (project.find(selected) == null) selected = project.layers.lastOrNull()?.id
        // scegliere una zona non cambia l'immagine
        if (project.copy(selection = null) != before.copy(selection = null)) info = info.copy(changed = true)
        host.keep(this)
        sharpen()
    }

    /** Come il gesto si è visto finora, se lo sa chi manda il comando: se no la prova si rifà. Vale solo dentro [run]. */
    internal var trial: ((PhotoProject) -> PhotoProject)? = null
        private set

    /** Fa [order], uno dei [PhotoCommands]; con [live] il gesto non è finito. Se non si può lancia un errore da mostrare, e non cambia niente. Dà il lavoro da aspettare, se non è già finito. */
    fun run(order: Order<PhotoWork>, live: Boolean = false, show: ((PhotoProject) -> PhotoProject)? = null): Job? {
        if (!open) return null
        trial = show
        started = null
        val going = live && order.command.live
        // lo stesso comando, senza [live], chiude il gesto
        ending = !going && before != null && gesture === order.command
        if (going) gesture = order.command
        try {
            order.command.act(this, order.values, going)
            return started
        } finally {
            ending = false
            trial = null
        }
    }

    // il comando del gesto in corso, e se quello che si sta facendo è la sua fine
    private var gesture: Command<PhotoWork>? = null
    private var ending = false

    // l'ultimo lavoro cominciato
    private var started: Job? = null
    private fun work(block: suspend () -> Unit) = host.task(block).also { started = it }

    /** Un cambiamento che si calcola subito: durante un gesto parte da com'era all'inizio. */
    internal fun change(live: Boolean, make: (PhotoProject) -> PhotoProject) = if (live) live(make(base)) else if (ending) {
        live(make(base))
        settle()
    } else {
        settle()
        step(make(project))
    }

    // ---------------------------------------------------------------- lavori sui punti

    private val brushing = Mutex()

    /** Fa [work] sui punti senza fermare niente, un lavoro dopo l'altro; finché non è pronto si vede [w]. */
    internal fun turn(w: Waiting, then: () -> Unit = {}, quiet: Boolean = false, work: (PhotoProject) -> PhotoProject) {
        if (!open) return
        waiting += w
        if (!quiet) {
            trace = null
            preview = null
        }
        work {
            try {
                brushing.withLock {
                    while (open) {
                        val from = project
                        val next = withContext(painter) {
                            try {
                                follow(from, work(from))
                            } catch (e: OutOfMemoryError) {
                                throw FileProblem(RetouchPhoto.TOO_LARGE)
                            }
                        }
                        // intanto si è mosso un cursore: si rifà su com'è adesso
                        if (open && project !== from) continue
                        if (open) {
                            if (quiet) { if (next != from) replace(next) } else step(next)
                            then()
                        }
                        break
                    }
                }
            } finally {
                waiting -= w
            }
        }
    }

    /** Lo stesso passo, scritto meglio: non se ne aggiunge un altro. */
    private fun replace(next: PhotoProject) {
        history = history.copy(now = next)
        host.keep(this)
    }

    /** Se è cambiata la maschera di un soggetto con lo sfondo sfocato, si rifà anche quello che gli sta dietro. */
    private fun follow(from: PhotoProject, to: PhotoProject): PhotoProject {
        if (to == from) return to
        var painter: Painter? = null
        return try {
            Cutting.follow(store, from, to) { painter ?: Painter(store).also { painter = it } }
        } finally {
            painter?.close()
        }
    }

    /** Una pennellata finita: [show] è come si vedeva mentre la si faceva. */
    internal fun paint(job: BrushJob, cover: Cover, show: ((PhotoProject) -> PhotoProject)?) = turn(Waiting(trace, show)) { p -> Painting.done(store, p, job, cover) }

    // il livello nuovo su cui si sta disegnando, finché la prima pennellata non è pronta
    private var fresh: Layer? = null

    /** C'è un disegno nuovo a cui manca ancora la prima pennellata. */
    internal val drawing get() = fresh != null

    /** Il livello trasparente su cui va una pennellata che non ha ancora il suo. */
    internal fun sheet(): Layer = fresh?.takeIf { project.find(it.id) == null && (it.content as Picture).pixels.box == project.box } ?: blank(tr(R.string.photoedit_layer_drawing)).also { fresh = it }

    /** Una pennellata di colore: sul livello [sheet], che se non c'è ancora si mette sopra a [over]. */
    internal fun draw(job: BrushJob, cover: Cover, sheet: Layer, over: String?) = turn(Waiting(null, trial), {
        if (fresh?.id == sheet.id) fresh = null
        if (over == null || selected == over) selected = sheet.id
    }) { p -> Painting.done(store, sheet(p, sheet, over), job, cover) }

    internal fun sheet(p: PhotoProject, sheet: Layer, over: String?) = if (p.find(sheet.id) == null) Edits.add(p, sheet, over) else p

    /** Un livello trasparente grande come l'immagine, su cui si può disegnare. */
    internal fun blank(name: String) = Layer(Edits.newId(), name, Picture(store.blank(project.width, project.height), STILL, Made(Ink, STILL)))

    // ---------------------------------------------------------------- testi e forme

    /** Fa vedere [art] al posto di quello del livello [id], mentre lo si cambia. */
    internal fun sketch(id: String, art: Art) {
        val c = project.find(id)?.content as? Picture ?: return
        if (c.made == null) return
        val quick = ArtDraw.quick(store, art, ArtDraw.way(c), project.wide, zoom.toDouble())
        sketch = id to art
        preview = { p -> Edits.update(p, id) { it.copy(content = quick) } }
    }

    /** Ridisegna il livello com'è adesso in [sketch]. */
    fun redraw() {
        val now = sketch ?: return
        val (id, art) = now
        turn(Waiting(null, preview), { if (sketch === now) sketch = null }) { p ->
            val c = p.find(id)?.content as? Picture
            if (c?.made == null || c.made.art == art) p else Edits.update(p, id) { it.copy(content = ArtDraw.picture(store, art, ArtDraw.way(c), p.wide)) }
        }
    }

    /** Un testo o una forma in un livello nuovo sopra a [over], che diventa quello scelto. */
    internal fun place(art: Art, way: Affine, name: String, over: String?) {
        val id = Edits.newId()
        val quick = Layer(id, name, ArtDraw.quick(store, art, way, project.wide, zoom.toDouble()))
        turn(Waiting(null) { p -> Edits.add(p, quick, over) }, { selected = id }) { p -> Edits.add(p, Layer(id, name, ArtDraw.picture(store, art, way, p.wide)), over) }
    }

    /** Testi e forme ingranditi si ridisegnano alla grandezza nuova. */
    private fun sharpen() {
        if (!open || project.all.none(ArtDraw::stale)) return
        turn(Waiting(null, null), quiet = true) { p ->
            p.all.filter(ArtDraw::stale).fold(p) { now, l -> (l.content as Picture).let { c -> Edits.update(now, l.id) { it.copy(content = ArtDraw.picture(store, c.made!!.art, ArtDraw.way(c), p.wide)) } } }
        }
    }

    /** Il colore dell'immagine nel punto [at]; null fuori, o dove non c'è niente. */
    suspend fun colorAt(at: Spot): Int? {
        val p = project
        if (at.x < 0 || at.y < 0 || at.x >= p.width || at.y >= p.height) return null
        val c = small(Edits.canvas(p, 1, 1, Affine.move(-floor(at.x), -floor(at.y))), 1).getPixel(0, 0)
        return (c and 0xffffff).takeIf { c ushr 24 > 0 }
    }

    /** [p], fatta coi punti di questa immagine, col lato lungo di [side]. */
    suspend fun small(p: PhotoProject, side: Int, ground: Int? = null): Bitmap = withContext(painter) { Painter(store).use { it.small(p, side, ground) } }

    // ---------------------------------------------------------------- selezioni

    /** Cambia la selezione. */
    internal fun pick(make: Selections.(PhotoProject) -> Mask?) = turn(Waiting(trace, null)) { p -> p.copy(selection = Selections(store).make(p)) }

    // l'ultimo tocco della bacchetta, con la selezione che c'era prima: cambiando la tolleranza si rifà
    private class Touched(val at: Spot, val before: Mask?, val joining: Joining, var made: Mask?)

    private var touched: Touched? = null

    internal fun wand(at: Spot, joining: Joining, tolerance: Float, everywhere: Boolean) {
        val t = Touched(at, project.selection, joining, null)
        touched = t
        wand(t, tolerance, everywhere)
    }

    /** La bacchetta di nuovo nello stesso punto, regolata in un altro modo. */
    internal fun again(tolerance: Float, everywhere: Boolean) {
        val t = touched ?: return
        if (project.selection == t.made && t.made != null) wand(t, tolerance, everywhere)
    }

    private fun wand(t: Touched, tolerance: Float, everywhere: Boolean) = turn(Waiting(null, null), { t.made = project.selection }) { p ->
        p.copy(selection = Painter(store).use { Selections(store).wand(p.copy(selection = t.before), p, it, listOf(t.at), tolerance, everywhere, t.joining) })
    }

    /** Il pezzo scelto in un livello nuovo; con [move] dal suo sparisce. */
    internal fun separate(id: String, move: Boolean) {
        val made = Edits.newId()
        turn(Waiting(null, null), { selected = made }) { p ->
            val l = p.find(id) ?: return@turn p
            val all = Selections(store)
            val piece = Edits.duplicate(PhotoProject(1, 1, listOf(l)), l.id, tr(R.string.photoedit_cut_name, l.name)).layers[1].copy(id = made, mask = all.masked(p, l.mask, true), locked = false)
            val rest = if (move) Edits.update(p, id) { it.copy(mask = all.masked(p, it.mask, false)) } else p
            Edits.add(rest, piece, id)
        }
    }

    // ---------------------------------------------------------------- livelli

    /** Fonde [layers] in un livello solo, al posto del primo, e toglie gli altri. */
    internal fun merge(layers: List<Layer>) {
        val place = layers.first()
        val from = project
        work {
            val ref = host.waiting(UiText(R.string.photoedit_merging)) { Painter(store).use { it.flat(from.copy(layers = layers)) } }
            if (!open || project !== from) return@work
            val whole = layers.size == from.layers.size && layers.zip(from.layers).all { (a, b) -> a.id == b.id }
            val one = place.copy(content = Picture(ref), opacity = 1f, mask = null, clipped = false, visible = true, blend = if (whole) Blend.NORMAL else place.blend)
            step(layers.filter { it.id != place.id }.fold(Edits.replace(from, place.id) { listOf(one) }) { p, l -> Edits.replace(p, l.id) { emptyList() } })
            selected = one.id
        }
    }

    /** Prepara delle immagini fuori dallo schermo, poi [use] le mette al loro posto. */
    internal fun layers(use: (List<Layer>) -> Unit, read: () -> List<Layer>) = work {
        val made = host.waiting(UiText(R.string.retouch_opening)) {
            try {
                read()
            } catch (e: OutOfMemoryError) {
                throw FileProblem(RetouchPhoto.TOO_LARGE)
            }
        }
        if (open) use(made)
    }

    /** Un livello con la foto [file]; bloccante. */
    internal fun layer(file: File, title: String): Layer = host.bring(this, file).let { ref -> Layer(Edits.newId(), title, Picture(ref, Edits.centered(project, ref.width, ref.height))) }

    /** Mette [made] uno sull'altro sopra a [over]. */
    internal fun stack(made: List<Layer>, over: String?) {
        var top = over
        step(made.fold(project) { p, l -> Edits.add(p, l, top).also { top = l.id } })
        selected = top
    }

    // ---------------------------------------------------------------- luce

    private var improving = false

    /** Un livello di luce in cima, o agganciato a [only]. Si guarda una copia piccola, lontano dal thread dello schermo. */
    internal fun improve(only: String?) {
        if (improving) return
        improving = true
        work {
            try {
                val before = project
                before.all.firstOrNull { it.visible && it.opacity > 0 && (it.adjustment as? Light)?.let(AutoLight::toned) == true }?.let {
                    selected = it.id
                    return@work host.say(UiText(R.string.improve_already))
                }
                val light = host.waiting(UiText(R.string.improve_looking)) { AutoLight.of(Painter(store).use { it.small(before, AutoLight.SIDE) }.let { b -> IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) } }) }
                // intanto si è chiusa o cambiata: quello che si è visto non vale più
                if (!open || project != before) return@work
                if (light == null) host.say(UiText(R.string.improve_good)) else improved(light, only)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.error("CasadocPhoto", LogEvent.FILE_IO, e)
                host.say(UiText(R.string.improve_failed))
            } catch (e: OutOfMemoryError) {
                host.say(UiText(R.string.improve_failed))
            } finally {
                improving = false
            }
        }
    }

    internal fun improved(light: Light, only: String?) {
        val l = Layer(Edits.newId(), tr(R.string.improve), Adjust(light), clipped = only != null, mask = project.selection)
        step(Edits.add(project, l, only ?: project.layers.last().id))
        selected = l.id
    }

    companion object {
        /** I punti si cambiano uno per volta in tutta l'app: due foto grandi insieme non ci starebbero in memoria. */
        @OptIn(ExperimentalCoroutinesApi::class)
        internal val painter = Dispatchers.Default.limitedParallelism(1)
    }
}
