package net.maxeo.casadoc.ui.retouch

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.min
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import net.maxeo.casadoc.PhotoEditing
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.Box
import net.maxeo.casadoc.retouch.CropSight
import net.maxeo.casadoc.retouch.Geometry
import net.maxeo.casadoc.retouch.Grip
import net.maxeo.casadoc.retouch.Pinch
import net.maxeo.casadoc.retouch.Retouch
import net.maxeo.casadoc.retouch.matrix
import net.maxeo.casadoc.retouch.pinched

/** Le maniglie stanno lontane dai bordi dello schermo: lì trascinare vuol dire tornare indietro. */
private val MARGIN = 40.dp

private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)

/** Dove si vede la foto girata: [zoom] punti dello schermo per ogni suo punto, a partire da [origin]. */
private class Spot(val zoom: Float, val origin: Offset)

private fun spot(size: Size, w: Double, h: Double, margin: Float): Spot {
    val zoom = min((size.width - 2 * margin) / w, (size.height - 2 * margin) / h).toFloat().coerceAtLeast(1e-4f)
    return Spot(zoom, Offset((size.width - (w * zoom).toFloat()) / 2, (size.height - (h * zoom).toFloat()) / 2))
}

/** Oltre questi gradi le dita stanno girando davvero: prima è solo la mano che allarga storta. */
private const val TURN_FROM = 5.0

/**
 * La foto com'è con le modifiche: tutta e coi bordi da trascinare se [cropping], se no già ritagliata. [original]: com'era prima di tutto.
 * Ritagliando, due dita allargano, spostano e girano la foto sotto il ritaglio.
 */
