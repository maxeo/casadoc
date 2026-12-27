package net.maxeo.casadoc.ui.photoedit

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.PhotoEditing
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.Spot
import net.maxeo.casadoc.photoedit.Stroke
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.Geometry
import net.maxeo.casadoc.retouch.matrix
import androidx.compose.ui.graphics.drawscope.Stroke as Line

/** La foto ritagliata su cui passare il dito per togliere le macchie; [size] è la misura del pennello, da 0 a 1. */
@Composable
internal fun HealView(editing: PhotoEditing, g: Geometry, bitmap: Bitmap, size: Float, description: String, onBefore: (Boolean) -> Unit, onStroke: (Stroke) -> Unit, modifier: Modifier) {
    val looking = remember(editing) { Looking() }
    looking.margin = with(LocalDensity.current) { 14.dp.toPx() }
    val dp = LocalDensity.current.density
    // la vista ragiona su un'immagine grande quanto il ritaglio
    val p = remember(g.outWidth, g.outHeight) { PhotoProject(g.outWidth, g.outHeight, emptyList()) }
    val now by rememberUpdatedState(p)
    val radius by rememberUpdatedState((3 + size * size * 95) * dp)
    val done by rememberUpdatedState(onStroke)
    var line by remember { mutableStateOf<Stroke?>(null) }
    val touch = remember(editing) {
        object : Touching {
            override val taps get() = true
            override val strokes get() = true
            private fun at(o: Offset) = looking.point(now, o).let { Spot(it.x.toDouble(), it.y.toDouble()) }
            override fun start(at: Offset): Boolean {
                line = Stroke(listOf(at(at)), (radius / looking.of(now).zoom).toDouble(), 0.7)
                return true
            }

            override fun move(at: Offset, by: Offset) {
                line = line?.let { it.copy(points = it.points + at(at)) }
            }

            override fun end(moved: Boolean) {
                line?.let(done)
                line = null
            }

            override fun cancel() {
                line = null
            }
        }
    }
    Canvas(modifier.systemGestureExclusion().onSizeChanged { looking.area = Size(it.width.toFloat(), it.height.toFloat()) }.semantics { contentDescription = description }.fingers(editing, looking, { now }, { touch }, onBefore)) {
        val s = looking.of(p)
        val grow = Affine(editing.photo.width.toDouble() / bitmap.width, 0.0, 0.0, 0.0, editing.photo.height.toDouble() / bitmap.height, 0.0)
        val m = grow.then(g.output).then(Affine.scale(s.zoom.toDouble())).then(Affine.move(s.x.toDouble(), s.y.toDouble())).matrix()
        clipRect(s.x, s.y, s.x + p.width * s.zoom, s.y + p.height * s.zoom) { drawIntoCanvas { it.nativeCanvas.drawBitmap(bitmap, m, SMOOTH) } }
        for (t in editing.waiting + listOfNotNull(line)) {
            val r = t.radius.toFloat() * s.zoom
            fun out(q: Spot) = Offset(s.x + q.x.toFloat() * s.zoom, s.y + q.y.toFloat() * s.zoom)
            if (t.points.distinct().size == 1) drawCircle(PAINT, r, out(t.points[0]))
            else drawPath(Path().apply { t.points.forEachIndexed { i, q -> out(q).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } } }, PAINT, style = Line(r * 2, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

private val SMOOTH = Paint(Paint.FILTER_BITMAP_FLAG)
private val PAINT = Color(0x8042a5f5)
