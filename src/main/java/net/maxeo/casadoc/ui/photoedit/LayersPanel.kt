package net.maxeo.casadoc.ui.photoedit

import net.maxeo.casadoc.photoedit.PhotoCommands.ungroup
import net.maxeo.casadoc.photoedit.PhotoCommands.tag
import net.maxeo.casadoc.photoedit.PhotoCommands.show
import net.maxeo.casadoc.photoedit.PhotoCommands.shift
import net.maxeo.casadoc.photoedit.PhotoCommands.rename
import net.maxeo.casadoc.photoedit.PhotoCommands.remove
import net.maxeo.casadoc.photoedit.PhotoCommands.out
import net.maxeo.casadoc.photoedit.PhotoCommands.opacity
import net.maxeo.casadoc.photoedit.PhotoCommands.mergeGroup
import net.maxeo.casadoc.photoedit.PhotoCommands.mergeDown
import net.maxeo.casadoc.photoedit.PhotoCommands.merge
import net.maxeo.casadoc.photoedit.PhotoCommands.lock
import net.maxeo.casadoc.photoedit.PhotoCommands.into
import net.maxeo.casadoc.photoedit.PhotoCommands.group
import net.maxeo.casadoc.photoedit.PhotoCommands.duplicate
import net.maxeo.casadoc.photoedit.PhotoCommands.clip
import net.maxeo.casadoc.photoedit.PhotoCommands.blend
import net.maxeo.casadoc.photoedit.PhotoCommands.addEmpty
import net.maxeo.casadoc.photoedit.PhotoCommands.VALUE
import net.maxeo.casadoc.photoedit.PhotoCommands.TAG
import net.maxeo.casadoc.photoedit.PhotoCommands.OVER
import net.maxeo.casadoc.photoedit.PhotoCommands.ON
import net.maxeo.casadoc.photoedit.PhotoCommands.NAME
import net.maxeo.casadoc.photoedit.PhotoCommands.LAYERS
import net.maxeo.casadoc.photoedit.PhotoCommands.LAYER
import net.maxeo.casadoc.photoedit.PhotoCommands.GROUP
import net.maxeo.casadoc.photoedit.PhotoCommands.BY
import net.maxeo.casadoc.photoedit.PhotoCommands.BLEND
import net.maxeo.casadoc.photoedit.PhotoOrder
import net.maxeo.casadoc.photoedit.PhotoCommands
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import net.maxeo.casadoc.ui.window.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.PhotoEditor
import net.maxeo.casadoc.PhotoSession
import net.maxeo.casadoc.PhotoTool
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.photoedit.Adjust
import net.maxeo.casadoc.photoedit.Blend
import net.maxeo.casadoc.photoedit.Edits
import net.maxeo.casadoc.photoedit.Group
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.Picture
import net.maxeo.casadoc.photoedit.PixelRef
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.Tags
import net.maxeo.casadoc.retouch.RetouchPhoto
import net.maxeo.casadoc.ui.AppMenu
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.MenuAction
import net.maxeo.casadoc.ui.NameDialog
import net.maxeo.casadoc.ui.RowMenu
import net.maxeo.casadoc.ui.menuGroups
import java.nio.IntBuffer