@Composable
internal fun CropView(editing: PhotoEditing, bitmap: Bitmap, cropping: Boolean, original: Boolean, description: String, modifier: Modifier) {
    val now = if (original) Retouch() else editing.now
    val photo = editing.photo
    val active by rememberUpdatedState(cropping && !original)
    val scope = rememberCoroutineScope()
    // da dove si guarda la foto; null: tutta. Vale per com'è girata ([side]): di un quarto o allo specchio si ricomincia
    var sight by remember(editing) { mutableStateOf<CropSight?>(null) }
    var side by remember(editing) { mutableStateOf(0 to false) }
    // con le dita sopra la vista resta dov'è, anche se il ritaglio esce un po' dallo schermo
    var held by remember(editing) { mutableStateOf(false) }

    fun seen(size: Size, margin: Float, g: Geometry): CropSight {
        val area = area(size, margin)
        val s = sight?.takeIf { side == editing.now.quarters to editing.now.mirrored } ?: return CropSight.whole(area, g.w, g.h)
        return if (held) s else s.rested(area, g.w, g.h, g.frame)
    }
    Canvas(modifier.systemGestureExclusion().semantics { contentDescription = description }.pointerInput(editing) {
        val margin = MARGIN.toPx()
        var back: Job? = null
        fun at() = Geometry(photo.width, photo.height, editing.now)
        fun canvas() = Size(size.width.toFloat(), size.height.toFloat())
        awaitEachGesture {
            val down = awaitFirstDown()
            if (!active) return@awaitEachGesture
            back?.cancel()
            sight = seen(canvas(), margin, at())
            side = editing.now.quarters to editing.now.mirrored
            held = true
            val first = at()
            val start = first.frame
            val grip = sight!!.toScreen(start).let { gripAt(down.position, Offset(it.left.toFloat(), it.top.toFloat()), Size(it.width.toFloat(), it.height.toFloat()), 32.dp.toPx()) }
            var dragging = false
            var single = true
            var pair: Two? = null
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.isEmpty() || !active) break
                    if (pressed.size == 1) {
                        pair = null
                        val change = pressed[0]
                        // tolto un dito, l'altro non trascina più niente: si è appena alzata la mano
                        if (!single || grip == null) continue
                        val moved = change.position - down.position
                        if (!dragging && moved.getDistance() > viewConfiguration.touchSlop) dragging = true
                        if (!dragging) continue
                        change.consume()
                        val zoom = sight!!.zoom
                        editing.live(editing.now.copy(crop = at().dragged(start, grip, moved.x / zoom, moved.y / zoom)))
                        continue
                    }
                    single = false
                    val two = pair?.takeIf { p -> pressed.any { it.id == p.a } && pressed.any { it.id == p.b } }
                        ?: Two(pressed[0], pressed[1], editing.now, sight!!).also { pair = it }
                    val by = two.pinch(pressed.first { it.id == two.a }.position, pressed.first { it.id == two.b }.position, viewConfiguration.touchSlop)
                    pressed.forEach { it.consume() }
                    if (by == null) continue
                    val (next, view) = two.from.pinched(photo.width, photo.height, two.sight, by)
                    sight = view
                    editing.live(next)
                }
            } finally {
                editing.settle()
                val g = at()
                val from = sight
                val room = area(canvas(), margin)
                val to = from?.rested(room, g.w, g.h, g.frame)
                if (from == null || to == null) held = false
                else back = scope.launch {
                    try {
                        animate(0f, 1f, animationSpec = tween(220)) { t, _ -> sight = from.toward(to, t.toDouble()) }
                    } finally {
                        // con un altro dito già appoggiato la vista è sua
                        if (isActive) {
                            held = false
                            // tutta: così resta tutta anche girando lo schermo
                            if (to.zoom <= CropSight.whole(room, g.w, g.h).zoom * 1.0001) sight = null
                        }
                    }
                }
            }
        }
    }) {
        val g = Geometry(photo.width, photo.height, now)
        val grow = Affine(photo.width.toDouble() / bitmap.width, 0.0, 0.0, 0.0, photo.height.toDouble() / bitmap.height, 0.0)
        if (cropping && !original) {
            val seen = seen(size, MARGIN.toPx(), g)
            picture(bitmap, grow.then(g.placed), Spot(seen.zoom.toFloat(), Offset(seen.x.toFloat(), seen.y.toFloat())))
            val f = seen.toScreen(g.frame)
            frame(Offset(f.left.toFloat(), f.top.toFloat()), Size(f.width.toFloat(), f.height.toFloat()))
        } else {
            val spot = spot(size, g.frame.width, g.frame.height, 8.dp.toPx())
            clipRect(spot.origin.x, spot.origin.y, spot.origin.x + (g.frame.width * spot.zoom).toFloat(), spot.origin.y + (g.frame.height * spot.zoom).toFloat()) { picture(bitmap, grow.then(g.output), spot) }
        }
    }
}

private fun area(size: Size, margin: Float) = Box(margin.toDouble(), margin.toDouble(), maxOf(margin + 1.0, (size.width - margin).toDouble()), maxOf(margin + 1.0, (size.height - margin).toDouble()))

/** Due dita appoggiate, e com'erano allora le modifiche ([from]) e la vista. */
private class Two(first: PointerInputChange, second: PointerInputChange, val from: Retouch, val sight: CropSight) {
    val a = first.id
    val b = second.id
    private val atA = first.position
    private val atB = second.position
    private var last = angle(atB - atA)
    private var turned = 0.0
    private var skip = 0.0
    private var moving = false

    private fun angle(v: Offset) = Math.toDegrees(atan2(v.y.toDouble(), v.x.toDouble()))

