package net.maxeo.casadoc.ui.studio

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.ClipSound
import net.maxeo.casadoc.video.HiddenZone
import net.maxeo.casadoc.video.Keep
import net.maxeo.casadoc.video.PairPoint
import net.maxeo.casadoc.video.SecondSpan
import net.maxeo.casadoc.video.VideoDocument
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import net.maxeo.casadoc.video.ZoneEdits
import net.maxeo.casadoc.video.ZoneKey
import net.maxeo.casadoc.video.ZoneKind
import net.maxeo.casadoc.video.ZonePoints
import net.maxeo.casadoc.video.ZoneShape
import net.maxeo.casadoc.video.ZoneTimes
import kotlin.math.cos
import kotlin.math.sin
import net.maxeo.casadoc.studio.VideoCommands.PIECE
import net.maxeo.casadoc.studio.VideoCommands.SECOND
import net.maxeo.casadoc.studio.VideoCommands.KEEP
import net.maxeo.casadoc.studio.VideoCommands.ZONES
import net.maxeo.casadoc.studio.VideoCommands

/**
 * Lo spazio delle zone nascoste. Il pezzo si vede da solo e intero, a velocità normale e senza le altre tracce: così la zona si mette sull'immagine com'è nel file, anche
 * dove l'inquadratura la taglia, e ogni fotogramma si raggiunge col suo tempo vero. Qui i tempi sono quelli del file che si vede.
 *
 * Lo stesso spazio serve a «Tieni» ([keeping]): la forma è una sola, vale per tutto il pezzo, e quello che resta fuori si vede scurito.
 */
@Stable
internal class ZoneEditing(private val session: EditorSession, private val preview: MontagePreview, private val sources: Sources, private val scope: CoroutineScope, private val say: (UiText) -> Unit) {
    /** Il pezzo su cui si lavora; [second] se è la sua altra ripresa, che del suo file si vede fra [from] e [until]. */
    private data class Target(val id: String, val second: Boolean, val from: Long = 0, val until: Long = 0, val keep: Boolean = false)

    private var target by mutableStateOf<Target?>(null)

    val open get() = target != null
    val second get() = target?.second == true
    val keeping get() = target?.keep == true

    /** Se il pezzo ha un'altra ripresa, con zone sue. */
    val paired get() = target?.let { t -> session.project.clips.find { it.id == t.id }?.second } != null

    /** Il pezzo da solo; null se lo spazio è chiuso o il pezzo non c'è più. */
    val project: VideoProject? by derivedStateOf { target?.let { alone(session.project, it) }?.let { VideoProject(session.project.id, session.project.name, listOf(it)) } }

    val piece: Clip? get() = project?.clips?.single()

    /** Quanto i tempi del file che si vede sono più avanti di quelli delle zone nel progetto. */
    private val offset get() = target?.takeIf { it.second }?.let { t -> session.project.clips.find { it.id == t.id }?.second?.offset } ?: 0

    private fun alone(p: VideoProject, t: Target): Clip? {
        val key = ZoneEdits.key(t.id, t.second)
        p.clips.find { it.id == t.id }?.let { c ->
            if (!t.second) return Clip(key, c.file, c.start, c.end, c.still, sound = c.sound, pose = c.pose, zones = c.zones, keep = c.keep.takeIf { t.keep })
            val s = c.second ?: return null
            return Clip(key, s.file, t.from, t.until, sound = ClipSound(muted = true), pose = s.pose ?: c.pose, zones = s.zones.map { it.later(s.offset) }, keep = s.keep?.takeIf { t.keep }?.later(s.offset))
        }
        return p.overlays.find { it.id == t.id }?.let { Clip(key, it.file, it.start, it.end, it.still, sound = it.sound, pose = it.pose, zones = it.zones, keep = it.keep.takeIf { _ -> t.keep }) }
    }

    /** La forma dell'immagine: quella del video, che è lei sola. */
    val aspect get() = preview.size.let { (w, h) -> w.toFloat() / h.coerceAtLeast(1) }

    /** L'istante del fotogramma che si vede. */
    var frame by mutableLongStateOf(0L)
        private set

