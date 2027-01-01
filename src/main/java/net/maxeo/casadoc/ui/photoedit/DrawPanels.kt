package net.maxeo.casadoc.ui.photoedit

import net.maxeo.casadoc.photoedit.PhotoCommands.art
import net.maxeo.casadoc.photoedit.PhotoCommands.LAYER
import net.maxeo.casadoc.photoedit.PhotoCommands.ART
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import net.maxeo.casadoc.ui.window.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.Pen
import net.maxeo.casadoc.PhotoEditor
import net.maxeo.casadoc.PhotoSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.photoedit.Align
import net.maxeo.casadoc.photoedit.ArtDraw
import net.maxeo.casadoc.photoedit.Face
import net.maxeo.casadoc.photoedit.Figure
import net.maxeo.casadoc.photoedit.FigureKind
import net.maxeo.casadoc.photoedit.Picture
import net.maxeo.casadoc.photoedit.Spot
import net.maxeo.casadoc.photoedit.Words
import net.maxeo.casadoc.photoedit.zoom
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.retouch.SwitchRow
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal val WordsIcon = Icons.stroke("Words", "M5 7V4h14v3M12 4v16M9 20h6")
internal val PencilIcon = Icons.stroke("Pencil", "M4 20l1-5L16 4l4 4L9 19zM13.500 6.500l4 4")
private val LineIcon = Icons.stroke("Line", "M4 20 20 4")
private val ArrowIcon = Icons.stroke("Arrow", "M4 20 20 4M11 4h9v9")
private val RectangleIcon = Icons.stroke("Rectangle", "M4 6h16v12H4z")
private val OvalIcon = Icons.stroke("Oval", "M21 12a9 7 0 1 1-18 0 9 7 0 1 1 18 0")
private val DropperIcon = Icons.stroke("Dropper", "M4 20l1-4 8-8 3 3-8 8zM11.500 6.500l6 6M15 9l3.500-3.500a2.100 2.100 0 0 0-3-3L12 6")

internal val Pen.icon get() = when (this) {
    Pen.BRUSH -> BrushIcon
    Pen.PENCIL -> PencilIcon
    Pen.ERASER -> EraserIcon
    Pen.LINE -> LineIcon
    Pen.ARROW -> ArrowIcon
    Pen.RECTANGLE -> RectangleIcon
    Pen.ELLIPSE -> OvalIcon
}

internal val Pen.label get() = when (this) {
    Pen.BRUSH -> R.string.photoedit_pen_brush
    Pen.PENCIL -> R.string.photoedit_pen_pencil
    Pen.ERASER -> R.string.photoedit_brush_erase
    Pen.LINE -> R.string.photoedit_pen_line
    Pen.ARROW -> R.string.photoedit_pen_arrow
    Pen.RECTANGLE -> R.string.photoedit_pick_rectangle
    Pen.ELLIPSE -> R.string.photoedit_pick_ellipse
}

private val Pen.detail get() = when (this) {
    Pen.BRUSH -> R.string.photoedit_pen_brush_detail
    Pen.PENCIL -> R.string.photoedit_pen_pencil_detail
    Pen.ERASER -> R.string.photoedit_pen_eraser_detail
    Pen.LINE, Pen.ARROW -> R.string.photoedit_pen_line_detail
    Pen.RECTANGLE, Pen.ELLIPSE -> R.string.photoedit_pen_shape_detail
}

internal val Pen.freehand get() = this == Pen.BRUSH || this == Pen.PENCIL || this == Pen.ERASER

internal val FigureKind.label get() = when (this) {
    FigureKind.LINE -> R.string.photoedit_pen_line
    FigureKind.ARROW -> R.string.photoedit_pen_arrow
    FigureKind.RECTANGLE -> R.string.photoedit_pick_rectangle
    FigureKind.ELLIPSE -> R.string.photoedit_pick_ellipse
}

