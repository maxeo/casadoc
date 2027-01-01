package net.maxeo.casadoc.ui.photoedit

import net.maxeo.casadoc.photoedit.PhotoCommands
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.PhotoSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.photoedit.Edits
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.Picture
import net.maxeo.casadoc.photoedit.degrees
import net.maxeo.casadoc.photoedit.gl.Sight
import net.maxeo.casadoc.photoedit.hit
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.Box
import net.maxeo.casadoc.retouch.Geometry
import net.maxeo.casadoc.retouch.Grip
import net.maxeo.casadoc.retouch.Retouch
import net.maxeo.casadoc.ui.retouch.gripAt
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

/** Il riquadro di un livello, anche girato: i quattro angoli in punti dell'immagine, in senso orario. */
internal fun corners(l: Layer): List<Offset>? {
    val c = l.content
    val (box, way) = if (c is Picture) c.pixels.box to c.place else (Edits.bounds(l) ?: return null) to Affine.move(0.0, 0.0)
    return box.corners().map { (x, y) -> Offset(way.x(x, y).toFloat(), way.y(x, y).toFloat()) }
}

private fun List<Offset>.middle() = fold(Offset.Zero, Offset::plus) / size.toFloat()
private fun Sight.out(p: Offset) = Offset(x + p.x * zoom, y + p.y * zoom)

/** Dove sta la maniglia per girare: sopra il lato alto, un poco fuori. */
private fun knob(shown: List<Offset>, far: Float): Offset {
    val top = (shown[0] + shown[1]) / 2f
    val way = top - shown.middle()
    val long = way.getDistance()
    return if (long < 1f) top - Offset(0f, far) else top + way * (far / long)
}

/**
 * Sposta, ingrandisce e gira il livello scelto: trascinando lo si sposta, dagli angoli lo si ingrandisce, dalla maniglia lo si gira. Un tocco sceglie
 * quello che si vede sotto il dito.
 */
internal class MoveTouch(private val session: PhotoSession, private val looking: Looking, private val near: Float, private val far: Float, private val guides: (Edits.Snap?) -> Unit, private val refused: (Int) -> Unit,
    /** I soli livelli da prendere, col riquadro intero: una scritta è quasi tutta vuota. [grips]: solo dalle maniglie. */
    private val only: ((Layer) -> Boolean)? = null, private val grips: Boolean = false) : Touching {
    private enum class Way { MOVE, SCALE, TURN, LOOK }

    private var way = Way.MOVE
    private var layer: Layer? = null
    private var still = false
    private var center = Offset.Zero
    private var from = Offset.Zero
    private var last = Offset.Zero
    override val holds get() = way == Way.MOVE || way == Way.LOOK

    override fun start(at: Offset): Boolean {
        val p = session.project
        val sight = looking.of(p)
        from = looking.point(p, at)
        last = Offset.Zero
        val l = session.layer?.takeIf { only?.invoke(it) != false }
        layer = l
        val shown = l?.let(::corners)?.map(sight::out)
        still = l != null && (l.locked || !Edits.shown(p, l.id))
        // senza un'immagine scelta si sposta la vista
        way = if (shown == null) Way.LOOK else {
            center = looking.point(p, shown.middle())
            when {
                still -> Way.MOVE
                (knob(shown, far) - at).getDistance() <= near -> Way.TURN
                shown.any { (it - at).getDistance() <= near } -> Way.SCALE
                else -> Way.MOVE
            }
        }
        if (grips && (way == Way.MOVE || way == Way.LOOK)) return false
        if (only != null && (shown == null || way == Way.MOVE && !inside(corners(l!!)!!, from))) {
            // fuori dal livello scelto si prende quello che c'è lì sotto
            val hit = p.layers.lastOrNull { o -> o.visible && o.adjustment == null && !o.locked && only.invoke(o) && corners(o)?.let { inside(it, from) } == true } ?: return false
            session.selected = hit.id
            layer = hit
            still = false
            way = Way.MOVE
        }
        return true
    }

    private fun inside(q: List<Offset>, p: Offset): Boolean {
        val sides = q.indices.map { i -> (q[(i + 1) % 4] - q[i]).let { s -> (p - q[i]).let { v -> s.x * v.y - s.y * v.x } } }
        return sides.all { it >= 0 } || sides.all { it <= 0 }
    }

    override fun move(at: Offset, by: Offset) {
        if (way == Way.LOOK) {
            looking.zoom(session.project, 1f, at, by - last)
            last = by
            return
        }
        val l = layer ?: return
        if (still) return
        val p = session.base
        val zoom = looking.of(p).zoom
        val now = looking.point(p, at)
        val change = when (way) {
            Way.MOVE, Way.LOOK -> {
                val (dx, dy) = (by.x / zoom).toDouble() to (by.y / zoom).toDouble()
                val box = corners(l)!!.let { c -> Box(c.minOf { it.x }.toDouble(), c.minOf { it.y }.toDouble(), c.maxOf { it.x }.toDouble(), c.maxOf { it.y }.toDouble()) }.moved(dx, dy)
                val snap = Edits.snap(p, box, (SNAP / zoom).toDouble()).also(guides)
                // di punti interi, così i colori restano esatti
                Affine.move((dx + snap.dx).roundToInt().toDouble(), (dy + snap.dy).roundToInt().toDouble())
            }
            Way.SCALE -> {
                val k = ((now - center).getDistance() / (from - center).getDistance().coerceAtLeast(1f)).toDouble().coerceIn(0.02, 50.0)
                about(center, Affine.scale(k))
            }
            Way.TURN -> {
                fun angle(o: Offset) = atan2((o.y - center.y).toDouble(), (o.x - center.x).toDouble()) * 180 / PI
                val before = (l.content as? Picture)?.place?.degrees ?: 0.0
                var to = before + angle(now) - angle(from)
                // vicino al dritto ci si ferma
                (to / 90).roundToInt().let { if (abs(to - it * 90) < 2.5) to = it * 90.0 }
                Affine.turn(to - before, center.x.toDouble(), center.y.toDouble())
            }
        }
        session.run(PhotoCommands.move(PhotoCommands.LAYER of l.id, PhotoCommands.WAY of change), live = true)
    }

    override fun end(moved: Boolean) {
        guides(null)
        val l = layer
        if (!moved && only == null) runCatching { session.store.hit(session.project, from.x.toDouble(), from.y.toDouble()) }.getOrNull()?.let { session.selected = it.id }
        else if (still && l != null && way != Way.LOOK) refused(if (l.locked) R.string.photoedit_locked_detail else R.string.photoedit_hidden_detail)
        session.settle()
    }

    override fun cancel() {
        guides(null)
        session.cancel()
    }

    companion object {
        const val SNAP = 22f
    }
}