    /** Dove si è, dall'inizio del pezzo. */
    var position by mutableLongStateOf(0L)
        private set

    /** Il primo fotogramma può essere un filo prima dell'inizio del pezzo: il video comincia da lui. */
    private var begin = 0L

    private var chosen by mutableStateOf<String?>(null)
    private var draft by mutableStateOf<HiddenZone?>(null)

    /** Quanto sfuma il bordo della parte da tenere, mentre si muove il cursore. */
    private var softDraft by mutableStateOf<Float?>(null)
    val soft get() = softDraft ?: piece?.keep?.soft ?: Keep.SOFT

    /** Quelle su cui si lavora: le zone nascoste di [c], o la sua parte da tenere. */
    private fun own(c: Clip): List<HiddenZone> = if (keeping) listOfNotNull(c.keep?.zone(c.start, c.end)) else c.zones

    val zones: List<HiddenZone> get() = piece?.let(::own).orEmpty().map { z -> draft?.takeIf { it.id == z.id } ?: z }
    val current: HiddenZone? get() = zones.find { it.id == chosen }

    /** Quelle che si vedono in questo fotogramma. */
    fun shown(z: HiddenZone) = piece?.let { ZoneTimes.on(listOf(z), frame, it.start, it.end).singleOrNull() }

    /** La forma che si sta per disegnare; null se si lavora su quelle che ci sono. */
    var drawing by mutableStateOf<ZoneShape?>(null)

    /** Si ridisegna la forma di [current], da questo punto in poi. */
    var redrawing by mutableStateOf(false)
        private set

    private var spot by mutableStateOf<Boolean?>(null)

    /** Se le modifiche valgono solo da questo punto, e non per tutta la zona. Una zona che ne segue già qualcosa si corregge punto per punto: spostarla tutta scoprirebbe il resto. */
    var here: Boolean
        get() = spot ?: ((current?.keys?.size ?: 0) > 1)
        set(value) {
            settle(commit = true)
            spot = value
        }

    private fun HiddenZone.put(key: ZoneKey) = if (here) with(key) else moved(key)

    private var kind = ZoneKind.COVER
    private var moving: Job? = null
    private var warned = false

    fun enter(id: String, keep: Boolean = false) = enter(id, false, keep)

    /** Il pezzo di A su cui si lavora, se sotto la parte che si tiene non c'è niente; null se c'è, o se non si sta tenendo una parte. */
    val alone: String? get() = target?.takeIf { it.keep && !it.second }?.let { t -> session.project.clips.find { it.id == t.id && it.second?.look?.front != 0 }?.id }

    /** Passa alle zone dell'altra ripresa del pezzo, o torna a quelle della prima. */
    fun turn(second: Boolean) {
        val t = target ?: return
        if (second != t.second) enter(t.id, second, t.keep)
    }

    private fun enter(id: String, second: Boolean, keep: Boolean) {
        preview.pause()
        settle(commit = true)
        moving?.cancel()
        moving = scope.launch {
            val p = session.project
            val c = p.clips.find { it.id == id }
            val span = if (!second) null else withContext(Dispatchers.IO) { c?.second?.let { s -> SecondSpan.of(c, sources.length(s.file)) } }?.takeIf { it.shown > 0 }
                ?: return@launch say(UiText(R.string.zones_second_gone))
            val t = Target(id, second, span?.from ?: 0, span?.to ?: 0, keep)
            val alone = alone(p, t) ?: return@launch
            // si comincia da quello che si stava guardando
            val i = p.clips.indexOfFirst { it.id == id }
            val at = if (i >= 0) p.clips[i].fileAt((session.position - p.starts[i]).coerceIn(0, p.clips[i].length)) + (p.clips[i].second?.offset?.takeIf { second } ?: 0)
                else p.overlays.first { it.id == id }.let { o -> o.fileAt((session.position - o.at).coerceIn(0, o.length)) }
            val first = withContext(Dispatchers.IO) { runCatching { begin(alone) to near(alone, at) } }.getOrElse { return@launch problem(it) }
            begin = first.first
            frame = first.second
            position = maxOf(0, frame - begin)
            chosen = null
            spot = null
            redrawing = false
            preview.zoning = alone.id
            preview.keeping = keep
            target = t
            select(zones.firstOrNull { shown(it) != null } ?: zones.firstOrNull())
            drawing = if (zones.isEmpty()) ZoneShape.OVAL else null
        }
    }

