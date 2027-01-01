package net.maxeo.casadoc.ui.photoedit

import net.maxeo.casadoc.photoedit.PhotoCommands.turn
import net.maxeo.casadoc.photoedit.PhotoCommands.resize
import net.maxeo.casadoc.photoedit.PhotoCommands.move
import net.maxeo.casadoc.photoedit.PhotoCommands.mirror
import net.maxeo.casadoc.photoedit.PhotoCommands.crop
import net.maxeo.casadoc.photoedit.PhotoCommands.WIDTH
import net.maxeo.casadoc.photoedit.PhotoCommands.WAY
import net.maxeo.casadoc.photoedit.PhotoCommands.LAYER
import net.maxeo.casadoc.photoedit.PhotoCommands.HEIGHT
import net.maxeo.casadoc.photoedit.PhotoCommands.BOX
import net.maxeo.casadoc.photoedit.PhotoCommands.ANGLE
import net.maxeo.casadoc.photoedit.PhotoCommands.ANCHOR
import net.maxeo.casadoc.photoedit.PhotoCommands
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.PhotoSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.photoedit.Edits
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.Picture
import net.maxeo.casadoc.photoedit.degrees
import net.maxeo.casadoc.photoedit.zoom
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.CropShape
import net.maxeo.casadoc.retouch.Geometry
import net.maxeo.casadoc.retouch.Retouch
import net.maxeo.casadoc.retouch.shaped
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.retouch.FlipShapeIcon
import net.maxeo.casadoc.ui.retouch.MirrorIcon
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt

/** Ritaglio di tutta l'immagine: vale quando si tocca «Applica». */
@Composable
internal fun CropPanel(session: PhotoSession, now: Retouch, change: (Retouch) -> Unit) {
    val p = session.project
    val g = Geometry(p.width, p.height, now)
    Hint(stringResource(R.string.photoedit_crop_detail))
    Chips(CropShape.entries, now.shape, {
        when (it) {
            CropShape.FREE -> stringResource(R.string.retouch_shape_free)
            CropShape.ORIGINAL -> stringResource(R.string.retouch_shape_original)
            CropShape.SQUARE -> "1:1"
            CropShape.FOUR_THREE -> if (now.tall) "3:4" else "4:3"
            CropShape.SIXTEEN_NINE -> if (now.tall) "9:16" else "16:9"
        }
    }) { change(now.shaped(p.width, p.height, it)) }
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        IconAction(Icons.Rotate, stringResource(R.string.retouch_turn)) {
            session.run(turn())
            change(Retouch(tall = p.width > p.height))
        }
        IconAction(MirrorIcon, stringResource(R.string.retouch_mirror)) { session.run(mirror()) }
        IconAction(FlipShapeIcon, stringResource(R.string.retouch_swap_shape), enabled = now.shape == CropShape.FOUR_THREE || now.shape == CropShape.SIXTEEN_NINE) { change(now.shaped(p.width, p.height, now.shape, !now.tall)) }
        Text(stringResource(R.string.retouch_size, g.outWidth, g.outHeight), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button({
            session.run(crop(ANGLE of now.angle.toFloat(), BOX of now.crop))
            change(Retouch(tall = g.outHeight > g.outWidth))
        }, Modifier.heightIn(min = 48.dp), enabled = !g.untouched) { Text(stringResource(R.string.photoedit_apply)) }
    }
    ValueSlider(stringResource(R.string.retouch_straighten), now.angle.toFloat(), -45f..45f, 0f, { net.maxeo.casadoc.l10n.tr(R.string.retouch_degrees, Formats.number(it.toDouble(), 1)) }, {}) { change(now.copy(angle = (it * 10).roundToInt() / 10.0)) }
}

