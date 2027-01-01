package net.maxeo.casadoc.ui.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.SheetRow
import net.maxeo.casadoc.video.PairPoint
import net.maxeo.casadoc.video.Tracks
import net.maxeo.casadoc.video.ZoneKind
import net.maxeo.casadoc.video.ZonePoints
import net.maxeo.casadoc.video.ZoneShape
import kotlin.math.abs
import kotlin.math.min

/** In cima allo spazio delle zone nascoste, al posto della barra dell'editor. */
@Composable
internal fun ZoneBar(s: EditorSession, editing: ZoneEditing) =
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 4.dp, end = 8.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
        IconAction(Icons.Undo, stringResource(R.string.document_undo), enabled = s.history.canUndo) { editing.undo() }
        IconAction(Icons.Redo, stringResource(R.string.document_redo), enabled = s.history.canRedo) { editing.redo() }
        Text(stringResource(if (editing.keeping) R.string.keep_title else R.string.zones_title), Modifier.weight(1f).padding(horizontal = 4.dp).semantics { heading() }, textAlign = TextAlign.Center,
            // fra i pulsanti c'è poco posto: coi caratteri molto grandi il titolo cresce meno
            fontSize = 16.sp * minOf(1f, 1.3f / LocalDensity.current.fontScale), lineHeight = 1.3.em, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Button({ editing.leave() }, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 16.dp)) { Text(stringResource(R.string.pair_done)) }
    }

