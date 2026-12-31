package net.maxeo.casadoc.ui.studio

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.photoedit.Adjustment
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.EffectShapes
import net.maxeo.casadoc.video.OverlayEdits
import net.maxeo.casadoc.video.PairGeometry
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairPoint
import net.maxeo.casadoc.video.Framing
import net.maxeo.casadoc.video.Pose
import net.maxeo.casadoc.video.SecondSpan
import net.maxeo.casadoc.video.Tracks
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.FileSpan
import net.maxeo.casadoc.video.HiddenZone
import net.maxeo.casadoc.video.ZoneTimes
import net.maxeo.casadoc.studio.ZonePictures
import net.maxeo.casadoc.video.lookAt
import java.io.File
import net.maxeo.casadoc.studio.VideoCommands.OVER
import net.maxeo.casadoc.studio.VideoCommands.FROM
import net.maxeo.casadoc.studio.VideoCommands.TO
import net.maxeo.casadoc.studio.VideoCommands.EFFECT
import net.maxeo.casadoc.studio.VideoCommands.KIND
import net.maxeo.casadoc.studio.VideoCommands

/** Lo spazio degli effetti nell'editor: il tratto su cui lavora, l'effetto di cui si vedono i cursori e quello che si sta provando. */
@Stable
internal class EffectEditing(private val session: EditorSession, private val preview: MontagePreview) {
    /** Il tratto del montaggio; null se lo spazio è chiuso. */
    var target by mutableStateOf<LongRange?>(null)
        private set

    /** Il pezzo sopra A su cui lavora; null se lavora su A. */
    var over by mutableStateOf<String?>(null)
        private set

    /** Il tratto segnato con cui si è entrati: vale per tutte e due le strisce. */
    private var marked by mutableStateOf<LongRange?>(null)

    val open get() = target != null

    var current by mutableStateOf<EffectKind?>(null)
        private set

    /** Fra le regolazioni di [EffectKind.GRADE], quella di cui si vedono i cursori; null per la prima. */
    var picked by mutableStateOf<Class<out Adjustment>?>(null)

    /** Il pannello scorre fino ai cursori: chi è arrivato con «Migliora» non ha scelto niente dall'elenco. */
    var reveal by mutableStateOf(false)

    private var draft by mutableStateOf<Effect?>(null)

    /** Il progetto da cui è partita la prova: se intanto cambia, la prova non vale più. */
    private var from: VideoProject? = null

    fun enter(run: Edits.EffectRun?, seek: (Long) -> Unit) {
        val id = if (run != null) run.over else session.selectedOver
        val mark = session.span?.takeIf { session.markEnd != null }
        val span = run?.let { it.start..it.end } ?: if (id == null) session.target else spanOf(id) ?: return
        if (span.isEmpty() || span.first == span.last) return
        preview.pause()
        session.clear()
        marked = mark
        open(id, span, seek)
        // in fondo al pezzo quello che c'è sotto può essere un altro
        sides = OverlayEdits.find(session.project, id)?.let { Side(Tracks.below(session.project, it.track, session.position)?.id, it.id) }
        current = run?.kind
    }

    private fun open(id: String?, span: LongRange, seek: (Long) -> Unit) {
        over = id
        target = span
        // da fuori dal tratto non si vedrebbe che cosa cambia
        val inside = session.position.coerceIn(span.first, maxOf(span.first, span.last - 100_000))
        if (inside != session.position) seek(inside)
    }

    /** Fin dove si vede il pezzo [id] nel tratto segnato se c'è. */
    private fun spanOf(id: String): LongRange? {
        val p = session.project
        val o = OverlayEdits.find(p, id) ?: return null
        val from = maxOf(o.at, marked?.first ?: 0)
        val to = minOf(o.until, marked?.last ?: Long.MAX_VALUE, p.length)
        return if (to > from) from..to else null
    }

    /** I due pezzi fra cui si passa: quello sopra e quello che si vede subito sotto, null se è di A. */
    data class Side(val lower: String?, val upper: String)

    private var sides by mutableStateOf<Side?>(null)

    /** Entrando da un pezzo sopra restano i suoi; lavorando su A, sopra c'è il primo sotto il cursore, o del tratto segnato. Null se non ce n'è. */
    val between: Side?
        get() {
            val p = session.project
            sides?.let { s -> if (OverlayEdits.find(p, s.upper) != null && (s.lower == null || OverlayEdits.find(p, s.lower) != null)) return s }
            val here = OverlayEdits.all(p, session.position).firstOrNull { !p.hidden(it.track) && spanOf(it.id) != null }?.id
            return (here ?: marked?.let { p.overlays.firstOrNull { o -> spanOf(o.id) != null }?.id })?.let { Side(null, it) }
        }

    /** Passa agli effetti del pezzo [id], uno dei due di [between]. */
    fun turn(id: String?, seek: (Long) -> Unit) {
        if (id == over) return
        sides = between
        settle(commit = true)
        val span = if (id == null) marked ?: session.target else spanOf(id) ?: return
        open(id, span, seek)
        current = null
    }

