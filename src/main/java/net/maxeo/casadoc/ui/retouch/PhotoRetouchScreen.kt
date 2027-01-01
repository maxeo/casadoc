package net.maxeo.casadoc.ui.retouch

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import net.maxeo.casadoc.ui.window.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.PhotoEditing
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.retouch.CropShape
import net.maxeo.casadoc.retouch.Geometry
import net.maxeo.casadoc.retouch.Look
import net.maxeo.casadoc.retouch.LookPreview
import net.maxeo.casadoc.retouch.Mood
import net.maxeo.casadoc.retouch.flipped
import net.maxeo.casadoc.retouch.shaped
import net.maxeo.casadoc.retouch.turned
import net.maxeo.casadoc.ui.CasadocTheme
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LightSystemIcons
import net.maxeo.casadoc.ui.edit.TopBackHandler
import net.maxeo.casadoc.ui.hide.HideChip
import net.maxeo.casadoc.ui.photoedit.CutoutIcon
import net.maxeo.casadoc.ui.photoedit.FilterIcon
import net.maxeo.casadoc.ui.photoedit.HealIcon
import net.maxeo.casadoc.ui.photoedit.HealView
import net.maxeo.casadoc.ui.photoedit.Hint
import net.maxeo.casadoc.ui.photoedit.ImproveIcon
import net.maxeo.casadoc.ui.photoedit.LayersIcon
import net.maxeo.casadoc.ui.photoedit.PartSlider
import kotlin.math.abs
import kotlin.math.roundToInt
import net.maxeo.casadoc.ui.photoedit.Sample
import net.maxeo.casadoc.ui.photoedit.SampleRow
import net.maxeo.casadoc.photoedit.label

/** Le parti del ritocco. */
private enum class Part { CROP, FILTERS, COLORS, HEAL }

/** Il ritocco di una foto: ritaglio, colori e macchie. Come nel visore, sul nero e coi colori del tema scuro. */
@Composable
internal fun PhotoRetouchScreen(model: AppViewModel, editing: PhotoEditing) = CasadocTheme(dark = true) {
    val photo = editing.photo
    val now = editing.now
    val g = Geometry(photo.width, photo.height, now)
    var part by rememberSaveable { mutableStateOf(Part.CROP) }
    var brush by rememberSaveable { mutableStateOf(0.3f) }
    var original by remember { mutableStateOf(false) }
    var leaving by rememberSaveable { mutableStateOf(false) }
    var asking by rememberSaveable { mutableStateOf(false) }
    val saving = model.retouching.saving
    val leave = { if (g.untouched) model.retouching.close() else leaving = true }
    LightSystemIcons()
    TopBackHandler(model) { if (!saving) leave() }

    var colored by remember(editing) { mutableStateOf(photo.preview) }
    LaunchedEffect(editing) {
        // mentre si trascina si rifà solo per l'ultimo valore
        snapshotFlow { editing.now.look to editing.now.healed }.conflate().collect { (look, _) -> colored = withContext(Dispatchers.Default) { editing.colors(editing.now).make(look) } }
    }

    Surface(Modifier.fillMaxSize(), color = Color.Black) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            RetouchTop(stringResource(R.string.retouch_photo), !g.untouched && !saving && editing.waiting.isEmpty(), leave, { asking = true }) {
                IconAction(Icons.Undo, stringResource(R.string.document_undo), enabled = editing.steps.canUndo, onClick = editing::undo)
                IconAction(Icons.Redo, stringResource(R.string.document_redo), enabled = editing.steps.canRedo, onClick = editing::redo)
            }
            BoxWithConstraints(Modifier.weight(1f)) {
                val panel: @Composable (Modifier) -> Unit = { m -> Panel(editing, g, part, { part = it }, brush, { brush = it }, { model.photoEditor.open(editing, cutout = true) }, { model.hiding.open(editing) }, { model.improving.retouch(editing) }, m) }
                val view: @Composable (Modifier) -> Unit = { m ->
                    Column(m) {
                        if (part == Part.HEAL) HealView(editing, g, if (original) photo.preview else colored, brush, stringResource(R.string.retouch_size, g.outWidth, g.outHeight), { original = it }, model.retouching::heal, Modifier.weight(1f).fillMaxWidth())
                        else CropView(editing, if (original) photo.preview else colored, part == Part.CROP, original, stringResource(R.string.retouch_size, g.outWidth, g.outHeight), Modifier.weight(1f).fillMaxWidth())
                        // sotto la foto, e non sopra: coprirebbero gli angoli del ritaglio
                        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), Arrangement.SpaceBetween) {
                            // una macchia ancora da coprire resterebbe indietro
                            AdvancedButton(editing.waiting.isEmpty(), Modifier.weight(1f, fill = false)) { model.photoEditor.open(editing) }
                            BeforeButton(original, Modifier) { original = it }
                        }
                    }
                }
                // di traverso i comandi stanno di fianco, se no alla foto non resterebbe niente
                if (maxWidth > maxHeight * 1.1f) Row(Modifier.fillMaxSize()) {
                    view(Modifier.weight(1f).fillMaxHeight())
                    panel(Modifier.width(360.dp.coerceAtMost(this@BoxWithConstraints.maxWidth / 2)).fillMaxHeight())
                } else Column(Modifier.fillMaxSize()) {
                    view(Modifier.weight(1f).fillMaxWidth())
                    panel(Modifier.fillMaxWidth().heightIn(max = this@BoxWithConstraints.maxHeight * 0.55f))
                }
            }
        }
    }
    if (asking) SaveDialog(editing, g, { asking = false }) { place ->
        asking = false
        model.retouching.savePhoto(place)
    }
    if (saving) SavingDialog(model.jobs, stringResource(R.string.retouch_saving_photo), null)
    if (leaving) LeaveDialog({ leaving = false }) { model.retouching.close() }
}