/** Il livello scelto, anche senza trascinarlo. */
@Composable
internal fun MovePanel(session: PhotoSession) {
    val l = session.layer
    Hint(stringResource(R.string.photoedit_move_detail))
    val b = l?.let(Edits::bounds)
    if (l == null || b == null) return Hint(stringResource(R.string.photoedit_move_none))
    if (l.locked) return Hint(stringResource(R.string.photoedit_locked_detail), Icons.Lock)
    if (!Edits.shown(session.project, l.id)) return Hint(stringResource(R.string.photoedit_hidden_detail), HiddenIcon)
    val p = session.project
    val center = androidx.compose.ui.geometry.Offset(((b.left + b.right) / 2).toFloat(), ((b.top + b.bottom) / 2).toFloat())
    fun step(by: Affine) = session.run(move(LAYER of l.id, WAY of by))
    // di punti interi, così i colori restano esatti
    fun shift(x: Double, y: Double) = step(Affine.move(x.roundToInt().toDouble(), y.roundToInt().toDouble()))
    ChipRow {
        val pace = maxOf(1, maxOf(p.width, p.height) / 400).toDouble()
        IconAction(Icons.Left, stringResource(R.string.photoedit_move_left)) { shift(-pace, 0.0) }
        IconAction(Icons.Right, stringResource(R.string.photoedit_move_right)) { shift(pace, 0.0) }
        IconAction(Icons.Up, stringResource(R.string.photoedit_move_up)) { shift(0.0, -pace) }
        IconAction(Icons.Down, stringResource(R.string.photoedit_move_down)) { shift(0.0, pace) }
        IconAction(Icons.Rotate, stringResource(R.string.retouch_turn)) { step(about(center, Affine(0.0, -1.0, 0.0, 1.0, 0.0, 0.0))) }
        IconAction(MirrorIcon, stringResource(R.string.retouch_mirror)) { step(about(center, Affine(-1.0, 0.0, 0.0, 0.0, 1.0, 0.0))) }
        androidx.compose.material3.TextButton({ shift(p.width / 2.0 - center.x, p.height / 2.0 - center.y) }) { Text(stringResource(R.string.photoedit_center)) }
        androidx.compose.material3.TextButton({
            val k = maxOf(p.width / b.width, p.height / b.height)
            step(Affine.move(-center.x.toDouble(), -center.y.toDouble()).then(Affine.scale(k)).then(Affine.move(p.width / 2.0, p.height / 2.0)))
        }) { Text(stringResource(R.string.photoedit_fill)) }
    }
    val place = (l.content as? Picture)?.place ?: return
    // ogni movimento parte da com'era all'inizio del gesto
    val old = (session.base.find(l.id)?.content as? Picture)?.place ?: place
    val from = session.base.find(l.id)?.let(Edits::bounds)?.let { androidx.compose.ui.geometry.Offset(((it.left + it.right) / 2).toFloat(), ((it.top + it.bottom) / 2).toFloat()) } ?: center
    ValueSlider(stringResource(R.string.photoedit_scale), log2(place.zoom).toFloat(), -5f..3f, 0f, { net.maxeo.casadoc.l10n.tr(R.string.photoedit_percent, Formats.number((2.0.pow(it.toDouble()) * 100).roundToInt().toLong())) }, session::settle) { v ->
        session.run(move(LAYER of l.id, WAY of about(from, Affine.scale(2.0.pow(v.toDouble()) / old.zoom))), live = true)
    }
    ValueSlider(stringResource(R.string.photoedit_turn), place.degrees.toFloat(), -180f..180f, 0f, { net.maxeo.casadoc.l10n.tr(R.string.retouch_degrees, Formats.number(it.toDouble(), 1)) }, session::settle) { v ->
        session.run(move(LAYER of l.id, WAY of about(from, Affine.turn(v - old.degrees, 0.0, 0.0))), live = true)
    }
}

private val ANCHORS = listOf(R.string.photoedit_anchor_top_left, R.string.photoedit_anchor_top, R.string.photoedit_anchor_top_right, R.string.photoedit_anchor_left, R.string.photoedit_anchor_center, R.string.photoedit_anchor_right, R.string.photoedit_anchor_bottom_left, R.string.photoedit_anchor_bottom, R.string.photoedit_anchor_bottom_right)

/** Quanto è grande l'immagine: tutta ridimensionata, o solo lo spazio intorno. */
@Composable
internal fun SizePanel(session: PhotoSession) {
    val p = session.project
    var canvas by rememberSaveable { mutableStateOf(false) }
    var width by remember(p.width, p.height, canvas) { mutableStateOf(p.width.toString()) }
    var height by remember(p.width, p.height, canvas) { mutableStateOf(p.height.toString()) }
    var anchor by rememberSaveable { mutableStateOf(4) }
    Chips(listOf(false, true), canvas, { stringResource(if (it) R.string.photoedit_canvas else R.string.photoedit_resize) }) { canvas = it }
    Hint(stringResource(if (canvas) R.string.photoedit_canvas_detail else R.string.photoedit_resize_detail))
    val (w, h) = width.toIntOrNull() to height.toIntOrNull()
    val fits = w != null && h != null && PhotoCommands.fits(w, h)
    val digits = KeyboardOptions(keyboardType = KeyboardType.Number)
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        OutlinedTextField(width, { t ->
            width = t.filter(Char::isDigit).take(5)
            // le proporzioni restano: l'altro lato segue
            if (!canvas) width.toIntOrNull()?.let { height = (it.toDouble() * p.height / p.width).roundToInt().coerceAtLeast(1).toString() }
        }, Modifier.weight(1f), label = { Text(stringResource(R.string.photoedit_width)) }, singleLine = true, keyboardOptions = digits, isError = !fits)
        OutlinedTextField(height, { t ->
            height = t.filter(Char::isDigit).take(5)
            if (!canvas) height.toIntOrNull()?.let { width = (it.toDouble() * p.width / p.height).roundToInt().coerceAtLeast(1).toString() }
        }, Modifier.weight(1f), label = { Text(stringResource(R.string.photoedit_height)) }, singleLine = true, keyboardOptions = digits, isError = !fits)
    }
    if (!fits && w != null && h != null) Hint(stringResource(R.string.photoedit_size_limit, Formats.number(PhotoProject.LONGEST.toLong()), Formats.number(PhotoProject.POINTS / 1_000_000)), Icons.Warning)
    if (canvas) Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Column {
            for (y in 0..2) Row {
                for (x in 0..2) {
                    val i = y * 3 + x
                    val label = stringResource(ANCHORS[i])
                    Box(Modifier.size(48.dp).selectable(anchor == i, role = Role.RadioButton) { anchor = i }.semantics { contentDescription = label }, Alignment.Center) {
                        Box(Modifier.size(if (anchor == i) 22.dp else 10.dp).background(if (anchor == i) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape))
                    }
                }
            }
        }
        Text(stringResource(R.string.photoedit_anchor), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.End) {
        Button({
            session.run(if (canvas) PhotoCommands.canvas(WIDTH of w, HEIGHT of h, ANCHOR of anchor) else resize(WIDTH of w, HEIGHT of h))
        }, Modifier.heightIn(min = 48.dp), enabled = fits && (w != p.width || h != p.height)) { Text(stringResource(R.string.photoedit_apply)) }
    }
}