/** Che cosa si nasconde, o che cosa si tiene, come e da quando a quando; ogni gesto sul video ha qui il suo pulsante. [lift] porta sopra gli altri un pezzo di A. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ZonePanel(editing: ZoneEditing, playing: Boolean, lift: (String) -> Unit) =
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(4.dp)) {
        Buttons {
            if (editing.paired) for (second in listOf(false, true)) {
                val name = stringResource(R.string.over_choose, shotLetter(if (second) Tracks.SECOND else 0))
                FilterChip(editing.second == second, { editing.turn(second) }, { ShotBadge(if (second) Tracks.SECOND else 0) }, Modifier.heightIn(min = 48.dp).semantics { contentDescription = name })
            }
            Act(Icons.Left, stringResource(R.string.zones_before)) { editing.step(false) }
            Act(Icons.Right, stringResource(R.string.zones_after)) { editing.step(true) }
        }
        val drawing = editing.drawing
        val current = editing.current
        val zones = editing.zones
        // la parte da tenere è una sola
        if (zones.isNotEmpty() && !editing.redrawing && !editing.keeping) Buttons(Modifier.selectableGroup()) {
            zones.forEachIndexed { i, z -> FilterChip(drawing == null && z.id == current?.id, {
                editing.stopDrawing()
                editing.select(z)
            }, { Text(stringResource(R.string.zones_one, i + 1)) }, Modifier.heightIn(min = 48.dp)) }
            FilterChip(drawing != null, { editing.draw(ZoneShape.OVAL) }, { Text(stringResource(R.string.common_add)) }, Modifier.heightIn(min = 48.dp), leadingIcon = { Icon(Icons.Add, null, Modifier.size(18.dp)) })
        }
        if (drawing != null) {
            // ridisegnando la forma resta del suo genere
            if (!editing.redrawing) Buttons(Modifier.selectableGroup()) {
                for ((shape, name) in SHAPES) FilterChip(drawing == shape, { editing.draw(shape) }, { Text(stringResource(name)) }, Modifier.heightIn(min = 48.dp))
            }
            Say(stringResource(drawHint(editing, drawing)))
            Buttons {
                Act(null, stringResource(R.string.zones_center), !playing) { editing.center() }
                if (zones.isNotEmpty()) OutlinedButton(editing::stopDrawing, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.common_cancel)) }
            }
            return@Column
        }
        val z = current ?: return@Column
        if (editing.keeping) KeepRows(editing, playing, lift)
        else Segments(KINDS.map { stringResource(it.second) }, KINDS.indexOfFirst { it.first == z.kind }) { editing.change(KINDS[it].first) }
        val here = editing.shown(z) != null
        val name = stringResource(R.string.webedit_video_span)
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp).selectableGroup().semantics { contentDescription = name }, Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Text(name, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            for ((spot, label) in listOf(false to R.string.zones_apply_all, true to R.string.zones_apply_here))
                FilterChip(editing.here == spot, { editing.here = spot }, { Text(stringResource(label)) }, Modifier.heightIn(min = 48.dp).semantics { role = Role.RadioButton })
        }
        Say(stringResource(if (!here && !editing.keeping) R.string.zones_outside else if (!editing.here) R.string.zones_apply_hint else if (editing.keeping) R.string.keep_follow else R.string.zones_follow))
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp), Arrangement.Center) {
            for ((icon, name, run) in listOf<Triple<ImageVector, Int, () -> Unit>>(
                Triple(Icons.Left, R.string.pair_left) { editing.nudge(-STEP, 0f) }, Triple(Icons.Right, R.string.pair_right) { editing.nudge(STEP, 0f) },
                Triple(Icons.Up, R.string.pair_up) { editing.nudge(0f, -STEP) }, Triple(Icons.Down, R.string.pair_down) { editing.nudge(0f, STEP) },
                Triple(Icons.Minus, R.string.collage_smaller) { editing.nudge(0f, 0f, 1 / GROW) }, Triple(Icons.Add, R.string.collage_bigger) { editing.nudge(0f, 0f, GROW) },
                Triple(TurnLeftIcon, R.string.zones_turn_left) { editing.nudge(0f, 0f, turn = -TURN) }, Triple(Icons.Rotate, R.string.zones_turn_right) { editing.nudge(0f, 0f, turn = TURN) },
            )) IconAction(icon, stringResource(name), enabled = here && !playing, onClick = run)
        }
        val before = editing.key(false)
        val after = editing.key(true)
        if (before != null || after != null) Buttons {
            Act(PrevIcon, stringResource(R.string.zones_key_before), before != null) { before?.let(editing::jump) }
            Act(NextIcon, stringResource(R.string.zones_key_after), after != null) { after?.let(editing::jump) }
        }
        val piece = editing.piece ?: return@Column
        val whole = z.start <= piece.start && z.end >= piece.end
        if (!editing.keeping) {
            Say(if (whole) stringResource(R.string.zones_span_whole) else stringResource(R.string.zones_span, clock(maxOf(0, z.start - piece.start)), clock(min(piece.length, z.end - piece.start))))
            Buttons {
                Act(null, stringResource(R.string.zones_from), !playing) { editing.bound(false) }
                Act(null, stringResource(R.string.zones_to), !playing) { editing.bound(true) }
                Act(null, stringResource(R.string.pair_whole), !whole) { editing.whole() }
            }
        }
        if (z.keys.size > 1 && z.keys.any { it.at == editing.frame }) SheetRow(Icons.Undo, stringResource(R.string.zones_key_remove)) { editing.removeKey() }
        if (here) SheetRow(Icons.Edit, stringResource(R.string.zones_redraw), stringResource(R.string.zones_redraw_detail)) { editing.draw(z.shape, again = true) }
        SheetRow(Icons.Trash, stringResource(if (editing.keeping) R.string.keep_remove else R.string.zones_remove)) { editing.remove() }
    }

private fun drawHint(editing: ZoneEditing, drawing: ZoneShape) =
    if (drawing == ZoneShape.FREE) if (editing.keeping) R.string.keep_draw_free else R.string.zones_draw_free
    else if (editing.keeping) R.string.keep_draw else R.string.zones_draw

@Composable
private fun Say(text: String) = Text(text, Modifier.padding(horizontal = 16.dp, vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Buttons(modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    FlowRow(modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(4.dp)) { content() }

@Composable
private fun Act(icon: ImageVector?, label: String, enabled: Boolean = true, onClick: () -> Unit) =
    FilledTonalButton(onClick, Modifier.heightIn(min = 48.dp), enabled, contentPadding = PaddingValues(horizontal = 12.dp)) {
        if (icon != null) Icon(icon, null, Modifier.padding(end = 6.dp).size(18.dp))
        Text(label)
    }

/**
 * La zona sotto le dita: un dito la sposta, due la ingrandiscono e la girano, un tocco ne sceglie un'altra. Disegnandone una nuova si passa intorno a quello che si vuole nascondere, o
 * si va da un angolo all'altro. In trasparenza c'è dov'è nelle correzioni vicine.
 */
