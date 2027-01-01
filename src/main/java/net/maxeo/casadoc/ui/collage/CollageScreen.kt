package net.maxeo.casadoc.ui.collage

import net.maxeo.casadoc.ui.WrappingBar
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.CollageSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.collage.Collage
import net.maxeo.casadoc.collage.CollageShape
import net.maxeo.casadoc.collage.Framing
import net.maxeo.casadoc.collage.Slot
import net.maxeo.casadoc.ui.CasadocTheme
import net.maxeo.casadoc.ui.ConfirmDialog
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LightSystemIcons
import net.maxeo.casadoc.ui.edit.TopBackHandler
import net.maxeo.casadoc.ui.retouch.SavingDialog
import kotlin.math.roundToInt

/** Il collage: sopra le foto nei loro riquadri, sotto (o di fianco) le scelte. Come l'editor di foto, sul nero. */
@Composable
internal fun CollageScreen(model: AppViewModel, session: CollageSession) = CasadocTheme(dark = true) {
    val making = model.collage
    var leaving by rememberSaveable { mutableStateOf(false) }
    val leave = { if (session.canUndo) leaving = true else making.close() }
    LightSystemIcons(true)
    TopBackHandler(model) { if (!making.busy) { if (session.selected >= 0) session.selected = -1 else leave() } }

    Surface(Modifier.fillMaxSize(), color = Color.Black) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            WrappingBar(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 4.dp, end = 8.dp), {
                IconAction(Icons.Back, stringResource(R.string.common_close), onClick = leave)
                Text(stringResource(R.string.collage_title), Modifier.weight(1f).padding(horizontal = 4.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }) {
                IconAction(Icons.Undo, stringResource(R.string.document_undo), enabled = session.canUndo && !making.busy, onClick = session::undo)
                IconAction(Icons.Redo, stringResource(R.string.document_redo), enabled = session.canRedo && !making.busy, onClick = session::redo)
                Button(making::save, Modifier.heightIn(min = 48.dp), enabled = !making.busy) { Text(stringResource(R.string.common_save), maxLines = 1) }
            }
            BoxWithConstraints(Modifier.weight(1f)) {
                // di traverso, o su un tablet, le scelte stanno di fianco
                val wide = maxWidth > maxHeight * 1.1f || maxWidth >= 840.dp
                val panel: @Composable (Modifier) -> Unit = { m ->
                    Surface(m, color = MaterialTheme.colorScheme.surfaceContainer) { Panel(model, session) }
                }
                if (wide) Row(Modifier.fillMaxSize()) {
                    Picture(session, Modifier.weight(1f).fillMaxHeight())
                    panel(Modifier.width(360.dp.coerceAtMost(this@BoxWithConstraints.maxWidth / 2)).fillMaxHeight())
                } else Column(Modifier.fillMaxSize()) {
                    Picture(session, Modifier.weight(1f).fillMaxWidth())
                    panel(Modifier.fillMaxWidth().heightIn(max = this@BoxWithConstraints.maxHeight * 0.5f))
                }
            }
        }
    }
    if (leaving) ConfirmDialog(stringResource(R.string.collage_leave), stringResource(R.string.collage_leave_text), stringResource(R.string.collage_leave_action), true, { leaving = false }) { making.close() }
    if (making.saving) SavingDialog(model.jobs, stringResource(R.string.retouch_saving_photo), null)
}