/** Pennello, matita, gomma e forme. Se è scelta una forma già fatta, i comandi cambiano quella. */
@Composable
internal fun DrawPanel(editor: PhotoEditor, session: PhotoSession, zoom: Float) {
    val hand = session.hand
    val layer = session.layer
    val figure = session.artOf(layer) as? Figure
    IconChips(Pen.entries, hand.pen, { it.icon }, { it.label }) { hand.pen = it }
    Hint(stringResource(hand.pen.detail))
    if (hand.pen.freehand) {
        if (hand.pen != Pen.ERASER) ColorRow(stringResource(R.string.photoedit_color), session, hand.ink) { hand.ink = it ?: hand.ink }
        if (hand.pen == Pen.PENCIL) PartSlider(stringResource(R.string.photoedit_thickness), hand.fineness, {}, 0f, 0.12f) { hand.fineness = it } else {
            PartSlider(stringResource(R.string.photoedit_brush_size), hand.width, {}, 0f, 0.3f) { hand.width = it }
            PartSlider(stringResource(R.string.photoedit_hardness), hand.softness, {}, 0f, 0.7f) { hand.softness = it }
            PartSlider(stringResource(R.string.photoedit_opacity), hand.density, {}, 0.05f, 1f) { hand.density = it }
        }
        return
    }
    val c = layer?.content as? Picture
    if (figure == null || c?.made == null) {
        ColorRow(stringResource(R.string.photoedit_color), session, hand.ink) { hand.ink = it ?: hand.ink }
        PartSlider(stringResource(R.string.photoedit_thickness), hand.width, {}, 0f, 0.3f) { hand.width = it }
        if (hand.pen == Pen.RECTANGLE || hand.pen == Pen.ELLIPSE) ColorRow(stringResource(R.string.photoedit_fill_color), session, hand.fill, none = true) { hand.fill = it }
        return
    }
    Part(stringResource(R.string.photoedit_chosen_shape))
    session.work.zoom = zoom
    val live = { f: Figure -> session.run(art(LAYER of layer.id, ART of f), live = true); Unit }
    val step = { f: Figure -> editor.redraw(layer.id, f, zoom) }
    val done = session.work::redraw
    // lo spessore in proporzione all'immagine, qualunque sia la grandezza a cui la si guarda
    val short = minOf(session.project.width, session.project.height).toFloat()
    val scale = ArtDraw.way(c).zoom.toFloat()
    ColorRow(stringResource(R.string.photoedit_color), session, figure.color) { step(figure.copy(color = it ?: figure.color)) }
    PartSlider(stringResource(R.string.photoedit_thickness), sqrt(figure.thick * scale / short / 0.12f).coerceIn(0f, 1f), done, if (figure.open || figure.fill == null) 0.05f else 0f, 0.25f) { live(figure.copy(thick = it * it * 0.12f * short / scale)) }
    if (!figure.open) ColorRow(stringResource(R.string.photoedit_fill_color), session, figure.fill, none = figure.thick > 0) { step(figure.copy(fill = it)) }
    if (figure.kind == FigureKind.RECTANGLE) PartSlider(stringResource(R.string.photoedit_corners), figure.round, done, 0f, 0f) { live(figure.copy(round = it)) }
    SwitchRow(stringResource(R.string.photoedit_shadow), null, figure.shadow, Modifier.padding(horizontal = 20.dp)) { step(figure.copy(shadow = it)) }
    ChipRow { TextButton({ session.selected = session.project.layers.firstOrNull { it.adjustment == null }?.id }) { Text(stringResource(R.string.photoedit_new_shape)) } }
}

