package net.maxeo.casadoc.ui.photoedit

import net.maxeo.casadoc.photoedit.PhotoCommands.selectWand
import net.maxeo.casadoc.photoedit.PhotoCommands.selectShape
import net.maxeo.casadoc.photoedit.PhotoCommands.selectRectangle
import net.maxeo.casadoc.photoedit.PhotoCommands.selectNone
import net.maxeo.casadoc.photoedit.PhotoCommands.selectEllipse
import net.maxeo.casadoc.photoedit.PhotoCommands.selectBrush
import net.maxeo.casadoc.photoedit.PhotoCommands.patch
import net.maxeo.casadoc.photoedit.PhotoCommands.maskBrush
import net.maxeo.casadoc.photoedit.PhotoCommands.brush
import net.maxeo.casadoc.photoedit.PhotoCommands.TOLERANCE
import net.maxeo.casadoc.photoedit.PhotoCommands.STRENGTH
import net.maxeo.casadoc.photoedit.PhotoCommands.REVEAL
import net.maxeo.casadoc.photoedit.PhotoCommands.RADIUS
import net.maxeo.casadoc.photoedit.PhotoCommands.LINE
import net.maxeo.casadoc.photoedit.PhotoCommands.LAYER
import net.maxeo.casadoc.photoedit.PhotoCommands.JOINING
import net.maxeo.casadoc.photoedit.PhotoCommands.HARDNESS
import net.maxeo.casadoc.photoedit.PhotoCommands.FROM
import net.maxeo.casadoc.photoedit.PhotoCommands.EVERYWHERE
import net.maxeo.casadoc.photoedit.PhotoCommands.EDGE
import net.maxeo.casadoc.photoedit.PhotoCommands.BRUSH
import net.maxeo.casadoc.photoedit.PhotoCommands.BOX
import net.maxeo.casadoc.photoedit.PhotoCommands.AT
import net.maxeo.casadoc.photoedit.Trace
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.PhotoHand
import net.maxeo.casadoc.PhotoSession
import net.maxeo.casadoc.Picking
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.photoedit.Brush
import net.maxeo.casadoc.photoedit.Job
import net.maxeo.casadoc.photoedit.Joining
import net.maxeo.casadoc.photoedit.Painting
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.Picture
import net.maxeo.casadoc.photoedit.Region
import net.maxeo.casadoc.photoedit.Spot
import net.maxeo.casadoc.photoedit.gl.Sight
import net.maxeo.casadoc.retouch.Box

private fun Offset.spot() = Spot(x.toDouble(), y.toDouble())
private fun Sight.out(p: Spot) = Offset(x + p.x.toFloat() * zoom, y + p.y.toFloat() * zoom)

/** Quello che si vede dell'immagine, nei suoi punti. */
private fun Looking.seen(p: PhotoProject): Box {
    val s = of(p)
    return Box((-s.x / s.zoom).toDouble(), (-s.y / s.zoom).toDouble(), ((area.width - s.x) / s.zoom).toDouble(), ((area.height - s.y) / s.zoom).toDouble())
}

/** Sceglie una zona: due angoli, una linea chiusa, un colore o a pennellate. */
internal class PickTouch(private val session: PhotoSession, private val looking: Looking, private val dp: Float) : Touching {
    override val taps get() = true
    override val strokes get() = true
    private val hand get() = session.hand
    private val points = ArrayList<Spot>()
    private var picking = Picking.RECTANGLE
    private var radius = 0.0

    override fun start(at: Offset): Boolean {
        val p = session.project
        picking = hand.picking
        points.clear()
        points += looking.point(p, at).spot()
        radius = (hand.reach * dp / looking.of(p).zoom).toDouble()
        session.finger = at
        if (picking == Picking.BRUSH) session.trace = Trace.Line(points.toList(), radius)
        return true
    }

    override fun move(at: Offset, by: Offset) {
        session.finger = at
        val now = looking.point(session.project, at).spot()
        when (picking) {
            Picking.RECTANGLE, Picking.ELLIPSE -> {
                if (points.size > 1) points.removeAt(1)
                points += now
                session.trace = box().let { if (picking == Picking.RECTANGLE) Trace.Rectangle(it) else Trace.Ellipse(it) }
            }
            Picking.LASSO, Picking.BRUSH -> {
                points += now
                session.trace = Trace.Line(points.toList(), if (picking == Picking.BRUSH) radius else 0.0)
            }
            Picking.WAND -> Unit
        }
    }

    private fun box() = Box(minOf(points[0].x, points[1].x), minOf(points[0].y, points[1].y), maxOf(points[0].x, points[1].x), maxOf(points[0].y, points[1].y))