/** Finché lo si tiene premuto si vede la foto di prima; col lettore dello schermo un tocco la mostra e un altro la toglie. */
@Composable
private fun BeforeButton(on: Boolean, modifier: Modifier, onChange: (Boolean) -> Unit) {
    val label = stringResource(R.string.retouch_before)
    Row(
        modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)).heightIn(min = 48.dp)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                onClick(label) { onChange(!on); true }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown().consume()
                    onChange(true)
                    try {
                        waitForUpOrCancellation()
                    } finally {
                        onChange(false)
                    }
                }
            }.padding(horizontal = 14.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        Icon(Icons.Eye, null)
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

/** Si continua coi livelli: quello che si è fatto qui resta da cambiare. */
@Composable
private fun AdvancedButton(enabled: Boolean, modifier: Modifier, onClick: () -> Unit) = Row(
    modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)).alpha(if (enabled) 1f else 0.5f).clickable(enabled, role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 14.dp),
    Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
) {
    Icon(LayersIcon, null)
    Text(stringResource(R.string.photoedit_advanced), style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun Panel(editing: PhotoEditing, g: Geometry, part: Part, onPart: (Part) -> Unit, brush: Float, onBrush: (Float) -> Unit, onCutout: () -> Unit, onHide: () -> Unit, onImprove: () -> Unit, modifier: Modifier) = Surface(modifier, color = MaterialTheme.colorScheme.surfaceContainer) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
            FilterChip(part == Part.CROP, { onPart(Part.CROP) }, { Text(stringResource(R.string.retouch_crop)) }, Modifier.heightIn(min = 48.dp), leadingIcon = { Icon(CropIcon, null) })
            FilterChip(part == Part.FILTERS, { onPart(Part.FILTERS) }, { Text(stringResource(R.string.photoedit_filters)) }, Modifier.heightIn(min = 48.dp), leadingIcon = { Icon(FilterIcon, null) })
            FilterChip(part == Part.COLORS, { onPart(Part.COLORS) }, { Text(stringResource(R.string.retouch_colors)) }, Modifier.heightIn(min = 48.dp), leadingIcon = { Icon(ColorsIcon, null) })
            // come lo sfondo: ombre e luci stanno nell'editor avanzato
            FilterChip(false, onImprove, { Text(stringResource(R.string.improve)) }, Modifier.heightIn(min = 48.dp), enabled = editing.waiting.isEmpty(), leadingIcon = { Icon(ImproveIcon, null) })
            FilterChip(part == Part.HEAL, { onPart(Part.HEAL) }, { Text(stringResource(R.string.photoedit_quick_heal)) }, Modifier.heightIn(min = 48.dp), leadingIcon = { Icon(HealIcon, null) })
            // lo sfondo è un livello: si continua nell'editor avanzato, con quello che si è già fatto
            FilterChip(false, onCutout, { Text(stringResource(R.string.cutout_title)) }, Modifier.heightIn(min = 48.dp), enabled = editing.waiting.isEmpty(), leadingIcon = { Icon(CutoutIcon, null) })
            HideChip(editing.waiting.isEmpty(), onHide)
        }
        when (part) {
            Part.CROP -> CropPanel(editing, g)
            Part.COLORS -> ColorPanel(editing)
            Part.FILTERS -> MoodPanel(editing)
            Part.HEAL -> {
                Hint(stringResource(R.string.photoedit_brush_heal_detail))
                PartSlider(stringResource(R.string.photoedit_brush_size), brush, {}, 0f, 0.3f, onBrush)
            }
        }
    }
}

