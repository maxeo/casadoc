package net.maxeo.casadoc.ui.photoedit

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.PhotoEditor
import net.maxeo.casadoc.PhotoSession
import net.maxeo.casadoc.PhotoTool
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.photoedit.Adjust
import net.maxeo.casadoc.photoedit.Blend
import net.maxeo.casadoc.photoedit.Edits
import net.maxeo.casadoc.photoedit.Group
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.Picture
import net.maxeo.casadoc.photoedit.PixelRef
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.clippings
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
internal fun LayersPanel(editor: PhotoEditor, session: PhotoSession, onAdd: () -> Unit) {
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    val p = session.project
    Hint(stringResource(R.string.photoedit_layers_detail))
    ChipRow { TextButton(onAdd) { Icon(Icons.Add, null); Text(stringResource(R.string.photoedit_add_photo), Modifier.padding(start = 8.dp)) } }
    @Composable
    fun rows(all: List<Layer>, depth: Int) {
        for (l in all.asReversed()) {
            LayerRow(editor, session, l, depth) { renaming = l.id }
            if (l.id == session.selected) Chosen(session, l)
            if (l.id in session.opened) (l.content as? Group)?.let { rows(it.layers, depth + 1) }
        }
    }
    rows(p.layers, 0)
    p.find(renaming)?.let { l -> NameDialog(stringResource(R.string.common_rename), stringResource(R.string.photoedit_layer_name), l.name, stringResource(R.string.common_rename), { renaming = null }) { n -> session.update(l.id) { it.copy(name = n) } } }
}