/** I livelli, da quello che sta sopra. Quello scelto ha sotto i suoi comandi. */
@Composable
internal fun LayersPanel(editor: PhotoEditor, session: PhotoSession, onAdd: () -> Unit, say: (UiText) -> Unit) {
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var coloring by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val p = session.project
    val picked = Edits.picked(p, session.picked)
    if (picked.isNotEmpty()) Picked(editor, session, picked, say) { coloring = picked } else {
        Hint(stringResource(R.string.photoedit_layers_detail) + if (p.layers.size > 1) " " + stringResource(R.string.photoedit_layers_hold) else "")
        ChipRow {
            TextButton(onAdd) { Icon(Icons.Add, null); Text(stringResource(R.string.photoedit_add_photo), Modifier.padding(start = 8.dp)) }
            TextButton({ session.run(addEmpty(OVER of session.selected)) }) { Icon(Icons.Add, null); Text(stringResource(R.string.photoedit_add_empty), Modifier.padding(start = 8.dp)) }
        }
    }
    @Composable
    fun rows(all: List<Layer>, depth: Int) {
        for (l in all.asReversed()) {
            LayerRow(editor, session, l, depth, picked.isNotEmpty(), { coloring = listOf(l.id) }) { renaming = l.id }
            if (l.id == session.selected && picked.isEmpty()) Chosen(session, l)
            if (l.id in session.opened) (l.content as? Group)?.let { rows(it.layers, depth + 1) }
        }
    }
    rows(p.layers, 0)
    if (coloring.isNotEmpty()) TagDialog(coloring.mapNotNull { p.find(it)?.tag }.distinct().singleOrNull(), { coloring = emptyList() }) { picked ->
        session.run(tag(LAYERS of coloring, TAG of picked))
        coloring = emptyList()
        session.picked = emptySet()
    }
    p.find(renaming)?.let { l -> NameDialog(stringResource(R.string.common_rename), stringResource(R.string.photoedit_layer_name), l.name, stringResource(R.string.common_rename), { renaming = null }) { n -> session.run(rename(LAYER of l.id, NAME of n)) } }
}

private fun tagName(tag: Int): Int? = when (tag) {
    1 -> R.string.photoedit_red
    2 -> R.string.photoedit_color_orange
    3 -> R.string.photoedit_color_yellow
    4 -> R.string.photoedit_green
    5 -> R.string.photoedit_blue
    6 -> R.string.photoedit_color_purple
    7 -> R.string.photoedit_color_gray
    else -> null
}

/** Il colore che segna un livello nell'elenco; [now] null: quelli scelti ne hanno di diversi. */
@Composable
private fun TagDialog(now: Int?, onDismiss: () -> Unit, onPick: (Int) -> Unit) = AlertDialog(onDismiss, title = { Text(stringResource(R.string.photoedit_tag), style = MaterialTheme.typography.headlineSmall) }, text = {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (t in 0..Tags.OFFERED) Swatch(Tags.color(t), stringResource(tagName(t) ?: R.string.photoedit_color_none), t == now) { onPick(t) }
    }
}, confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.common_cancel)) } })

/** Quello che si può fare coi livelli scelti insieme. */
@Composable
private fun Picked(editor: PhotoEditor, session: PhotoSession, picked: List<String>, say: (UiText) -> Unit, onColor: () -> Unit) {
    val p = session.project
    val ids = picked.toSet()
    val layers = picked.mapNotNull(p::find)
    fun step(order: PhotoOrder) {
        session.run(order)
        session.picked = emptySet()
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconAction(Icons.Close, stringResource(R.string.common_cancel)) { session.picked = emptySet() }
        Text(pluralStringResource(R.plurals.common_selected_count, picked.size, picked.size), Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleMedium)
        TextButton({ session.picked = p.layers.mapTo(HashSet()) { it.id } }) { Text(stringResource(R.string.common_select_all)) }
    }
    ChipRow {
        val seen = layers.any { it.visible }
        TextButton({ step(show(LAYERS of picked, ON of !seen)) }) { Text(stringResource(if (seen) R.string.photoedit_hide else R.string.photoedit_show)) }
        TextButton({ val chosen = session.selected; step(duplicate(LAYERS of picked)); session.selected = chosen }) { Text(stringResource(R.string.photoedit_duplicate)) }
        if (picked.size > 1) {
            TextButton({
                if (Edits.together(p, ids) == null) say(UiText(R.string.photoedit_not_together)) else step(group(LAYERS of picked))
            }) { Text(stringResource(R.string.photoedit_make_group)) }
            TextButton({
                val all = Edits.together(p, ids)
                // quelli nascosti sparirebbero, e una regolazione in fondo cambierebbe solo il vuoto
                if (all == null) say(UiText(R.string.photoedit_not_together)) else if (all.any { !it.visible } || all[0].content is Adjust) say(UiText(R.string.photoedit_not_merged)) else step(merge(LAYERS of picked))
            }) { Text(stringResource(R.string.photoedit_merge_picked)) }
        }
        TextButton(onColor) { Text(stringResource(R.string.photoedit_color)) }
        val rest = Edits.remove(p, ids)
        TextButton({ step(remove(LAYERS of picked)) }, enabled = rest != p) { Text(stringResource(R.string.common_delete), color = if (rest != p) MaterialTheme.colorScheme.error else Color.Unspecified) }
    }
}

