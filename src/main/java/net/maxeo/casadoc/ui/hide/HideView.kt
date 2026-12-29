package net.maxeo.casadoc.ui.hide

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.HidingPhoto
import net.maxeo.casadoc.R
import net.maxeo.casadoc.hide.Zone
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.Box
import net.maxeo.casadoc.retouch.matrix
import net.maxeo.casadoc.ui.photoedit.Looking
import net.maxeo.casadoc.ui.photoedit.Touching
import net.maxeo.casadoc.ui.photoedit.fingers

/** La vista ragiona su un'immagine grande quanto la foto. */
private fun sheet(session: HidingPhoto) = PhotoProject(session.photo.width, session.photo.height, emptyList())

/** Un riquadro al centro di quello che si vede. */
internal fun Looking.middle(session: HidingPhoto): Box {
    val p = sheet(session)
    val a = point(p, Offset.Zero)
    val b = point(p, Offset(area.width, area.height))
    val (l, t) = a.x.coerceAtLeast(0f) to a.y.coerceAtLeast(0f)
    val (r, d) = b.x.coerceAtMost(p.width.toFloat()) to b.y.coerceAtMost(p.height.toFloat())
    val (w, h) = (r - l) / 3 to (d - t) / 8
    return Box(l + w.toDouble(), (t + d) / 2.0 - h / 2, r - w.toDouble(), (t + d) / 2.0 + h / 2)
}

/** La foto com'è coperta adesso. Un tocco copre o scopre un dato trovato, trascinando un dito si fa un riquadro, con due si ingrandisce. */
@Composable
internal fun HideView(session: HidingPhoto, looking: Looking, modifier: Modifier) {
    val p = remember(session) { sheet(session) }
    val density = LocalDensity.current.density
    looking.margin = 14 * density
    val zones = session.zones
    val style = session.now.style
    val shown by produceState<Bitmap>(session.photo.preview, session.found, session.now) { value = withContext(Dispatchers.Default) { session.photo.shown(session.photo.covering(zones, style)) } }
    var drawing by remember(session) { mutableStateOf<Box?>(null) }
    val touch = remember(session) {
        object : Touching {
            private var from = Offset.Zero
            override val taps get() = true

            override fun start(at: Offset): Boolean {
                from = at
                return true
            }

            override fun move(at: Offset, by: Offset) {
                val (a, b) = looking.point(p, from) to looking.point(p, at)
                fun x(v: Float) = v.coerceIn(0f, p.width.toFloat()).toDouble()
                fun y(v: Float) = v.coerceIn(0f, p.height.toFloat()).toDouble()
                drawing = Box(x(minOf(a.x, b.x)), y(minOf(a.y, b.y)), x(maxOf(a.x, b.x)), y(maxOf(a.y, b.y)))
            }

            override fun end(moved: Boolean) {
                val b = drawing
                drawing = null
                val zoom = looking.of(p).zoom
                if (moved) {
                    // un dito che scivola appena non fa un riquadro
                    if (b != null && minOf(b.width, b.height) * zoom >= 6 * density) session.add(b)
                    return
                }
                val at = looking.point(p, from)
                // i riquadri fatti a mano si scelgono, quelli trovati si accendono e si spengono; intorno a quelli piccoli vale anche vicino
                fun hit(z: Zone) = z.near(at.x, at.y, 10 * density / zoom)
                val own = session.now.drawn.lastOrNull { hit(HidingPhoto.zone(it.box)) }
                val found = if (own == null) session.found.lastOrNull { f -> f.zones.any(::hit) } else null
                session.selected = own?.id
                if (found != null) session.toggle(found.id)
            }

            override fun cancel() {
                drawing = null
            }
        }
    }
    val description = stringResource(R.string.retouch_size, p.width, p.height)
    val color = MaterialTheme.colorScheme.primary
    Canvas(modifier.clipToBounds().systemGestureExclusion().onSizeChanged { looking.area = Size(it.width.toFloat(), it.height.toFloat()) }.semantics { contentDescription = description }.fingers(session, looking, { p }, { touch }) { }) {
        val s = looking.of(p)
        val grow = Affine(p.width.toDouble() / shown.width, 0.0, 0.0, 0.0, p.height.toDouble() / shown.height, 0.0)
        val m = grow.then(Affine.scale(s.zoom.toDouble())).then(Affine.move(s.x.toDouble(), s.y.toDouble())).matrix()
        drawIntoCanvas { it.nativeCanvas.drawBitmap(shown, m, SMOOTH) }
        fun outline(z: Zone, line: Color, wide: Float, dashed: Boolean = false) {
            val path = Path().apply {
                z.corners.forEachIndexed { i, c -> Offset(s.x + c.x * s.zoom, s.y + c.y * s.zoom).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }
                close()
            }
            val dash = if (dashed) PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())) else null
            drawPath(path, Color.Black.copy(alpha = 0.6f), style = Stroke((wide + 1.5f).dp.toPx(), pathEffect = dash))
            drawPath(path, line, style = Stroke(wide.dp.toPx(), pathEffect = dash))
        }
        for (f in session.found) for (z in f.zones) outline(z, Color.White, 1.5f, dashed = f.id in session.now.shown)
        for (d in session.now.drawn) (d.id == session.selected).let { outline(HidingPhoto.zone(d.box), if (it) color else Color.White, if (it) 3f else 1.5f) }
        drawing?.let { outline(HidingPhoto.zone(it), color, 2f) }
    }
}

private val SMOOTH = Paint(Paint.FILTER_BITMAP_FLAG)