    /** Che cosa hanno fatto le dita fin qui, o null se sono quasi ferme. */
    fun pinch(nowA: Offset, nowB: Offset, slop: Float): Pinch? {
        if (!moving && (nowA - atA).getDistance() < slop && (nowB - atB).getDistance() < slop) return null
        moving = true
        val turn = angle(nowB - nowA)
        // passando da 180 a -180 si continua a girare dalla stessa parte
        turned += (turn - last + 540).mod(360.0) - 180
        last = turn
        if (skip == 0.0 && abs(turned) > TURN_FROM) skip = if (turned > 0) TURN_FROM else -TURN_FROM
        val (c0, c1) = (atA + atB) / 2f to (nowA + nowB) / 2f
        val zoom = (nowB - nowA).getDistance().coerceAtLeast(1f) / (atB - atA).getDistance().coerceAtLeast(1f)
        return Pinch(c0.x.toDouble(), c0.y.toDouble(), c1.x.toDouble(), c1.y.toDouble(), zoom.toDouble(), if (skip == 0.0) 0.0 else turned - skip)
    }
}

private fun DrawScope.picture(bitmap: Bitmap, placed: Affine, spot: Spot) {
    val m = placed.then(Affine.scale(spot.zoom.toDouble())).then(Affine.move(spot.origin.x.toDouble(), spot.origin.y.toDouble())).matrix()
    clipRect { drawIntoCanvas { it.nativeCanvas.drawBitmap(bitmap, m, smooth) } }
}

private fun gripAt(p: Offset, o: Offset, s: Size, near: Float): Grip? {
    fun side(v: Float, from: Float, to: Float): Int? {
        val (a, b) = abs(v - from) to abs(v - to)
        return if (a <= near && a <= b) -1 else if (b <= near) 1 else if (v in from..to) 0 else null
    }
    val x = side(p.x, o.x, o.x + s.width) ?: return null
    val y = side(p.y, o.y, o.y + s.height) ?: return null
    return Grip.entries.first { it.x == x && it.y == y }
}

/** Il ritaglio: fuori è scuro, dentro i terzi, agli angoli e ai lati le maniglie. */
private fun DrawScope.frame(o: Offset, s: Size) {
    val shade = Color.Black.copy(alpha = 0.6f)
    drawRect(shade, Offset.Zero, Size(size.width, o.y.coerceAtLeast(0f)))
    drawRect(shade, Offset(0f, o.y + s.height), Size(size.width, (size.height - o.y - s.height).coerceAtLeast(0f)))
    drawRect(shade, Offset(0f, o.y), Size(o.x.coerceAtLeast(0f), s.height))
    drawRect(shade, Offset(o.x + s.width, o.y), Size((size.width - o.x - s.width).coerceAtLeast(0f), s.height))
    val thin = 1.dp.toPx()
    for (i in 1..2) {
        drawLine(Color.White.copy(alpha = 0.45f), Offset(o.x + s.width * i / 3, o.y), Offset(o.x + s.width * i / 3, o.y + s.height), thin)
        drawLine(Color.White.copy(alpha = 0.45f), Offset(o.x, o.y + s.height * i / 3), Offset(o.x + s.width, o.y + s.height * i / 3), thin)
    }
    drawRect(Color.White, o, s, style = Stroke(thin * 1.5f))
    val thick = 4.dp.toPx()
    val long = min(22.dp.toPx(), min(s.width, s.height) / 3)
    for (g in Grip.entries) {
        val c = Offset(o.x + s.width * (g.x + 1) / 2, o.y + s.height * (g.y + 1) / 2)
        fun line(dx: Float, dy: Float) = drawLine(Color.White, c - Offset(dx.coerceAtLeast(0f), dy.coerceAtLeast(0f)), c + Offset((-dx).coerceAtLeast(0f), (-dy).coerceAtLeast(0f)), thick, StrokeCap.Round)
        when {
            g.x != 0 && g.y != 0 -> {
                line(g.x * long, 0f)
                line(0f, g.y * long)
            }
            g.x != 0 -> drawLine(Color.White, c - Offset(0f, long / 2), c + Offset(0f, long / 2), thick, StrokeCap.Round)
            g.y != 0 -> drawLine(Color.White, c - Offset(long / 2, 0f), c + Offset(long / 2, 0f), thick, StrokeCap.Round)
        }
    }
}