internal fun about(c: Offset, change: Affine) = Affine.move(-c.x.toDouble(), -c.y.toDouble()).then(change).then(Affine.move(c.x.toDouble(), c.y.toDouble()))

/** Il riquadro del livello scelto con le sue maniglie, e le guide a cui si è fermato. */
internal fun DrawScope.handles(l: Layer?, sight: Sight, snap: Edits.Snap?, far: Float, color: Color) {
    snap?.x?.let { x -> (sight.x + x.toFloat() * sight.zoom).let { drawLine(GUIDE, Offset(it, 0f), Offset(it, size.height), 1.5.dp.toPx()) } }
    snap?.y?.let { y -> (sight.y + y.toFloat() * sight.zoom).let { drawLine(GUIDE, Offset(0f, it), Offset(size.width, it), 1.5.dp.toPx()) } }
    val q = l?.takeIf { it.visible }?.let(::corners)?.map(sight::out) ?: return
    val path = Path().apply {
        moveTo(q[0].x, q[0].y)
        for (i in 1..3) lineTo(q[i].x, q[i].y)
        close()
    }
    drawPath(path, Color.Black.copy(alpha = 0.5f), style = Stroke(3.dp.toPx()))
    drawPath(path, Color.White, style = Stroke(1.5.dp.toPx()))
    if (l.locked) return
    val top = (q[0] + q[1]) / 2f
    val k = knob(q, far)
    drawLine(Color.White, top, k, 1.5.dp.toPx())
    for (p in q + k) {
        drawCircle(Color.Black.copy(alpha = 0.5f), 9.dp.toPx(), p)
        drawCircle(if (p == k) color else Color.White, 7.5.dp.toPx(), p)
    }
}

private val GUIDE = Color(0xffff4fa3)

/** Il ritaglio da trascinare; [now] e [change] sono la scelta fatta fin qui, in punti dell'immagine. */
internal class CropTouch(private val session: PhotoSession, private val looking: Looking, private val near: Float, private val now: () -> Retouch, private val change: (Retouch) -> Unit) : Touching {
    private var grip: Grip? = null
    private var start: Box? = null
    private var before = Retouch()

    private fun at() = session.project.let { Geometry(it.width, it.height, now()) }

    override fun start(at: Offset): Boolean {
        val f = at().frame
        val s = looking.of(session.project)
        grip = gripAt(at, s.out(Offset(f.left.toFloat(), f.top.toFloat())), Size(f.width.toFloat() * s.zoom, f.height.toFloat() * s.zoom), near)
        start = f
        before = now()
        return grip != null
    }

    override fun move(at: Offset, by: Offset) {
        val zoom = looking.of(session.project).zoom
        change(now().copy(crop = at().dragged(start!!, grip!!, (by.x / zoom).toDouble(), (by.y / zoom).toDouble())))
    }

    override fun end(moved: Boolean) = Unit
    override fun cancel() = change(before)
}

internal fun Sight.onScreen(b: Box) = out(Offset(b.left.toFloat(), b.top.toFloat())) to Size(b.width.toFloat() * zoom, b.height.toFloat() * zoom)