    fun leave() {
        settle(commit = false)
        over = null
        sides = null
        marked = null
        target = null
        current = null
    }

    /** Com'è [kind] in tutto il tratto, con la prova in corso; null se non c'è, o non dappertutto uguale. */
    fun at(kind: EffectKind): Effect? {
        val span = target ?: return null
        return draft?.takeIf { it.kind == kind }
            ?: over.let { if (it == null) Edits.effectOver(session.project, span.first, span.last, kind) else OverlayEdits.effectOver(session.project, it, span.first, span.last, kind) }
    }

    private fun VideoProject.with(effect: Effect, span: LongRange) =
        over.let { if (it == null) Edits.effect(this, span.first, span.last, effect) else OverlayEdits.effect(this, it, span.first, span.last, effect) }

    /** Se c'è già se ne vedono i cursori; se no si aggiunge, com'è [first]. */
    fun choose(kind: EffectKind, first: Effect = EffectShapes.first(kind)) {
        val span = target ?: return
        settle(commit = true)
        if (at(kind) == null) session.run(VideoCommands.addEffect(OVER of over, FROM of span.first, TO of span.last, EFFECT of first))
        current = kind
    }

    /** [to] nel tratto, in un passo solo: per le scelte che si fanno con un tocco, anche se l'effetto non c'è ancora. */
    fun change(to: Effect) {
        val span = target ?: return
        settle(commit = true)
        session.run(VideoCommands.effect(OVER of over, FROM of span.first, TO of span.last, EFFECT of to))
        current = to.kind
    }

    /** Fa vedere [to] sul video, senza toccare il progetto. */
    fun attempt(to: Effect) {
        val span = target ?: return
        val base = from ?: session.project.also { from = it }
        draft = to
        val tried = base.with(to, span)
        preview.attempt(tried.clips.associate { it.id to it.effects } + tried.overlays.associate { it.id to it.effects })
    }

    /** Finito il gesto la prova diventa una modifica sola, o si lascia perdere. */
    fun settle(commit: Boolean) {
        val span = target ?: return
        val to = draft ?: return
        val base = from
        draft = null
        from = null
        val next = session.project.with(to, span)
        // la prova resta sul video finché l'anteprima non prende il progetto nuovo
        if (commit && base?.clips == session.project.clips && base.overlays == session.project.overlays && next != session.project) session.run(VideoCommands.effect(OVER of over, FROM of span.first, TO of span.last, EFFECT of to)) else preview.dropAttempt()
    }

    fun remove() {
        val span = target ?: return
        val kind = current ?: return
        settle(commit = false)
        session.run(VideoCommands.removeEffect(OVER of over, FROM of span.first, TO of span.last, KIND of kind))
        current = null
    }

    /** Annulla prima il gesto non finito, poi l'ultima modifica. */
    fun undo() {
        if (draft != null) return settle(commit = false)
        session.undo()
        stay()
    }

    fun redo() {
        settle(commit = false)
        session.redo()
        stay()
    }

    /** Tornando indietro il video può essere più corto: il tratto resta al suo interno, o non c'è più. */
    private fun stay() {
        val span = target ?: return
        val o = over?.let { OverlayEdits.find(session.project, it) ?: return leave() }
        if (o != null) {
            // annullando può essere tornato da un'altra parte
            val from = maxOf(span.first, o.at)
            val to = minOf(span.last, o.until, session.project.length)
            target = if (to - from >= Edits.SHORTEST) from..to else o.at..minOf(o.until, session.project.length)
            return
        }
        val end = minOf(span.last, session.project.length)
        if (end - span.first < Edits.SHORTEST) leave() else target = span.first..end
    }
}