/** Il testo scelto, o come cominciarne uno. */
@Composable
internal fun TextPanel(editor: PhotoEditor, session: PhotoSession, zoom: Float) {
    val layer = session.layer
    val a = session.artOf(layer) as? Words
    val c = layer?.content as? Picture
    val p = session.project
    Hint(stringResource(R.string.photoedit_text_detail))
    ChipRow {
        if (a != null) Button({ session.rewriting = true }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.photoedit_text_change)) }
        OutlinedButton({ session.writing = Spot(p.width / 2.0, p.height / 2.0) }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.photoedit_text_new)) }
    }
    if (a == null || c?.made == null) return
    session.work.zoom = zoom
    val live = { w: Words -> session.run(art(LAYER of layer.id, ART of w), live = true); Unit }
    val step = { w: Words -> editor.redraw(layer.id, w, zoom) }
    val done = session.work::redraw
    ColorRow(stringResource(R.string.photoedit_color), session, a.color) { step(a.copy(color = it ?: a.color)) }
    val short = minOf(p.width, p.height).toFloat()
    val scale = ArtDraw.way(c).zoom.toFloat()
    PartSlider(stringResource(R.string.photoedit_text_size), sqrt(a.size * scale / short / 0.6f).coerceIn(0.05f, 1f), done, 0.05f, 0.37f) { live(a.copy(size = it * it * 0.6f * short / scale)) }
    ChipRow {
        for (f in Face.entries) FilterChip(f == a.face, { step(a.copy(face = f)) }, { Text(stringResource(f.label), fontFamily = FontFamily(ArtDraw.typeface(f, false, false))) }, Modifier.heightIn(min = 48.dp))
    }
    ChipRow {
        FilterChip(a.bold, { step(a.copy(bold = !a.bold)) }, { Text(stringResource(R.string.photoedit_text_bold)) }, Modifier.heightIn(min = 48.dp))
        FilterChip(a.italic, { step(a.copy(italic = !a.italic)) }, { Text(stringResource(R.string.photoedit_text_italic)) }, Modifier.heightIn(min = 48.dp))
    }
    if ('\n' in a.text) {
        Chips(Align.entries, a.align, { stringResource(when (it) { Align.START -> R.string.photoedit_align_start; Align.CENTER -> R.string.photoedit_align_center; Align.END -> R.string.photoedit_align_end }) }) { step(a.copy(align = it)) }
        ValueSlider(stringResource(R.string.photoedit_line_spacing), a.spacing, 0.7f..2f, 1.1f, { Formats.number(it.toDouble(), 2) }, done) { live(a.copy(spacing = (it * 100).roundToInt() / 100f)) }
    }
    PartSlider(stringResource(R.string.photoedit_outline), a.outline, done, 0f, 0f) { live(a.copy(outline = it)) }
    if (a.outline > 0) ColorRow(stringResource(R.string.photoedit_outline_color), session, a.outlineColor) { step(a.copy(outlineColor = it ?: 0)) }
    ColorRow(stringResource(R.string.photoedit_text_back), session, a.back, none = true) { step(a.copy(back = it)) }
    SwitchRow(stringResource(R.string.photoedit_shadow), null, a.shadow, Modifier.padding(horizontal = 20.dp)) { step(a.copy(shadow = it)) }
}

private val Face.label get() = when (this) {
    Face.PLAIN -> R.string.photoedit_face_plain
    Face.LIGHT -> R.string.photoedit_face_light
    Face.NARROW -> R.string.photoedit_face_narrow
    Face.HEAVY -> R.string.photoedit_face_heavy
    Face.SERIF -> R.string.photoedit_face_serif
    Face.MONO -> R.string.photoedit_face_mono
    Face.HAND -> R.string.photoedit_face_hand
    Face.CURSIVE -> R.string.photoedit_face_cursive
    Face.CAPITALS -> R.string.photoedit_face_capitals
}