/** Il collage com'è: col dito si sposta una foto e con due si ingrandisce. */
@Composable
private fun Picture(session: CollageSession, modifier: Modifier) {
    val look = session.look
    val (width, height) = look.shape.size(Collage.SIDE)
    val cells = remember(session, look.layout, look.shape, look.gap) { look.cells(width, height) }
    val images = remember(session) { session.photos.map { it.preview.asImageBitmap() } }
    val accent = MaterialTheme.colorScheme.primary
    BoxWithConstraints(modifier.padding(12.dp), Alignment.Center) {
        val density = LocalDensity.current
        val scale = with(density) { minOf(maxWidth.toPx() / width, maxHeight.toPx() / height) }
        val (w, h) = with(density) { (width * scale).toDp() to (height * scale).toDp() }
        Box(Modifier.size(w, h)) {
            Canvas(Modifier.fillMaxSize().pointerInput(session, scale, look.shape) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val at = down.position / scale
                    // durante il gesto lo schema non cambia
                    val now = session.look.cells(width, height)
                    val i = now.indexOfFirst { at.x >= it.left && at.x < it.left + it.width && at.y >= it.top && at.y < it.top + it.height }
                    if (i < 0) {
                        session.selected = -1
                        return@awaitEachGesture
                    }
                    val photo = session.photos[i]
                    var moved = false
                    var far = Offset.Zero
                    do {
                        val event = awaitPointerEvent()
                        val (pan, zoom) = event.calculatePan() to event.calculateZoom()
                        far += pan
                        if (!moved && (far.getDistance() > viewConfiguration.touchSlop || event.changes.size > 1 && zoom != 1f)) moved = true
                        if (moved) {
                            session.selected = i
                            val f = session.look.framings[i].zoomed(zoom)
                            session.live(session.look.framed(i, Collage.dragged(photo.width, photo.height, now[i], f, pan.x / scale.toDouble(), pan.y / scale.toDouble())))
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                    if (moved) session.settle() else session.selected = i
                }
            }) {
                drawRect(Color(0xff000000L or look.color.toLong()))
                cells.forEachIndexed { i, c ->
                    val photo = session.photos[i]
                    val seen = Collage.view(photo.width, photo.height, c, look.framings[i])
                    val small = images[i]
                    val (sx, sy) = small.width.toDouble() / photo.width to small.height.toDouble() / photo.height
                    val at = Offset(c.left * scale, c.top * scale)
                    val size = Size(c.width * scale, c.height * scale)
                    val radius = Collage.radius(look.corners, width, height, c) * scale
                    val shape = Path().apply { addRoundRect(RoundRect(at.x, at.y, at.x + size.width, at.y + size.height, CornerRadius(radius))) }
                    clipPath(shape) {
                        val left = (seen.left * sx).roundToInt().coerceIn(0, small.width - 1)
                        val top = (seen.top * sy).roundToInt().coerceIn(0, small.height - 1)
                        drawImage(
                            small, IntOffset(left, top), IntSize((seen.width * sx).roundToInt().coerceIn(1, small.width - left), (seen.height * sy).roundToInt().coerceIn(1, small.height - top)),
                            IntOffset(at.x.roundToInt(), at.y.roundToInt()), IntSize(size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1)),
                        )
                    }
                    if (i == session.selected) {
                        drawPath(shape, Color.Black, style = Stroke(6.dp.toPx()))
                        drawPath(shape, accent, style = Stroke(3.dp.toPx()))
                    }
                }
            }
            // per chi non vede: ogni riquadro si può scegliere come un pulsante
            cells.forEachIndexed { i, c ->
                val label = stringResource(R.string.collage_photo_of, i + 1, cells.size, session.photos[i].name)
                with(density) {
                    Box(Modifier.offset((c.left * scale).toDp(), (c.top * scale).toDp()).size((c.width * scale).toDp(), (c.height * scale).toDp()).semantics {
                        contentDescription = label
                        selected = i == session.selected
                        onClick { session.selected = i; true }
                    })
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Panel(model: AppViewModel, session: CollageSession) {
    val look = session.look
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
        val i = session.selected
        if (i in session.photos.indices) Chosen(session, i)
        else Text(stringResource(R.string.collage_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

        Title(R.string.collage_layout)
        val layouts = Collage.layouts(session.photos.size)
        FlowRow(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
            layouts.forEachIndexed { n, slots ->
                Thumbnail(slots, stringResource(R.string.collage_layout_of, n + 1, layouts.size), n == look.layout) { session.step(look.copy(layout = n)) }
            }
        }

        Title(R.string.collage_shape)
        FlowRow(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(8.dp)) {
            for (shape in CollageShape.entries) FilterChip(shape == look.shape, { session.step(look.copy(shape = shape)) }, {
                Text(stringResource(when (shape) { CollageShape.SQUARE -> R.string.collage_square; CollageShape.PORTRAIT -> R.string.collage_portrait; CollageShape.LANDSCAPE -> R.string.collage_landscape }))
            }, Modifier.heightIn(min = 48.dp))
        }

        Amount(R.string.collage_gap, look.gap / Collage.GAP, { session.live(look.copy(gap = it * Collage.GAP)) }, session::settle)
        Amount(R.string.collage_corners, look.corners, { session.live(look.copy(corners = it)) }, session::settle)

        Title(R.string.collage_color)
        FlowRow(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(4.dp), Arrangement.spacedBy(4.dp)) {
            for ((color, name) in COLORS) {
                val label = stringResource(name)
                val chosen = color == look.color
                Box(Modifier.size(48.dp).selectable(chosen, role = Role.RadioButton) { session.step(look.copy(color = color)) }.semantics { contentDescription = label }, Alignment.Center) {
                    Box(Modifier.size(36.dp).clip(CircleShape).background(Color(0xff000000L or color.toLong()))
                        .border(if (chosen) 3.dp else 1.dp, if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape))
                }
            }
        }
        OutlinedButton(model.collage::edit, Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(top = 4.dp), enabled = !model.collage.busy) { Text(stringResource(R.string.collage_edit)) }
    }
}

/** I comandi della foto scelta: tutto quello che si fa col dito si fa anche da qui. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chosen(session: CollageSession, i: Int) {
    val look = session.look
    val photo = session.photos[i]
    val (width, height) = look.shape.size(Collage.SIDE)
    val cell = look.cells(width, height)[i]
    val now = look.framings[i]
    Text(stringResource(R.string.collage_photo_of, i + 1, session.photos.size, photo.name), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
    // un passo è un decimo del riquadro
    fun moved(x: Int, y: Int) = Collage.dragged(photo.width, photo.height, cell, now, x * cell.width * 0.1, y * cell.height * 0.1)
    @Composable
    fun act(icon: androidx.compose.ui.graphics.vector.ImageVector, label: Int, next: Framing) = IconAction(icon, stringResource(label), enabled = next != now) { session.frame(i, next) }
    FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
        act(Icons.Minus, R.string.collage_smaller, now.zoomed(1 / 1.2f))
        act(Icons.Add, R.string.collage_bigger, now.zoomed(1.2f))
        act(Icons.Left, R.string.collage_left, moved(-1, 0))
        act(Icons.Right, R.string.collage_right, moved(1, 0))
        act(Icons.Up, R.string.collage_up, moved(0, -1))
        act(Icons.Down, R.string.collage_down, moved(0, 1))
    }
}

@Composable
private fun Title(text: Int) = Text(stringResource(text), Modifier.padding(top = 4.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall)

@Composable
private fun Amount(name: Int, value: Float, onChange: (Float) -> Unit, onDone: () -> Unit) {
    val label = stringResource(name)
    Title(name)
    Slider(value, onChange, Modifier.fillMaxWidth().semantics { contentDescription = label }, onValueChangeFinished = onDone)
}

/** Uno schema in piccolo. */
@Composable
private fun Thumbnail(slots: List<Slot>, label: String, chosen: Boolean, onClick: () -> Unit) {
    val color = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Box(Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)).selectable(chosen, role = Role.RadioButton, onClick = onClick)
        .border(if (chosen) 2.dp else 1.dp, if (chosen) color else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp)).semantics { contentDescription = label }, Alignment.Center) {
        Canvas(Modifier.size(36.dp)) {
            val gap = 2.dp.toPx()
            for (s in slots) drawRect(color, Offset(s.left.toFloat() * size.width + gap / 2, s.top.toFloat() * size.height + gap / 2),
                Size((s.right - s.left).toFloat() * size.width - gap, (s.bottom - s.top).toFloat() * size.height - gap))
        }
    }
}

private val COLORS = listOf(
    0xffffff to R.string.collage_white, 0x000000 to R.string.collage_black, 0x808080 to R.string.collage_grey, 0xf1e7d6 to R.string.collage_sand,
    0xbcd9f2 to R.string.collage_blue, 0xf6c9d4 to R.string.collage_pink, 0xc6e3c3 to R.string.collage_green,
)