    override fun end(moved: Boolean) {
        session.finger = null
        val all = points.toList()
        val joining = hand.joining
        when (picking) {
            Picking.WAND -> if (!moved) session.run(selectWand(AT of all[0], TOLERANCE of hand.tolerance, EVERYWHERE of hand.everywhere, JOINING of joining))
            Picking.BRUSH -> session.run(selectBrush(LINE of all, RADIUS of radius.toFloat(), HARDNESS of hand.hardness, JOINING of joining))
            // un tocco fuori da tutto toglie la selezione
            else -> if (!moved) { if (joining == Joining.NEW) session.run(selectNone()) else session.trace = null } else {
                session.run(when (picking) {
                    Picking.RECTANGLE -> selectRectangle(BOX of box(), JOINING of joining)
                    Picking.ELLIPSE -> selectEllipse(BOX of box(), JOINING of joining)
                    else -> selectShape(EDGE of all, JOINING of joining)
                })
            }
        }
    }

    override fun cancel() {
        session.finger = null
        session.trace = null
    }
}

/** Se [at] cade sull'immagine del livello. */
private fun net.maxeo.casadoc.photoedit.Layer.holds(at: Spot): Boolean {
    val c = content as? Picture ?: return false
    val back = c.place.inverse()
    return back.x(at.x, at.y) in 0.0..c.pixels.width.toDouble() && back.y(at.x, at.y) in 0.0..c.pixels.height.toDouble()
}

/** Dipinge sul livello scelto, o sulla sua maschera ([mask]). */
internal class BrushTouch(private val session: PhotoSession, private val looking: Looking, private val dp: Float, private val mask: Boolean, private val say: (UiText) -> Unit) : Touching {
    override val taps get() = true
    override val strokes get() = true
    private val hand: PhotoHand get() = session.hand
    private var painting: Painting? = null

    // la toppa: prima si segna la zona, poi la si trascina dove prendere
    private val line = ArrayList<Spot>()
    private var from: Offset? = null
    private var setting = false
    private var fresh = false

    override fun start(at: Offset): Boolean {
        val p = session.project
        val spot = looking.point(p, at).spot()
        // con una regolazione scelta si dipinge sull'immagine che c'è sotto il dito
        if (!mask && session.layer?.content !is Picture) p.layers.lastOrNull { it.visible && !it.locked && it.content is Picture && it.holds(spot) }?.let { session.selected = it.id }
        val l = session.layer
        painting = null
        from = null
        setting = false
        line.clear()
        val refused = when {
            l == null || !mask && l.content !is Picture -> R.string.photoedit_choose_picture
            l.locked -> R.string.photoedit_locked_detail
            !l.visible -> R.string.photoedit_hidden_detail
            else -> null
        }
        if (refused != null) {
            say(UiText(refused))
            return false
        }
        session.finger = at
        val brush = hand.brush.takeIf { !mask }
        if (brush == Brush.CLONE && hand.source == null && hand.apart == null) {
            setting = true
            return true
        }
        if (brush == Brush.PATCH) {
            if (hand.patch?.holds(spot) == true) {
                from = at
                painting = Painting(session.store, p, Job(l!!.id, brush, 1f), looking.seen(p), 1.0, 1.0).also { it.fill(hand.patch!!) }
            } else {
                hand.patch = null
                line += spot
            }
            return true
        }
        fresh = brush == Brush.CLONE && hand.apart == null
        if (fresh) hand.apart = hand.source!!.let { Spot(it.x - spot.x, it.y - spot.y) }
        val job = Job(l!!.id, brush, if (brush == Brush.HEAL) 1f else hand.strength, if (brush == Brush.CLONE) hand.apart else null, hand.reveal)
        // sulla maschera si continua da com'è adesso, anche se le pennellate di prima non sono ancora finite
        painting = Painting(session.store, if (mask) session.shown else p, job, looking.seen(p), (hand.reach * dp / looking.of(p).zoom).toDouble(), hand.hardness.toDouble()).also { it.add(spot) }
        show()
        return true
    }

    private fun show() {
        val a = painting ?: return
        val apart = from?.let { hand.apart }
        session.preview = { p -> a.show(p, if (a.job.brush == Brush.PATCH) apart else a.job.from) }
        session.trace = if (a.job.brush == Brush.HEAL) Trace.Line(a.stroke.points, a.radius) else null
    }

    override fun move(at: Offset, by: Offset) {
        session.finger = at
        val spot = looking.point(session.project, at).spot()
        val a = painting
        if (a == null) {
            if (setting) return
            line += spot
            session.trace = Trace.Line(line.toList())
            return
        }
        if (from != null) {
            val zoom = looking.of(session.project).zoom
            hand.apart = Spot((by.x / zoom).toDouble(), (by.y / zoom).toDouble())
        } else a.add(spot)
        show()
    }