@Composable
private fun LayerRow(editor: PhotoEditor, session: PhotoSession, l: Layer, depth: Int, picking: Boolean, onColor: () -> Unit, onRename: () -> Unit) {
    val chosen = if (picking) l.id in session.picked else l.id == session.selected
    val name = l.name.ifBlank { stringResource(R.string.common_unnamed) }
    val tag = Tags.color(l.tag)?.let { Color(it or 0xff000000.toInt()) }
    val tagName = tagName(l.tag)?.let { stringResource(it) }
    Row(
        Modifier.fillMaxWidth().background(if (chosen) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent).drawBehind { if (tag != null) drawRect(tag, size = Size(5.dp.toPx(), size.height)) }.padding(start = 8.dp + 20.dp * minOf(depth, 4), end = 4.dp),
        Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
    ) {
        IconAction(if (l.visible) Icons.Eye else HiddenIcon, stringResource(if (l.visible) R.string.photoedit_hide_named else R.string.photoedit_show_named, name)) {
            session.run(show(LAYERS of listOf(l.id), ON of !l.visible))
            // tolta la foto «com'era» si lavora su quello che copriva
            if (l.visible && chosen && !picking && l.name == tr(R.string.photoedit_layer_as_it_was)) Edits.siblings(session.project, l.id).let { all -> all.take(all.indexOfFirst { it.id == l.id }).let { under -> under.lastOrNull { it.visible } ?: under.lastOrNull() } }?.let { session.selected = it.id }
        }
        if (l.content is Group) (l.id in session.opened).let { open ->
            IconAction(if (open) Icons.Down else Icons.Right, stringResource(if (open) R.string.photoedit_close_group else R.string.photoedit_open_group, name)) { session.opened = if (open) session.opened - l.id else session.opened + l.id }
        }
        Row(Modifier.weight(1f).combinedClickable(role = if (picking) Role.Checkbox else Role.RadioButton, onLongClickLabel = stringResource(R.string.photoedit_pick_more), onLongClick = { session.picked += l.id }) {
            if (picking) session.picked = if (chosen) session.picked - l.id else session.picked + l.id else session.selected = l.id
        }.semantics { selected = chosen; tagName?.let { stateDescription = it } }.heightIn(min = 60.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            if (l.clipped) Icon(ClippedIcon, stringResource(R.string.photoedit_clipped), Modifier.size(18.dp))
            Sample(session.store, l, tag)
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val what = listOfNotNull(
                    when (l.content) { is Group -> stringResource(R.string.photoedit_group); is Adjust -> stringResource(R.string.photoedit_adjustment); else -> null },
                    if (l.blend != Blend.NORMAL) stringResource(l.blend.label) else null, if (l.mask != null) stringResource(R.string.photoedit_masked) else null,
                )
                if (what.isNotEmpty()) Text(what.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (l.locked) Icon(Icons.Lock, stringResource(R.string.photoedit_locked), Modifier.size(18.dp))
        }
        // qui al posto del menu c'è il segno, largo uguale: i nomi non si spostano
        if (picking) Box(Modifier.size(48.dp), Alignment.Center) { if (chosen) Icon(Icons.Check, null) } else RowMenu(stringResource(R.string.photoedit_layer_menu, name)) { actions(session, l, onColor, onRename) }
    }
}

private fun actions(session: PhotoSession, l: Layer, onColor: () -> Unit, onRename: () -> Unit): List<MenuAction> {
    val p = session.project
    val near = Edits.siblings(p, l.id)
    val at = near.indexOfFirst { it.id == l.id }
    return menuGroups(
        listOf(
            MenuAction(Icons.Edit, tr(R.string.common_rename), run = onRename),
            MenuAction(Icons.Marker, tr(R.string.photoedit_tag), run = onColor),
            MenuAction(Icons.Copy, tr(R.string.photoedit_duplicate)) {
                session.run(duplicate(LAYERS of listOf(l.id)))
            },
            if (l.locked) MenuAction(Icons.Lock, tr(R.string.photoedit_unlock)) { session.run(lock(LAYER of l.id, ON of false)) } else MenuAction(Icons.Lock, tr(R.string.photoedit_lock)) { session.run(lock(LAYER of l.id, ON of true)) },
        ),
        listOfNotNull(
            if (at < near.lastIndex) MenuAction(Icons.Up, tr(R.string.photoedit_up)) { session.run(shift(LAYER of l.id, BY of 1)) } else null,
            if (at > 0) MenuAction(Icons.Down, tr(R.string.photoedit_down)) { session.run(shift(LAYER of l.id, BY of -1)) } else null,
            if (at < near.lastIndex) MenuAction(Icons.Up, tr(R.string.photoedit_top)) { session.run(shift(LAYER of l.id, BY of near.size)) } else null,
            if (at > 0) MenuAction(Icons.Down, tr(R.string.photoedit_bottom)) { session.run(shift(LAYER of l.id, BY of -near.size)) } else null,
        ),
        listOfNotNull(
            if (l.clipped) MenuAction(ClippedIcon, tr(R.string.photoedit_unclip)) { session.run(clip(LAYER of l.id, ON of false)) } else if (at > 0) MenuAction(ClippedIcon, tr(R.string.photoedit_clip)) { session.run(clip(LAYER of l.id, ON of true)) } else null,
            if (PhotoCommands.joined(p, l.id) != null) MenuAction(Icons.Merge, tr(R.string.photoedit_merge_down)) { session.run(mergeDown(LAYER of l.id)) } else null,
            if (l.content is Group) MenuAction(Icons.Merge, tr(R.string.photoedit_merge_group)) { session.run(mergeGroup(LAYER of l.id)) } else null,
        ),
        listOfNotNull(
            if (l.content is Group) MenuAction(Icons.Split, tr(R.string.photoedit_ungroup)) { session.run(ungroup(LAYER of l.id)) } else null,
            // i gruppi più vicini: di più riempirebbero il menu
            *near.withIndex().filter { (_, g) -> g.content is Group && g.id != l.id }.sortedBy { (i, _) -> kotlin.math.abs(i - at) }.take(3)
                .map { (_, g) -> MenuAction(Icons.Folder, tr(R.string.photoedit_into_group, g.name.ifBlank { tr(R.string.common_unnamed) })) { session.run(into(LAYER of l.id, GROUP of g.id)) } }.toTypedArray(),
            if (Edits.around(p, l.id).isNotEmpty()) MenuAction(Icons.Folder, tr(R.string.photoedit_out_of_group)) { session.run(out(LAYER of l.id)) } else null,
        ),
        listOfNotNull(if (Edits.remove(p, l.id) != p) MenuAction(Icons.Trash, tr(R.string.common_delete), danger = true) { session.run(remove(LAYERS of listOf(l.id))) } else null),
    )
}

/** Opacità e fusione del livello scelto. */
@Composable
private fun Chosen(session: PhotoSession, l: Layer) = Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)).padding(vertical = 4.dp)) {
    PartSlider(stringResource(R.string.photoedit_opacity), l.opacity, session::settle, 0f, 1f) { v -> session.run(opacity(LAYER of l.id, VALUE of v), live = true) }
    var open by remember { mutableStateOf(false) }
    ChipRow {
        // la fusione di un gruppo che lascia passare tutto è quella dei suoi livelli
        if ((l.content as? Group)?.through != true) Box {
            TextButton({ open = true }) { Text(stringResource(R.string.photoedit_blend_now, stringResource(l.blend.label))) }
            AppMenu(open, { open = false }) {
                for (b in Blend.OFFERED) DropdownMenuItem({
                    Column {
                        Text(stringResource(b.label), style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(b.hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }, {
                    open = false
                    session.run(blend(LAYER of l.id, BLEND of b))
                }, trailingIcon = { if (b == l.blend) Icon(Icons.Check, stringResource(R.string.photoedit_chosen)) })
            }
        }
        if (l.adjustment != null) TextButton({ session.tool = PhotoTool.ADJUST }) { Text(stringResource(R.string.photoedit_change_values)) }
        else TextButton({ session.tool = PhotoTool.MOVE }) { Text(stringResource(R.string.photoedit_move)) }
    }
    HorizontalDivider()
}

private val Blend.hint get() = when (this) {
    Blend.NORMAL -> R.string.photoedit_blend_normal_detail
    Blend.MULTIPLY -> R.string.photoedit_blend_multiply_detail
    Blend.SCREEN -> R.string.photoedit_blend_screen_detail
    Blend.OVERLAY -> R.string.photoedit_blend_overlay_detail
    Blend.SOFT_LIGHT -> R.string.photoedit_blend_soft_light_detail
    Blend.LIGHTEN -> R.string.photoedit_blend_lighten_detail
    Blend.DARKEN -> R.string.photoedit_blend_darken_detail
    Blend.DIFFERENCE -> R.string.photoedit_blend_difference_detail
    Blend.COLOR -> R.string.photoedit_blend_color_detail
    else -> R.string.photoedit_blend_luminosity_detail
}

/** Che cosa c'è in un livello, in piccolo: letto dai punti già ridotti. */
@Composable
private fun Sample(store: PixelStore, l: Layer, tag: Color?) = Box(Modifier.size(48.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHighest).clearAndSetSemantics { }, Alignment.Center) {
    when (val c = l.content) {
        is Group -> Icon(Icons.Folder, null, tint = tag ?: LocalContentColor.current)
        is Adjust -> Icon(kindOf(c.settings).icon, null)
        is Picture -> {
            val image = produceState<ImageBitmap?>(null, c.pixels) { value = withContext(Dispatchers.IO) { runCatching { small(store, c.pixels) }.getOrNull() } }.value
            Canvas(Modifier.fillMaxSize()) { checks(8.dp.toPx()) }
            if (image != null) Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
    }
}

private fun small(store: PixelStore, ref: PixelRef): ImageBitmap {
    val f = store.file(ref)
    val level = (0 until f.levelCount).firstOrNull { maxOf(f.widthAt(it), f.heightAt(it)) <= 256 } ?: (f.levelCount - 1)
    val (w, h) = f.widthAt(level) to f.heightAt(level)
    return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { it.copyPixelsFromBuffer(IntBuffer.wrap(store.read(ref, level, 0, 0, w, h).also(RetouchPhoto::multiply))) }.asImageBitmap()
}

/** Gli scacchi che dicono «qui non c'è niente». */
internal fun DrawScope.checks(side: Float) {
    drawRect(Color(0xff8f8f8f))
    for (y in 0..(size.height / side).toInt()) for (x in 0..(size.width / side).toInt()) if ((x + y) % 2 == 0) drawRect(Color(0xffb8b8b8), Offset(x * side, y * side), Size(side, side))
}