    private fun problem(e: Throwable) {
        AppLog.error("CasadocStudio", LogEvent.TRIM, e)
        say(UiText(R.string.studio_broken))
    }

    private fun begin(c: Clip) = if (c.still) c.start else minOf(c.start, sources.frameAt(c.file, c.start))

    /** Il fotogramma di [c] che si vede ad [at]; bloccante. */
    private fun near(c: Clip, at: Long) = if (c.still) at.coerceIn(c.start, c.end - 1) else {
        // l'ultimo istante può essere già del fotogramma dopo, che il pezzo non fa vedere
        val near = Sources.near(c.file, at.coerceIn(c.start, maxOf(c.start, c.end - 1)))
        near.first
    }

    fun leave() {
        val t = target ?: return
        preview.pause()
        settle(commit = true)
        moving?.cancel()
        val p = session.project
        val time = frame - offset
        target = null
        drawing = null
        chosen = null
        preview.zoning = null
        preview.keeping = false
        // si torna nel montaggio sullo stesso fotogramma
        val i = p.clips.indexOfFirst { it.id == t.id }
        val at = if (i >= 0) p.starts[i] + p.clips[i].elapsedAt(time).coerceIn(0, maxOf(0, p.clips[i].length - 1))
            else p.overlays.find { it.id == t.id }?.let { it.at + it.elapsedAt(time).coerceIn(0, maxOf(0, it.length - 1)) }
        if (at != null) session.position = at.coerceIn(0, p.length)
    }

    /** Mentre il video va: la posizione segue il lettore. */
    fun follow(at: Long) {
        position = at.coerceIn(0, piece?.length ?: 0)
        frame = begin + position
    }

    /** Dove deve cominciare l'anteprima: un filo prima, perché il lettore fa vedere il primo fotogramma da lì in poi, e conta in millesimi. */
    val start get() = maxOf(0, position - AIM)

    /** Va all'istante [at] dall'inizio del pezzo; quando ci si ferma ([moving] falso) si va proprio su un fotogramma. */
    fun seek(at: Long, moving: Boolean = false) {
        settle(commit = true)
        follow(at)
        preview.seek(position)
        if (!moving) land()
    }

    /** Si ferma sul fotogramma che si vede qui: le correzioni hanno il suo tempo vero, e non quello della striscia. */
    fun land() = go { near(it, frame) }

    private fun go(find: (Clip) -> Long?) {
        val c = piece ?: return
        settle(commit = true)
        moving?.cancel()
        moving = scope.launch {
            val to = withContext(Dispatchers.IO) { runCatching { find(c) } }.getOrElse { return@launch problem(it) } ?: return@launch
            show(to)
        }
    }

    private fun show(time: Long) {
        frame = time
        position = maxOf(0, time - begin)
        preview.seek(start, exact = true)
    }

    /** Il fotogramma prima o quello dopo, coi tempi veri del file; una foto ne ha trenta al secondo, come nel video. */
    fun step(forward: Boolean) {
        preview.pause()
        val now = frame
        go { c ->
            if (c.still) (now + if (forward) PHOTO_STEP else -PHOTO_STEP).takeIf { it in c.start until c.end }
            else if (forward) Sources.frames(c.file, now, now).firstOrNull { it > now }?.takeIf { it < c.end }
            else Sources.frames(c.file, now - 1, now).lastOrNull { it < now }?.takeIf { it >= begin }
        }
    }

    /** La correzione prima o dopo questo fotogramma. */
    fun key(forward: Boolean) = current?.keys?.let { keys -> if (forward) keys.firstOrNull { it.at > frame } else keys.lastOrNull { it.at < frame } }

    fun jump(to: ZoneKey) {
        preview.pause()
        settle(commit = true)
        moving?.cancel()
        show(to.at)
    }