/** Quello che si vede a un istante del montaggio: le due riprese, o una sola, e quella su cui si lavora. */
internal data class Shots(
    val first: File, val firstAt: Long, val second: File?, val secondAt: Long,
    /** Come stanno insieme; null se la ripresa è una sola. */
    val look: PairLook?,
    /** 0 se si lavora su A, o su tutte e due insieme; 1 se su un pezzo sopra. */
    val subject: Int,
    /** Il pezzo a due camere, senza effetti: dice fin dove arriva la seconda. */
    private val pair: Clip?,
    private val firstPose: Pose = Pose(), private val secondPose: Pose = Pose(),
    /** Vedi [VideoProject.fill]. */
    private val fill: Boolean = false,
    /** Le zone nascoste delle due, e il tratto dei loro pezzi. */
    private val firstHidden: FrameCache.Hidden? = null, private val secondHidden: FrameCache.Hidden? = null,
) {
    /** Se si può togliere un colore: solo a una ripresa che ne ha sotto un'altra. */
    val keyed get() = second != null
    val front get() = look?.front

    fun file(index: Int) = if (index == 0 || second == null) first else second
    fun at(index: Int) = if (index == 0) firstAt else secondAt
    fun pose(index: Int) = if (index == 0 || second == null) firstPose else secondPose

    /** La forma della ripresa [index], messa dritta; null se non si legge. Bloccante. */
    fun shape(sources: Sources, index: Int) = pose(index).aspect(sources.aspect(file(index)))

    /** Il fotogramma della ripresa [index], nella forma [aspect] con le bande nere. Bloccante. */
    fun frame(sources: Sources, index: Int, aspect: Float, side: Int = SIDE): Bitmap? {
        val w = if (aspect >= 1) side else (side * aspect).toInt().coerceAtLeast(1)
        val h = if (aspect >= 1) (side / aspect).toInt().coerceAtLeast(1) else side
        val at = if (index == 0 || pair == null || second == null) at(index)
        else (SecondSpan.of(pair, sources.length(second)) ?: return null).let { secondAt.coerceIn(it.from, maxOf(it.from, it.to - 1)) }
        val picture = Sources.frame(file(index), at, w, h, pose(index)) ?: return null
        val hidden = (if (index == 0 || second == null) firstHidden else secondHidden) ?: return picture
        val near = if (hidden.still) at..at else Sources.near(file(index), at)
        return ZonePictures.cover(picture, ZoneTimes.around(hidden.zones, at - hidden.offset, near.first - hidden.offset, near.last - hidden.offset, hidden.from, hidden.until), shape(sources, index))
    }

    /** Il colore sotto [point], da 0 a 1 sul video; null se lì la ripresa davanti non c'è. Bloccante. */
    fun colorAt(sources: Sources, aspect: Float, point: PairPoint): Int? {
        val index = front ?: return null
        val look = checkNotNull(look)
        val geometry = PairGeometry(aspect)
        val rect = geometry.slot(look, index)?.takeIf { point in it } ?: return null
        val part = geometry.crop(rect, shape(sources, index) ?: aspect, look.framing(index), framed = fill && look.framing(index) == Framing(), fill = false)
        val image = frame(sources, index, aspect) ?: return null
        return KeyColors.mean(image, part.left + part.width * (point.x - rect.left) / rect.width, part.top + part.height * (point.y - rect.top) / rect.height)
    }

    companion object {
        private const val SIDE = 640

        /** All'istante [position]; con [over] il soggetto è quel pezzo, nel suo istante più vicino, e sotto quello che si vede lì. Null se lì non c'è niente. */
        fun of(p: VideoProject, position: Long, over: String?): Shots? {
            val o = OverlayEdits.find(p, over)
            val here = if (o == null) position else position.coerceIn(o.at, maxOf(o.at, minOf(o.until, p.length) - 1))
            val index = Edits.clipAt(p, here)
            val c = p.clips.getOrNull(index) ?: return null
            val at = Edits.fileTime(p, index, here)
            if (o != null) return o.fileAt(here - o.at).let {
                val below = Tracks.below(p, o.track, here)
                Shots(below?.file ?: c.file, below?.let { b -> b.fileAt(here - b.at) } ?: at, o.file, it, o.lookAt(it), 1, null, below?.pose ?: c.pose, o.pose, p.fill,
                    if (below != null) hidden(below, below.zones, below.still) else hidden(c, c.zones, c.still), hidden(o, o.zones, o.still))
            }
            val s = c.second
            return Shots(c.file, at, s?.file, at + (s?.offset ?: 0), s?.lookAt(at), 0, c.copy(effects = emptyList(), second = s?.copy(effects = null)).takeIf { s != null },
                c.pose, s?.pose ?: c.pose, p.fill, hidden(c, c.zones, c.still), s?.let { hidden(c, it.zones, false, it.offset) })
        }

        private fun hidden(span: FileSpan, zones: List<HiddenZone>, still: Boolean, offset: Long = 0) = if (zones.isEmpty()) null else FrameCache.Hidden(zones, span.start, span.end, offset, still)
    }
}

/** I colori letti da un fotogramma. */
internal object KeyColors {
    /** Il colore dello sfondo, da cui si comincia: quello in alto ai lati, dove di solito non c'è nessuno; null se non è abbastanza vivo. */
    fun background(image: Bitmap, picture: Float): Int? {
        val part = EffectShapes.part(picture, image.width.toFloat() / image.height)
        val colors = listOf(.08f, .92f).map { mean(image, part[0] + (part[2] - part[0]) * it, part[1] + (part[3] - part[1]) * .1f) }
        val hsv = FloatArray(3)
        return colors.firstOrNull {
            Color.colorToHSV(it, hsv)
            hsv[1] > .45f && hsv[2] > .2f && hsv[0] in 70f..260f
        }?.and(0xFFFFFF)
    }

    /** La media di pochi punti attorno: uno solo può essere rumore. */
    fun mean(image: Bitmap, x: Float, y: Float): Int {
        val cx = (x * image.width).toInt().coerceIn(0, image.width - 1)
        val cy = (y * image.height).toInt().coerceIn(0, image.height - 1)
        var r = 0
        var g = 0
        var b = 0
        var n = 0
        for (py in maxOf(0, cy - 2)..minOf(image.height - 1, cy + 2)) for (px in maxOf(0, cx - 2)..minOf(image.width - 1, cx + 2)) {
            val c = image.getPixel(px, py)
            r += Color.red(c)
            g += Color.green(c)
            b += Color.blue(c)
            n++
        }
        return (r / n shl 16) or (g / n shl 8) or (b / n)
    }
}
