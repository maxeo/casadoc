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
import androidx.compose.runtime.snapshotFlow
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
import net.maxeo.casadoc.DrawnBox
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

/** Un riquadro di misura comoda per quello che si vede, intorno al punto [at] della foto. */
private fun Looking.around(session: HidingPhoto, at: Offset): Box {
    val p = sheet(session)
    val a = point(p, Offset.Zero)
    val b = point(p, Offset(area.width, area.height))
    val (l, t) = a.x.coerceAtLeast(0f) to a.y.coerceAtLeast(0f)
    val (r, d) = b.x.coerceAtMost(p.width.toFloat()) to b.y.coerceAtMost(p.height.toFloat())
    val (w, h) = (r - l) / 3 to (d - t) / 8
    return Box(at.x - w / 2.0, at.y - h / 2.0, at.x + w / 2.0, at.y + h / 2.0)
}

/** La foto com'è coperta adesso. Un tocco copre o scopre un dato trovato, un dito sposta il riquadro fatto a mano da cui parte, o la foto; ne disegna uno nuovo solo
 * dopo averlo chiesto. Con due si ingrandisce. */
@Composable
internal fun HideView(session: HidingPhoto, looking: Looking, modifier: Modifier) {
    val p = remember(session) { sheet(session) }
    val density = LocalDensity.current.density
    looking.margin = 14 * density
    var drawing by remember(session) { mutableStateOf<Box?>(null) }
    var moving by remember(session) { mutableStateOf<DrawnBox?>(null) }
    // una copertura per volta: spostando in fretta si saltano i posti in mezzo
    val shown by produceState<Bitmap>(session.photo.preview, session) {
        snapshotFlow { session.zones(moving) to session.now.style }.collect { (zones, style) -> value = withContext(Dispatchers.Default) { session.photo.shown(session.photo.covering(zones, style)) } }
    }
    val touch = remember(session) {
        object : Touching {
            private var from = Offset.Zero
            private var last = Offset.Zero

            /** Il riquadro fatto a mano su cui si è posato il dito: sopra a tutti quello scelto. */
            private var held: DrawnBox? = null
            override val taps get() = true

            override fun start(at: Offset): Boolean {
                from = at
                last = at
                val q = looking.point(p, at)
                fun under(d: DrawnBox) = q.x >= d.box.left && q.x <= d.box.right && q.y >= d.box.top && q.y <= d.box.bottom
                val own = if (session.adding) emptyList() else session.now.drawn.filter(::under)
                held = own.firstOrNull { it.id == session.selected } ?: own.lastOrNull()
                return true
            }

            override fun move(at: Offset, by: Offset) {
                val (a, b) = looking.point(p, from) to looking.point(p, at)
                held?.let { h ->
                    val (dx, dy) = (b.x - a.x).toDouble() to (b.y - a.y).toDouble()
                    moving = h.copy(box = session.inside(Box(h.box.left + dx, h.box.top + dy, h.box.right + dx, h.box.bottom + dy)))
                    return
                }
                if (!session.adding) {
                    looking.zoom(p, 1f, at, at - last)
                    last = at
                    return
                }
                fun x(v: Float) = v.coerceIn(0f, p.width.toFloat()).toDouble()
                fun y(v: Float) = v.coerceIn(0f, p.height.toFloat()).toDouble()
                drawing = Box(x(minOf(a.x, b.x)), y(minOf(a.y, b.y)), x(maxOf(a.x, b.x)), y(maxOf(a.y, b.y)))
            }

            override fun end(moved: Boolean) {
                val b = drawing
                val m = moving
                drawing = null
                moving = null
                val zoom = looking.of(p).zoom
                if (moved && held != null) {
                    if (m != null && m != held) {
                        session.change(m.id, m.box)
                        session.selected = m.id
                    }
                    return
                }
                if (moved && !session.adding) return looking.rest(p)
                if (moved) {
                    // un dito che scivola appena non fa un riquadro
                    if (b != null && minOf(b.width, b.height) * zoom >= 6 * density) session.add(b)
                    return
                }
                val at = looking.point(p, from)
                if (session.adding) return session.add(looking.around(session, at))
                // i riquadri fatti a mano si scelgono, quelli trovati si accendono e si spengono; intorno a quelli piccoli vale anche vicino
                fun hit(z: Zone) = z.near(at.x, at.y, 10 * density / zoom)
                val own = session.now.drawn.lastOrNull { hit(HidingPhoto.zone(it.box)) }
                val found = if (own == null) session.found.lastOrNull { f -> f.zones.any(::hit) } else null
                session.selected = own?.id
                if (found != null) session.toggle(found.id)
            }

            override fun cancel() {
                held = null
                drawing = null
                moving = null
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
        for (d in session.now.drawn) (d.id == (moving?.id ?: session.selected)).let { outline(HidingPhoto.zone(moving?.takeIf { m -> m.id == d.id }?.box ?: d.box), if (it) color else Color.White, if (it) 3f else 1.5f) }
        drawing?.let { outline(HidingPhoto.zone(it), color, 2f) }
    }
}

private val SMOOTH = Paint(Paint.FILTER_BITMAP_FLAG)