@Composable
private fun CropPanel(editing: PhotoEditing, g: Geometry) {
    val now = editing.now
    val (w, h) = editing.photo.width to editing.photo.height
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 16.dp, top = 8.dp, end = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        for (s in CropShape.entries) {
            val name = when (s) {
                CropShape.FREE -> stringResource(R.string.retouch_shape_free)
                CropShape.ORIGINAL -> stringResource(R.string.retouch_shape_original)
                CropShape.SQUARE -> "1:1"
                CropShape.FOUR_THREE -> if (now.tall) "3:4" else "4:3"
                CropShape.SIXTEEN_NINE -> if (now.tall) "9:16" else "16:9"
            }
            FilterChip(now.shape == s, { editing.step(now.shaped(w, h, s)) }, { Text(name) }, Modifier.heightIn(min = 48.dp))
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        IconAction(Icons.Rotate, stringResource(R.string.retouch_turn)) { editing.step(now.turned(w, h)) }
        IconAction(MirrorIcon, stringResource(R.string.retouch_mirror)) { editing.step(now.flipped(w, h)) }
        IconAction(FlipShapeIcon, stringResource(R.string.retouch_swap_shape), enabled = now.shape == CropShape.FOUR_THREE || now.shape == CropShape.SIXTEEN_NINE) { editing.step(now.shaped(w, h, now.shape, !now.tall)) }
        Text(stringResource(R.string.retouch_size, g.outWidth, g.outHeight), Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    val label = stringResource(R.string.retouch_straighten)
    val value = stringResource(R.string.retouch_degrees, Formats.number(now.angle, 1))
    fun to(angle: Double) = now.copy(angle = ((angle * 10).roundToInt() / 10.0).coerceIn(-45.0, 45.0).let { if (it == 0.0) 0.0 else it })
    ValueLine(label, value)
    Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconAction(Icons.Minus, stringResource(R.string.retouch_straighten_less), enabled = now.angle > -45) { editing.step(to(now.angle - 0.1)) }
        Slider(now.angle.toFloat(), { editing.live(to(if (abs(it) < 0.6f) 0.0 else it.toDouble())) }, Modifier.weight(1f).semantics {
            contentDescription = label
            stateDescription = value
        }, valueRange = -45f..45f, onValueChangeFinished = editing::settle)
        IconAction(Icons.Add, stringResource(R.string.retouch_straighten_more), enabled = now.angle < 45) { editing.step(to(now.angle + 0.1)) }
    }
}

@Composable
private fun ValueLine(label: String, value: String) = Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp)) {
    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ColorPanel(editing: PhotoEditing) {
    val look = editing.now.look
    @Composable
    fun line(label: String, value: Float, set: Look.(Float) -> Look) {
        val shown = Formats.number((value * 100).roundToInt().toLong())
        ValueLine(label, shown)
        Slider(value, { editing.live(editing.now.copy(look = editing.now.look.set(if (abs(it) < 0.03f) 0f else (it * 100).roundToInt() / 100f))) }, Modifier.padding(horizontal = 20.dp).semantics {
            contentDescription = label
            stateDescription = shown
        }, valueRange = -1f..1f, onValueChangeFinished = editing::settle)
    }
    line(stringResource(R.string.retouch_light), look.light) { copy(light = it) }
    line(stringResource(R.string.retouch_contrast), look.contrast) { copy(contrast = it) }
    line(stringResource(R.string.retouch_saturation), look.saturation) { copy(saturation = it) }
    line(stringResource(R.string.retouch_warmth), look.warmth) { copy(warmth = it) }
}

/** I filtri, provati su questa foto. */
@Composable
private fun MoodPanel(editing: PhotoEditing) {
    val now = editing.now
    val look = now.look
    val plain = look.copy(mood = null, strength = 1f)
    val samples by produceState<Map<Mood?, Bitmap>>(emptyMap(), plain, now.healed) {
        value = withContext(Dispatchers.Default) {
            val b = editing.photo.preview
            val s = minOf(1f, 180f / minOf(b.width, b.height))
            val small = LookPreview(Bitmap.createScaledBitmap(b, (b.width * s).toInt().coerceAtLeast(1), (b.height * s).toInt().coerceAtLeast(1), true))
            (listOf(null) + Mood.entries).associateWith { small.make(plain.copy(mood = it)) }
        }
    }
    SampleRow {
        for (m in listOf(null) + Mood.entries) Sample(samples[m], stringResource(m?.label ?: R.string.photoedit_filter_none), look.mood == m) { editing.step(now.copy(look = look.copy(mood = m, strength = if (look.mood == null) 1f else look.strength))) }
    }
    if (look.mood != null) PartSlider(stringResource(R.string.photoedit_strength), look.strength, editing::settle, 0f, 1f) { editing.live(editing.now.copy(look = editing.now.look.copy(strength = it))) }
}

@Composable
private fun SaveDialog(editing: PhotoEditing, g: Geometry, onDismiss: () -> Unit, onSave: (Boolean) -> Unit) {
    val photo = editing.photo
    var place by rememberSaveable { mutableStateOf(true) }
    val lossless = photo.lossless(editing.now, place)
    val lost = listOfNotNull(
        if (photo.data.bright && !lossless) stringResource(R.string.retouch_hdr_lost) else null,
        if (photo.moving && !lossless) stringResource(R.string.retouch_motion_lost) else null,
    )
    AlertDialog(onDismiss, title = { Text(stringResource(R.string.retouch_save_title), style = MaterialTheme.typography.headlineSmall) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.retouch_save_text, if (photo.jpeg) "JPEG" else "PNG", g.outWidth, g.outHeight), style = MaterialTheme.typography.bodyLarge)
            for (l in lost) Text(l, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (photo.data.exif?.hasPlace == true) SwitchRow(stringResource(R.string.retouch_keep_place), stringResource(R.string.retouch_keep_place_detail), place) { place = it }
        }
    }, confirmButton = { TextButton({ onSave(place) }) { Text(stringResource(R.string.common_save)) } }, dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.common_cancel)) } })
}