/** Dove si scrive un testo nuovo, o si cambia quello scelto. */
@Composable
internal fun WordsDialog(editor: PhotoEditor, session: PhotoSession, zoom: Float) {
    val at = session.writing
    val old = if (at == null) session.artOf(session.layer) as? Words ?: return else null
    var text by rememberSaveable { mutableStateOf(old?.text.orEmpty()) }
    val focus = remember { FocusRequester() }
    val close = {
        session.writing = null
        session.rewriting = false
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    AlertDialog(close, title = { Text(stringResource(if (old == null) R.string.photoedit_text_new else R.string.photoedit_text_change), style = MaterialTheme.typography.headlineSmall) }, text = {
        OutlinedTextField(text, { text = it.take(2000) }, Modifier.fillMaxWidth().focusRequester(focus), label = { Text(stringResource(R.string.photoedit_text)) }, minLines = 2, maxLines = 6)
    }, confirmButton = {
        TextButton({
            val p = session.project
            if (old != null) session.selected?.let { editor.redraw(it, old.copy(text = text.trimEnd()), zoom) }
            else {
                val short = minOf(p.width, p.height)
                editor.place(Words(text.trimEnd(), short * 0.08f, session.hand.ink), Affine.move(at!!.x, at.y), text.trim().lineSequence().first().take(30), zoom)
            }
            close()
        }, enabled = text.isNotBlank()) { Text(stringResource(R.string.common_done)) }
    }, dismissButton = { TextButton(close) { Text(stringResource(R.string.common_cancel)) } })
}

private val SWATCHES = listOf(
    0xffffff to R.string.photoedit_color_white, 0x000000 to R.string.photoedit_color_black, 0x8e8e93 to R.string.photoedit_color_gray, 0xff3b30 to R.string.photoedit_red, 0xff9500 to R.string.photoedit_color_orange, 0xffcc00 to R.string.photoedit_color_yellow,
    0x34c759 to R.string.photoedit_green, 0x00c7be to R.string.photoedit_color_teal, 0x007aff to R.string.photoedit_blue, 0xaf52de to R.string.photoedit_color_purple, 0xff2d92 to R.string.photoedit_color_pink, 0x8b5a2b to R.string.photoedit_color_brown,
)

/** I colori pronti, uno a scelta e quello preso dalla foto; con [none] si può anche non averne. */
@Composable
internal fun ColorRow(title: String, session: PhotoSession, now: Int?, none: Boolean = false, onPick: (Int?) -> Unit) {
    var own by rememberSaveable { mutableStateOf(false) }
    val dropping = session.hand.dropper != null
    Part(title)
    ChipRow {
        if (none) Swatch(null, stringResource(R.string.photoedit_color_none), now == null) { onPick(null) }
        if (now != null && SWATCHES.none { it.first == now }) Swatch(now, stringResource(R.string.photoedit_color_own), true) { own = true }
        for ((c, name) in SWATCHES) Swatch(c, stringResource(name), c == now) { onPick(c) }
        OutlinedButton({ own = true }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.photoedit_color_other)) }
        FilterChip(dropping, { session.hand.dropper = if (dropping) null else { c -> onPick(c) } }, { Text(stringResource(R.string.photoedit_dropper)) }, Modifier.heightIn(min = 48.dp), leadingIcon = { Icon(DropperIcon, null) })
    }
    if (dropping) Hint(stringResource(R.string.photoedit_dropper_detail), DropperIcon)
    if (own) ColorDialog(now ?: 0xff3b30, { own = false }) {
        own = false
        onPick(it)
    }
}

@Composable
internal fun Swatch(color: Int?, name: String, on: Boolean, onClick: () -> Unit) = Box(Modifier.size(48.dp).clip(CircleShape).selectable(on, role = Role.RadioButton, onClick = onClick).semantics { contentDescription = name }, Alignment.Center) {
    val c = if (color == null) Color.Transparent else Color(color or (255 shl 24))
    Box(Modifier.size(34.dp).background(c, CircleShape).border(1.5.dp, MaterialTheme.colorScheme.outline, CircleShape), Alignment.Center) {
        if (on) Icon(Icons.Check, null, tint = if (color != null && c.luminance() > 0.5f) Color.Black else Color.White) else if (color == null) Icon(Icons.Close, null, tint = MaterialTheme.colorScheme.onSurface)
    }
}

/** Un colore qualunque: tinta, saturazione e luce. */
@Composable
internal fun ColorDialog(start: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val first = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(start or (255 shl 24), it) } }
    var hue by rememberSaveable { mutableStateOf(first[0]) }
    var saturation by rememberSaveable { mutableStateOf(first[1]) }
    var value by rememberSaveable { mutableStateOf(first[2]) }
    val color = android.graphics.Color.HSVToColor(floatArrayOf(hue, saturation, value))
    AlertDialog(onDismiss, title = { Text(stringResource(R.string.photoedit_color_own), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(4.dp)) {
            Row(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Box(Modifier.size(56.dp).background(Color(color), MaterialTheme.shapes.medium).border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.medium))
                Text("#%06X".format(color and 0xffffff), style = MaterialTheme.typography.bodyLarge)
            }
            ValueSlider(stringResource(R.string.photoedit_hue_value), hue, 0f..360f, 0f, { tr(R.string.retouch_degrees, Formats.number(it.roundToInt().toLong())) }, {}) { hue = it }
            PartSlider(stringResource(R.string.retouch_saturation), saturation, {}, 0f, 1f) { saturation = it }
            PartSlider(stringResource(R.string.retouch_light), value, {}, 0f, 1f) { value = it }
        }
    }, confirmButton = { TextButton({ onPick(color and 0xffffff) }) { Text(stringResource(R.string.common_done)) } }, dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.common_cancel)) } })
}