@Composable
private fun LayerRow(editor: PhotoEditor, session: PhotoSession, l: Layer, depth: Int, onRename: () -> Unit) {
    val chosen = l.id == session.selected
    val name = l.name.ifBlank { stringResource(R.string.common_unnamed) }
    Row(
        Modifier.fillMaxWidth().background(if (chosen) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent).padding(start = 8.dp + 20.dp * minOf(depth, 4), end = 4.dp),
        Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
    ) {
        IconAction(if (l.visible) Icons.Eye else HiddenIcon, stringResource(if (l.visible) R.string.photoedit_hide_named else R.string.photoedit_show_named, name)) {
            session.update(l.id) { it.copy(visible = !it.visible) }
            // tolta la foto «com'era» si lavora su quello che copriva
            if (l.visible && chosen && l.name == tr(R.string.photoedit_layer_as_it_was)) Edits.siblings(session.project, l.id).let { all -> all.take(all.indexOfFirst { it.id == l.id }).let { under -> under.lastOrNull { it.visible } ?: under.lastOrNull() } }?.let { session.selected = it.id }
        }
        if (l.content is Group) (l.id in session.opened).let { open ->
            IconAction(if (open) Icons.Down else Icons.Right, stringResource(if (open) R.string.photoedit_close_group else R.string.photoedit_open_group, name)) { session.opened = if (open) session.opened - l.id else session.opened + l.id }
        }
        Row(Modifier.weight(1f).selectable(chosen, role = Role.RadioButton) { session.selected = l.id }.heightIn(min = 60.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            if (l.clipped) Icon(ClippedIcon, stringResource(R.string.photoedit_clipped), Modifier.size(18.dp))
            Sample(session.store, l)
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
        RowMenu(stringResource(R.string.photoedit_layer_menu, name)) { actions(editor, session, l, onRename) }
    }
}

private fun actions(editor: PhotoEditor, session: PhotoSession, l: Layer, onRename: () -> Unit): List<MenuAction> {
    val p = session.project
    val near = Edits.siblings(p, l.id)
    val at = near.indexOfFirst { it.id == l.id }
    fun step(next: net.maxeo.casadoc.photoedit.PhotoProject) = session.step(next)
    val below = near.getOrNull(at - 1)
    // «unisci sotto» vale fra due livelli che si vedono; quelli agganciati si uniscono insieme alla loro base
    val joined = near.clippings().let { all -> all.firstOrNull { g -> g.any { it.id == l.id } }?.takeIf { it.size > 1 && it[0].id != l.id } ?: below?.takeIf { b -> !l.clipped && !b.clipped && b.content !is Adjust }?.let { listOf(it, l) + near.drop(at + 1).takeWhile { x -> x.clipped } } }
    return menuGroups(
        listOf(
            MenuAction(Icons.Edit, tr(R.string.common_rename), run = onRename),
            MenuAction(Icons.Copy, tr(R.string.photoedit_duplicate)) {
                val next = Edits.duplicate(p, l.id, tr(R.string.photoedit_copy_of, l.name))
                step(next)
                session.selected = Edits.siblings(next, l.id).getOrNull(at + 1)?.id
            },
            if (l.locked) MenuAction(Icons.Lock, tr(R.string.photoedit_unlock)) { session.update(l.id) { it.copy(locked = false) } } else MenuAction(Icons.Lock, tr(R.string.photoedit_lock)) { session.update(l.id) { it.copy(locked = true) } },
        ),
        listOfNotNull(
            if (at < near.lastIndex) MenuAction(Icons.Up, tr(R.string.photoedit_up)) { step(Edits.shift(p, l.id, 1)) } else null,
            if (at > 0) MenuAction(Icons.Down, tr(R.string.photoedit_down)) { step(Edits.shift(p, l.id, -1)) } else null,
            if (at < near.lastIndex) MenuAction(Icons.Up, tr(R.string.photoedit_top)) { step(Edits.shift(p, l.id, near.size)) } else null,
            if (at > 0) MenuAction(Icons.Down, tr(R.string.photoedit_bottom)) { step(Edits.shift(p, l.id, -near.size)) } else null,
        ),
        listOfNotNull(
            if (l.clipped) MenuAction(ClippedIcon, tr(R.string.photoedit_unclip)) { step(Edits.clip(p, l.id, false)) } else if (at > 0) MenuAction(ClippedIcon, tr(R.string.photoedit_clip)) { step(Edits.clip(p, l.id, true)) } else null,
            joined?.takeIf { l.visible }?.let { all -> MenuAction(Icons.Merge, tr(R.string.photoedit_merge_down)) { editor.merge(all, all[0]) } },
            if (l.content is Group) MenuAction(Icons.Merge, tr(R.string.photoedit_merge_group)) { editor.merge(listOf(l), l) } else null,
        ),
        listOfNotNull(if (Edits.remove(p, l.id) != p) MenuAction(Icons.Trash, tr(R.string.common_delete), danger = true) { step(Edits.remove(p, l.id)) } else null),
    )
}

/** Opacità e fusione del livello scelto. */
@Composable
private fun Chosen(session: PhotoSession, l: Layer) = Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)).padding(vertical = 4.dp)) {
    PartSlider(stringResource(R.string.photoedit_opacity), l.opacity, session::settle, 0f, 1f) { v -> session.update(l.id, live = true) { it.copy(opacity = v) } }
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
                    session.update(l.id) { it.copy(blend = b) }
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
private fun Sample(store: PixelStore, l: Layer) = Box(Modifier.size(48.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHighest).clearAndSetSemantics { }, Alignment.Center) {
    when (val c = l.content) {
        is Group -> Icon(Icons.Folder, null)
        is Adjust -> Icon(kindOf(c.settings).icon, null)
        is Picture -> {
            val image = produceState<ImageBitmap?>(null, c.pixels) { value = withContext(Dispatchers.IO) { runCatching { small(store, c.pixels) }.getOrNull() } }.value
            Canvas(Modifier.fillMaxSize()) { checks(8.dp.toPx()) }
            if (image != null) Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
    }
}

private fun small(store: PixelStore, ref: PixelRef): ImageBitmap {
    val f = store.file(ref.name)
    val level = (0 until f.levelCount).firstOrNull { maxOf(f.widthAt(it), f.heightAt(it)) <= 256 } ?: (f.levelCount - 1)
    val (w, h) = f.widthAt(level) to f.heightAt(level)
    return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { it.copyPixelsFromBuffer(IntBuffer.wrap(store.read(ref, level, 0, 0, w, h).also(RetouchPhoto::multiply))) }.asImageBitmap()
}

/** Gli scacchi che dicono «qui non c'è niente». */
internal fun DrawScope.checks(side: Float) {
    drawRect(Color(0xff8f8f8f))
    for (y in 0..(size.height / side).toInt()) for (x in 0..(size.width / side).toInt()) if ((x + y) % 2 == 0) drawRect(Color(0xffb8b8b8), Offset(x * side, y * side), Size(side, side))
}
