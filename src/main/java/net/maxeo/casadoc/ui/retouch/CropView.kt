package net.maxeo.casadoc.ui.retouch

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.PhotoEditing
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.Box
import net.maxeo.casadoc.retouch.Geometry
import net.maxeo.casadoc.retouch.Grip
import net.maxeo.casadoc.retouch.Retouch
import net.maxeo.casadoc.retouch.matrix
import kotlin.math.abs
import kotlin.math.min

/** Le maniglie stanno lontane dai bordi dello schermo: lì trascinare vuol dire tornare indietro. */
private val MARGIN = 40.dp

private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)

/** Dove si vede la foto girata: [zoom] punti dello schermo per ogni suo punto, a partire da [origin]. */
private class Spot(val zoom: Float, val origin: Offset) {
    fun toScreen(b: Box) = Offset((b.left * zoom).toFloat() + origin.x, (b.top * zoom).toFloat() + origin.y) to Size((b.width * zoom).toFloat(), (b.height * zoom).toFloat())
}

private fun spot(size: Size, w: Double, h: Double, margin: Float): Spot {
    val zoom = min((size.width - 2 * margin) / w, (size.height - 2 * margin) / h).toFloat().coerceAtLeast(1e-4f)
    return Spot(zoom, Offset((size.width - (w * zoom).toFloat()) / 2, (size.height - (h * zoom).toFloat()) / 2))
}

/** La foto com'è con le modifiche: tutta e coi bordi da trascinare se [cropping], se no già ritagliata. [original]: com'era prima di tutto. */
@Composable
internal fun CropView(editing: PhotoEditing, bitmap: Bitmap, cropping: Boolean, original: Boolean, description: String, modifier: Modifier) {
    val now = if (original) Retouch() else editing.now
    val photo = editing.photo
    val active by rememberUpdatedState(cropping && !original)
    Canvas(modifier.systemGestureExclusion().semantics { contentDescription = description }.pointerInput(editing) {
        val margin = MARGIN.toPx()
        var grip: Grip? = null
        var start = Box(0.0, 0.0, 0.0, 0.0)
        var moved = Offset.Zero
        fun at() = Geometry(photo.width, photo.height, editing.now)
        fun Geometry.where() = spot(Size(size.width.toFloat(), size.height.toFloat()), w, h, margin)
        detectDragGestures(
            onDragStart = { p ->
                val g = at()
                start = g.frame
                moved = Offset.Zero
                val (o, s) = g.where().toScreen(start)
                grip = if (active) gripAt(p, o, s, 32.dp.toPx()) else null
            },
            onDragEnd = editing::settle, onDragCancel = editing::settle,
        ) { change, by ->
            val held = grip ?: return@detectDragGestures
            change.consume()
            moved += by
            val g = at()
            val zoom = g.where().zoom
            editing.live(editing.now.copy(crop = g.dragged(start, held, (moved.x / zoom).toDouble(), (moved.y / zoom).toDouble())))
        }
    }) {
        val g = Geometry(photo.width, photo.height, now)
        val grow = Affine(photo.width.toDouble() / bitmap.width, 0.0, 0.0, 0.0, photo.height.toDouble() / bitmap.height, 0.0)
        if (cropping && !original) {
            val spot = spot(size, g.w, g.h, MARGIN.toPx())
            picture(bitmap, grow.then(g.placed), spot)
            val (o, s) = spot.toScreen(g.frame)
            frame(o, s)
        } else {
            val spot = spot(size, g.frame.width, g.frame.height, 8.dp.toPx())
            clipRect(spot.origin.x, spot.origin.y, spot.origin.x + (g.frame.width * spot.zoom).toFloat(), spot.origin.y + (g.frame.height * spot.zoom).toFloat()) { picture(bitmap, grow.then(g.output), spot) }
        }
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