    fun select(z: HiddenZone?) {
        settle(commit = true)
        if (chosen != z?.id) spot = null
        chosen = z?.id
        redrawing = false
        if (!keeping) z?.let { kind = it.kind }
    }

    /** Si aggiunge una zona, o si ridisegna quella scelta. */
    fun draw(shape: ZoneShape, again: Boolean = false) {
        preview.pause()
        settle(commit = true)
        if (!again && !keeping && zones.size >= HiddenZone.MOST) return say(UiText(R.string.zones_most, HiddenZone.MOST))
        drawing = shape
        redrawing = again
    }

    fun stopDrawing() {
        drawing = null
        redrawing = false
    }

    /** Finito di disegnare: [line] è il bordo della forma libera, o due angoli opposti delle altre. */
    fun drawn(line: List<PairPoint>) {
        val shape = drawing ?: return
        val made = if (shape == ZoneShape.FREE) ZonePoints.of(line, aspect) else {
            val (a, b) = line.first() to line.last()
            val half = PairPoint(ZonePoints.tidy(kotlin.math.abs(b.x - a.x) / 2), ZonePoints.tidy(kotlin.math.abs(b.y - a.y) / 2))
            if (half.x < SMALLEST || half.y < SMALLEST) null else PairPoint(ZonePoints.tidy((a.x + b.x) / 2), ZonePoints.tidy((a.y + b.y) / 2)) to listOf(half)
        }
        // un tocco non è un disegno
        val (center, points) = made ?: return say(UiText(R.string.zones_small))
        place(shape, center, points)
    }

    /** Una forma già fatta in mezzo all'immagine, per chi non disegna col dito. */
    fun center() {
        val shape = drawing ?: return
        val half = if (aspect > 1) PairPoint(ZonePoints.tidy(.18f / aspect), .18f) else PairPoint(.18f, ZonePoints.tidy(.18f * aspect))
        val round = List(HiddenZone.FREE_POINTS) { i -> (2 * Math.PI * i / HiddenZone.FREE_POINTS).let { PairPoint(ZonePoints.tidy(half.x * cos(it).toFloat()), ZonePoints.tidy(half.y * sin(it).toFloat())) } }
        place(shape, PairPoint(.5f, .5f), if (shape == ZoneShape.FREE) round else listOf(half))
    }

    private fun place(shape: ZoneShape, center: PairPoint, points: List<PairPoint>) {
        val c = piece ?: return
        val again = current.takeIf { redrawing }
        stopDrawing()
        val key = ZoneKey(frame, center.x, center.y, points = points)
        if (again != null) return change(again.put(key))
        val z = HiddenZone(if (keeping) Keep.ID else VideoProjects.newId(), c.start, c.end, kind, shape, points, listOf(key.copy(points = null)))
        if (commit(if (keeping) listOf(z) else c.zones + z)) {
            chosen = z.id
            spot = null
        }
    }

    /** Un passo del gesto: di quanto si sposta, si ingrandisce e gira, in gradi, intorno a [at]; tutto da 0 a 1 dell'immagine. */
    fun move(dx: Float, dy: Float, zoom: Float = 1f, turn: Float = 0f, at: PairPoint? = null) {
        val z = current ?: return
        val now = shown(z) ?: return
        val scale = (now.scale * zoom).coerceIn(HiddenZone.SCALE)
        val pivot = at ?: PairPoint(now.x, now.y)
        // si gira in punti, dove una misura vale lo stesso nei due versi
        val r = turn * Math.PI / 180
        val k = scale / now.scale
        val (px, py) = (now.x - pivot.x) * aspect to now.y - pivot.y
        val x = pivot.x + (px * cos(r) - py * sin(r)).toFloat() * k / aspect + dx
        val y = pivot.y + (px * sin(r) + py * cos(r)).toFloat() * k + dy
        val next = z.put(ZoneKey(frame, x.coerceIn(HiddenZone.PLACE), y.coerceIn(HiddenZone.PLACE), scale, ((now.turn + turn) % 360 + 360) % 360))
        draft = next
        val c = piece ?: return
        if (keeping) preview.attempt(c.id, Keep.of(next, soft)) else preview.attempt(c.id, c.zones.map { if (it.id == next.id) next else it })
    }