@Composable
internal fun ZoneTouches(editing: ZoneEditing, aspect: Float) {
    var line by remember { mutableStateOf(emptyList<PairPoint>()) }
    DisposableEffect(editing) { onDispose { editing.settle(commit = false) } }
    val drawing = editing.drawing
    val hint = stringResource(if (drawing != null) drawHint(editing, drawing) else if (editing.keeping) R.string.keep_title else R.string.zones_share_title)
    Canvas(Modifier.fillMaxSize().clipToBounds().semantics { contentDescription = hint }.pointerInput(editing, drawing, aspect) {
        fun point(at: Offset) = PairPoint(at.x / size.width, at.y / size.height)
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            var done = false
            try {
                if (drawing != null) {
                    line = listOf(point(down.position))
                    var fingers = 1
                    while (true) {
                        val event = awaitPointerEvent()
                        fingers = maxOf(fingers, event.changes.count { it.pressed })
                        val c = event.changes.firstOrNull { it.id == down.id } ?: break
                        // consumato non direbbe più di essersi spostato
                        val moved = c.positionChanged()
                        c.consume()
                        // con due dita non si disegna
                        if (fingers > 1) line = emptyList()
                        if (!c.pressed) break
                        if (fingers == 1 && moved) line = line + point(c.position).let { PairPoint(it.x.coerceIn(0f, 1f), it.y.coerceIn(0f, 1f)) }
                    }
                    if (line.size > 1) editing.drawn(line)
                } else {
                    val under = editing.zones.lastOrNull { z -> editing.shown(z)?.let { ZonePoints.distance(it.outline(aspect).map { p -> PairPoint(p.x * aspect, p.y) }, down.position.x / size.width * aspect, down.position.y / size.height) < REACH.dp.toPx() / size.height } == true }
                    // se se ne tocca un'altra si lavora su quella; fuori da tutte su quella scelta, così il dito non la copre
                    if (under != null && editing.current?.let { z -> z.id != under.id } != false) editing.select(under)
                    var moved = false
                    var way = Offset.Zero
                    while (true) {
                        val event = awaitPointerEvent()
                        val pan = event.calculatePan()
                        way += pan
                        val two = event.changes.count { it.pressed && it.previousPressed } > 1
                        if (!moved && (two || way.getDistance() > viewConfiguration.touchSlop)) moved = true
                        if (moved && event.changes.any { it.positionChanged() }) {
                            val middle = event.calculateCentroid(useCurrent = false).takeIf { two && it != Offset.Unspecified }
                            editing.move(pan.x / size.width, pan.y / size.height, if (two) event.calculateZoom() else 1f, if (two) event.calculateRotation() else 0f, middle?.let(::point))
                        }
                        event.changes.forEach { it.consume() }
                        if (event.changes.none { it.pressed }) break
                    }
                }
                done = true
            } finally {
                line = emptyList()
                editing.settle(commit = done)
            }
        }
    }) {
        val z = editing.current
        if (drawing == null) for (one in editing.zones) {
            val now = editing.shown(one)
            if (one.id != z?.id) now?.let { outline(it.outline(aspect), 1.5f, .8f) }
            else {
                for (near in listOf(editing.key(false), editing.key(true))) if (near != null) outline(one.at(near.at).outline(aspect), 1.5f, .4f, dashed = true)
                now?.let { outline(it.outline(aspect), 2.5f, 1f) }
            }
        }
        if (line.size > 1) sketch(line, drawing)
    }
}

private fun DrawScope.outline(points: List<PairPoint>, width: Float, alpha: Float, dashed: Boolean = false) = stroke(Path().apply {
    points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x * size.width, p.y * size.height) else lineTo(p.x * size.width, p.y * size.height) }
    close()
}, width, alpha, dashed)

/** Quello che si sta disegnando. */
private fun DrawScope.sketch(line: List<PairPoint>, shape: ZoneShape?) {
    val (a, b) = line.first() to line.last()
    val box = Rect(min(a.x, b.x) * size.width, min(a.y, b.y) * size.height, maxOf(a.x, b.x) * size.width, maxOf(a.y, b.y) * size.height)
    stroke(Path().apply {
        when (shape) {
            ZoneShape.OVAL -> addOval(box)
            ZoneShape.RECTANGLE -> addRect(box)
            else -> line.forEachIndexed { i, p -> if (i == 0) moveTo(p.x * size.width, p.y * size.height) else lineTo(p.x * size.width, p.y * size.height) }
        }
    }, 2.5f, 1f, false)
}

/** Bianco col bordo scuro, così si vede su tutto. */
private fun DrawScope.stroke(path: Path, width: Float, alpha: Float, dashed: Boolean) {
    val dash = if (dashed) PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 6.dp.toPx())) else null
    drawPath(path, Color.Black, alpha * .7f, Stroke((width + 2).dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dash))
    drawPath(path, Color.White, alpha, Stroke(width.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dash))
}

private val SHAPES = listOf(ZoneShape.OVAL to R.string.zones_oval, ZoneShape.RECTANGLE to R.string.zones_rectangle, ZoneShape.FREE to R.string.zones_free)
private val KINDS = listOf(ZoneKind.BLUR to R.string.hide_blur, ZoneKind.PIXELS to R.string.hide_pixels, ZoneKind.COVER to R.string.hide_solid)

/** Di quanto si sposta, cresce e gira la zona a ogni tocco dei pulsanti. */
private const val STEP = .01f
private const val GROW = 1.05f
private const val TURN = 5f

/** Quanto lontano dal bordo si può toccare una zona, in dp. */
private const val REACH = 16

internal val ZoneIcon = Icons.stroke("Zone", "M3 8V5q0-2 2-2h3M16 3h3q2 0 2 2v3M21 16v3q0 2-2 2h-3M8 21H5q-2 0-2-2v-3M16 12a4 4 0 1 1-8 0 4 4 0 1 1 8 0")
private val TurnLeftIcon = Icons.stroke("TurnLeft", "M4 4v5h5M4 9a8.500 8.500 0 1 1-.5 5")