    override fun end(moved: Boolean) {
        val at = session.finger
        session.finger = null
        fresh = false
        val a = painting
        painting = null
        when {
            setting -> at?.let { hand.source = looking.point(session.project, it).spot() }
            a == null -> {
                session.trace = null
                if (moved && line.size > 2) hand.patch = Region(line.toList())
            }
            from != null -> {
                val apart = hand.apart
                val region = hand.patch
                hand.put()
                if (moved && apart != null && region != null) session.run(patch(LAYER of a.job.layer, EDGE of region.line, FROM of apart), show = { p -> a.show(p, apart) }) else {
                    session.preview = null
                    hand.patch = region
                }
            }
            else -> a.stroke.let { s ->
                val kind = a.job.brush
                session.run(if (kind == null) maskBrush(LAYER of a.job.layer, LINE of s.points, RADIUS of s.radius.toFloat(), HARDNESS of s.hardness.toFloat(), STRENGTH of a.job.strength, REVEAL of a.job.reveal)
                    else brush(LAYER of a.job.layer, BRUSH of kind, LINE of s.points, RADIUS of s.radius.toFloat(), HARDNESS of s.hardness.toFloat(), STRENGTH of a.job.strength, FROM of a.job.from), show = a::show)
            }
        }
    }

    override fun cancel() {
        painting = null
        session.finger = null
        session.trace = null
        session.preview = null
        // la distanza decisa da questa pennellata non vale
        if (from != null || fresh) hand.apart = null
        fresh = false
    }
}

/** La linea sotto il dito, le pennellate che si stanno ancora facendo, la zona della toppa e il posto da cui si clona. */
internal fun DrawScope.traces(session: PhotoSession, sight: Sight, radius: Float, color: Color) {
    fun line(points: List<Spot>, closed: Boolean) = Path().apply {
        points.forEachIndexed { i, p -> sight.out(p).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }
        if (closed) close()
    }
    for (t in session.waiting.mapNotNull { it.trace } + listOfNotNull(session.trace)) when (t) {
        is Trace.Rectangle -> sight.onScreen(t.box).let { (at, size) -> dashed { drawRect(it.first, at, size, style = it.second) } }
        is Trace.Ellipse -> sight.onScreen(t.box).let { (at, size) -> dashed { drawOval(it.first, at, size, style = it.second) } }
        is Trace.Line -> if (t.radius == 0.0) line(t.points, true).let { p -> dashed { drawPath(p, it.first, style = it.second) } } else {
            val r = t.radius.toFloat() * sight.zoom
            if (t.points.distinct().size == 1) drawCircle(color.copy(alpha = 0.45f), r, sight.out(t.points[0]))
            else drawPath(line(t.points, false), color.copy(alpha = 0.45f), style = Stroke(r * 2, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
    val hand = session.hand
    hand.patch?.let { r ->
        line(r.line, true).let { p -> dashed { drawPath(p, it.first, style = it.second) } }
        hand.apart?.let { d -> line(r.line.map { Spot(it.x + d.x, it.y + d.y) }, true).let { p -> dashed { drawPath(p, it.first, style = it.second) } } }
    }
    val finger = session.finger
    if (finger != null && radius > 0) ring(finger, radius)
    val from = if (hand.patch != null) null else hand.apart?.let { d -> finger?.let { Offset(it.x + d.x.toFloat() * sight.zoom, it.y + d.y.toFloat() * sight.zoom) } } ?: hand.source?.let(sight::out)
    if (from != null) {
        ring(from, 11.dp.toPx())
        for (d in listOf(Offset(18.dp.toPx(), 0f), Offset(0f, 18.dp.toPx()))) {
            drawLine(Color.Black, from - d, from + d, 3.dp.toPx())
            drawLine(Color.White, from - d, from + d, 1.5.dp.toPx())
        }
    }
}

private fun DrawScope.ring(at: Offset, radius: Float) {
    drawCircle(Color.Black.copy(alpha = 0.6f), radius, at, style = Stroke(3.dp.toPx()))
    drawCircle(Color.White, radius, at, style = Stroke(1.5.dp.toPx()))
}

/** Una linea bianca e nera, che si vede su tutto. */
private fun DrawScope.dashed(draw: (Pair<Color, Stroke>) -> Unit) {
    draw(Color.Black to Stroke(2.dp.toPx()))
    draw(Color.White to Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 6.dp.toPx()))))
}