    /** Il bordo della parte da tenere sfuma di [value], da 0 a 1; il gesto finisce con [settle]. */
    fun soften(value: Float) {
        val z = current ?: return
        val c = piece ?: return
        softDraft = value.coerceIn(0f, 1f)
        preview.attempt(c.id, Keep.of(z, soft))
    }

    /** Uno spostamento coi pulsanti: un passo solo. */
    fun nudge(dx: Float, dy: Float, zoom: Float = 1f, turn: Float = 0f) {
        move(dx, dy, zoom, turn)
        settle(commit = true)
    }

    /** Finito il gesto la prova diventa una modifica sola, o si lascia perdere. */
    fun settle(commit: Boolean) {
        val z = draft ?: current.takeIf { softDraft != null } ?: return
        draft = null
        val c = piece
        val all = c?.let(::own).orEmpty()
        val now = all.find { it.id == z.id }
        val same = now == z && (!keeping || soft == c?.keep?.soft)
        if (!commit || now == null || same || !commit(all.map { if (it.id == z.id) z else it })) preview.dropAttempt()
        softDraft = null
    }

    private fun change(z: HiddenZone) {
        val c = piece ?: return
        commit(own(c).map { if (it.id == z.id) z else it })
    }

    fun change(to: ZoneKind) {
        kind = to
        settle(commit = true)
        current?.let { change(it.copy(kind = to)) }
    }

    /** Il tratto comincia, o finisce, a questo fotogramma. */
    fun bound(end: Boolean) {
        settle(commit = true)
        val z = current ?: return
        val c = piece ?: return
        val next = if (end) z.copy(end = if (c.end - frame < ZoneTimes.EDGE) c.end else frame) else z.copy(start = minOf(frame, c.end - 1).let { if (it - c.start < ZoneTimes.EDGE) minOf(it, c.start) else it })
        if (next.end > next.start) change(next) else say(UiText(R.string.zones_span_empty))
    }

    fun whole() {
        settle(commit = true)
        val c = piece ?: return
        current?.let { change(it.copy(start = minOf(it.start, c.start), end = maxOf(it.end, c.end))) }
    }

    fun removeKey() {
        settle(commit = true)
        current?.let { change(it.without(frame)) }
    }

    fun remove() {
        settle(commit = false)
        val c = piece ?: return
        val gone = current ?: return
        commit(own(c).filter { it.id != gone.id })
        select(zones.firstOrNull())
        if (zones.isEmpty()) drawing = ZoneShape.OVAL
    }

    /** Falso se il montaggio diventerebbe troppo grande per salvarsi: allora non cambia niente. */
    private fun commit(zones: List<HiddenZone>): Boolean {
        val t = target ?: return false
        val by = -offset
        val before = session.project
        val order = if (t.keep) VideoCommands.keep(PIECE of t.id, SECOND of t.second, KEEP of zones.firstOrNull()?.let { Keep.of(it, soft).later(by) })
            else VideoCommands.zones(PIECE of t.id, SECOND of t.second, ZONES of zones.map { it.later(by) })
        if (!session.run(order)) return false
        if (session.project != before && !warned && VideoDocument.weight(session.project) > CasadocFormat.MAX_JSON_BYTES * 9 / 10) {
            warned = true
            say(UiText(R.string.zones_heavy_soon))
        }
        return true
    }

    fun undo() {
        if (draft != null || softDraft != null) return settle(commit = false)
        session.undo()
        stay()
    }

    fun redo() {
        settle(commit = false)
        session.redo()
        stay()
    }

    private fun stay() {
        val c = piece ?: return leave()
        val all = own(c)
        if (current == null) chosen = all.firstOrNull()?.id
        if (all.isEmpty()) drawing = drawing ?: ZoneShape.OVAL else stopDrawing()
        if (frame !in c.start until c.end) land()
    }

    companion object {
        /** Trenta fotogrammi al secondo. */
        private const val PHOTO_STEP = 33_333L

        /** Meno di un millesimo di secondo. */
        private const val AIM = 999L

        /** La metà del lato più corto che si può disegnare. */
        private const val SMALLEST = .005f
    }
}
