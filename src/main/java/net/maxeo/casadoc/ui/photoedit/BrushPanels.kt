package net.maxeo.casadoc.ui.photoedit

import net.maxeo.casadoc.photoedit.PhotoCommands.wandAgain
import net.maxeo.casadoc.photoedit.PhotoCommands.separate
import net.maxeo.casadoc.photoedit.PhotoCommands.selectNone
import net.maxeo.casadoc.photoedit.PhotoCommands.selectInverted
import net.maxeo.casadoc.photoedit.PhotoCommands.selectAll
import net.maxeo.casadoc.photoedit.PhotoCommands.maskToSelection
import net.maxeo.casadoc.photoedit.PhotoCommands.maskSelection
import net.maxeo.casadoc.photoedit.PhotoCommands.maskRemove
import net.maxeo.casadoc.photoedit.PhotoCommands.maskOn
import net.maxeo.casadoc.photoedit.PhotoCommands.maskInvert
import net.maxeo.casadoc.photoedit.PhotoCommands.grow
import net.maxeo.casadoc.photoedit.PhotoCommands.feather
import net.maxeo.casadoc.photoedit.PhotoCommands.erase
import net.maxeo.casadoc.photoedit.PhotoCommands.TOLERANCE
import net.maxeo.casadoc.photoedit.PhotoCommands.OUTSIDE
import net.maxeo.casadoc.photoedit.PhotoCommands.ON
import net.maxeo.casadoc.photoedit.PhotoCommands.MOVE
import net.maxeo.casadoc.photoedit.PhotoCommands.LAYER
import net.maxeo.casadoc.photoedit.PhotoCommands.GROW
import net.maxeo.casadoc.photoedit.PhotoCommands.FEATHER
import net.maxeo.casadoc.photoedit.PhotoCommands.EVERYWHERE
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.PhotoHand
import net.maxeo.casadoc.PhotoSession
import net.maxeo.casadoc.PhotoTool
import net.maxeo.casadoc.Picking
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.photoedit.Adjust
import net.maxeo.casadoc.photoedit.Brush
import net.maxeo.casadoc.photoedit.Joining
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.retouch.SwitchRow
import kotlin.math.roundToInt

internal val SelectIcon = Icons.stroke("Select", "M4 8V4h4M12 4h2M18 4h2v2M20 10v3M20 17v3h-3M13 20h-3M6 20H4v-2M4 14v-2")
private val EllipseIcon = Icons.stroke("SelectEllipse", "M21 12c0 1-.4 2-1 3M17.500 17.300q-1.500.9-3.500 1.300M10 18.600q-2-.4-3.500-1.300M4 15q-1-1.300-1-3 0-1.700 1-3M6.500 6.700Q8 5.800 10 5.400M14 5.400q2 .4 3.500 1.300M20 9q1 1.300 1 3")
private val LassoIcon = Icons.stroke("Lasso", "M7 15.500C4.600 14.500 3 12.900 3 11c0-3.300 4-6 9-6s9 2.700 9 6-4 6-9 6q-1.500 0-3-.3M9 16a2 2 0 1 1-4 0 2 2 0 1 1 4 0M7 18q.5 2-1.500 3")
private val WandIcon = Icons.stroke("Wand", "M4 20 14 10M12.500 8.500l3 3M17 3v3M15.500 4.500h3M20 9v3M18.500 10.500h3M10 3v2M9 4h2")
internal val BrushIcon = Icons.stroke("Brush", "M20 4q-6 3-10 9l2 2q6-4 8-11zM9.500 14.500q-3-.5-4 2T3 20q5.500 1 7.500-1t1-3.500z")
internal val HealIcon = Icons.stroke("Plaster", "M14.500 4.500a3.500 3.500 0 0 1 5 5l-10 10a3.500 3.500 0 0 1-5-5zM9 9l6 6M12 10.500h.01M12 13.500h.01M10.500 12h.01M13.500 12h.01")
internal val PatchIcon = Icons.stroke("Patch", "M5 5h9v9H5zM7.500 5v2M11 5v2M5 8h2M5 11h2M18 10h1v9h-9v-1M14 14l5 5")
private val CloneIcon = Icons.stroke("Clone", "M12 3a3 3 0 0 1 2 5.200V11h4q1.500 0 1.500 1.500V15h-15v-2.500Q4.500 11 6 11h4V8.200A3 3 0 0 1 12 3zM5 19h14")
private val DodgeIcon = Icons.stroke("Dodge", "M16 12a4 4 0 1 1-8 0 4 4 0 1 1 8 0M12 3v2M12 19v2M3 12h2M19 12h2M5.600 5.600 7 7M17 17l1.400 1.400M5.600 18.400 7 17M17 7l1.400-1.400")
private val BurnIcon = Icons.stroke("Burn", "M20 14.500A8.500 8.500 0 1 1 9.500 4 7 7 0 0 0 20 14.500z")
private val SmudgeIcon = Icons.stroke("BlurBrush", "M12 3q7 8 7 12a7 7 0 1 1-14 0q0-4 7-12zM9 13h.01M12 11h.01M15 13h.01M12 15h.01M9 17h.01M15 17h.01")
internal val EraserIcon = Icons.stroke("Eraser", "M8 20h12M13.500 4.500l6 6-8 8H8l-4-4q-1-1 0-2zM9 9l6 6")
internal val MaskIcon = Icons.stroke("Mask", "M3 5h18v14H3zM16 12a4 4 0 1 1-8 0 4 4 0 1 1 8 0")

internal val Picking.icon get() = when (this) {
    Picking.RECTANGLE -> SelectIcon
    Picking.ELLIPSE -> EllipseIcon
    Picking.LASSO -> LassoIcon
    Picking.WAND -> WandIcon
    Picking.BRUSH -> BrushIcon
}

internal val Picking.label get() = when (this) {
    Picking.RECTANGLE -> R.string.photoedit_pick_rectangle
    Picking.ELLIPSE -> R.string.photoedit_pick_ellipse
    Picking.LASSO -> R.string.photoedit_pick_lasso
    Picking.WAND -> R.string.photoedit_pick_wand
    Picking.BRUSH -> R.string.photoedit_pick_brush
}

private val Picking.detail get() = when (this) {
    Picking.RECTANGLE, Picking.ELLIPSE -> R.string.photoedit_pick_shape_detail
    Picking.LASSO -> R.string.photoedit_pick_lasso_detail
    Picking.WAND -> R.string.photoedit_pick_wand_detail
    Picking.BRUSH -> R.string.photoedit_pick_brush_detail
}

internal val Brush.icon get() = when (this) {
    Brush.HEAL -> HealIcon
    Brush.PATCH -> PatchIcon
    Brush.CLONE -> CloneIcon
    Brush.DODGE -> DodgeIcon
    Brush.BURN -> BurnIcon
    Brush.BLUR -> SmudgeIcon
    Brush.ERASE -> EraserIcon
    Brush.PAINT -> BrushIcon
}

internal val Brush.label get() = when (this) {
    Brush.HEAL -> R.string.photoedit_brush_heal
    Brush.PATCH -> R.string.photoedit_brush_patch
    Brush.CLONE -> R.string.photoedit_brush_clone
    Brush.DODGE -> R.string.photoedit_brush_dodge
    Brush.BURN -> R.string.photoedit_brush_burn
    Brush.BLUR -> R.string.photoedit_brush_blur
    Brush.ERASE -> R.string.photoedit_brush_erase
    Brush.PAINT -> R.string.photoedit_pen_brush
}

private fun detail(hand: PhotoHand) = when (hand.brush) {
    Brush.HEAL -> R.string.photoedit_brush_heal_detail
    Brush.PATCH -> if (hand.patch == null) R.string.photoedit_brush_patch_detail else R.string.photoedit_brush_patch_drag
    Brush.CLONE -> if (hand.source == null && hand.apart == null) R.string.photoedit_brush_clone_from else R.string.photoedit_brush_clone_detail
    Brush.DODGE -> R.string.photoedit_brush_dodge_detail
    Brush.BURN -> R.string.photoedit_brush_burn_detail
    Brush.BLUR -> R.string.photoedit_brush_blur_detail
    Brush.ERASE -> R.string.photoedit_brush_erase_detail
    Brush.PAINT -> R.string.photoedit_pen_brush_detail
}

@Composable
internal fun <T> IconChips(all: List<T>, chosen: T, icon: (T) -> ImageVector, label: (T) -> Int, onChoose: (T) -> Unit) =
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup().padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp)) {
        for (x in all) {
            val view = remember { BringIntoViewRequester() }
            if (x == chosen) LaunchedEffect(Unit) { view.bringIntoView() }
            FilterChip(x == chosen, { onChoose(x) }, { Text(stringResource(label(x))) }, Modifier.heightIn(min = 48.dp).bringIntoViewRequester(view), leadingIcon = { Icon(icon(x), null) })
        }
    }

@Composable
internal fun Part(text: String) = Text(text, Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 2.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall)

@Composable
private fun Act(icon: ImageVector, text: String, enabled: Boolean = true, onClick: () -> Unit) = OutlinedButton(onClick, Modifier.heightIn(min = 48.dp), enabled = enabled) {
    Icon(icon, null)
    Text(text, Modifier.padding(start = 8.dp))
}

/** Scegliere una zona, e che cosa farne. */
@Composable
internal fun SelectPanel(session: PhotoSession) {
    val hand = session.hand
    val p = session.project
    IconChips(Picking.entries, hand.picking, { it.icon }, { it.label }) { hand.picking = it }
    Hint(stringResource(hand.picking.detail))
    Chips(Joining.entries, hand.joining, {
        stringResource(when (it) {
            Joining.NEW -> R.string.photoedit_join_new
            Joining.ADD -> R.string.photoedit_join_add
            Joining.SUBTRACT -> R.string.photoedit_join_subtract
            Joining.INTERSECT -> R.string.photoedit_join_intersect
        })
    }) { hand.joining = it }
    val again: () -> Unit = { session.run(wandAgain(TOLERANCE of hand.tolerance, EVERYWHERE of hand.everywhere)) }
    when (hand.picking) {
        Picking.WAND -> {
            PartSlider(stringResource(R.string.photoedit_tolerance), hand.tolerance, again, 0f, 0.35f) { hand.tolerance = it }
            SwitchRow(stringResource(R.string.photoedit_everywhere), stringResource(R.string.photoedit_everywhere_detail), hand.everywhere, Modifier.padding(horizontal = 20.dp)) {
                hand.everywhere = it
                again()
            }
        }
        Picking.BRUSH -> {
            PartSlider(stringResource(R.string.photoedit_brush_size), hand.size, {}, 0f, 0.4f) { hand.size = it }
            PartSlider(stringResource(R.string.photoedit_hardness), hand.hardness, {}, 0f, 0.6f) { hand.hardness = it }
        }
        else -> Unit
    }
    val some = p.selection != null
    ChipRow {
        TextButton({ session.run(selectAll()) }) { Text(stringResource(R.string.photoedit_select_all)) }
        TextButton({ session.run(selectNone()) }, enabled = some) { Text(stringResource(R.string.photoedit_select_none)) }
        TextButton({ session.run(selectInverted()) }) { Text(stringResource(R.string.photoedit_select_invert)) }
    }
    if (!some) return
    HorizontalDivider(Modifier.padding(top = 4.dp))
    Part(stringResource(R.string.photoedit_use_selection))
    val l = session.layer
    when {
        l == null || l.content is Adjust -> Hint(stringResource(R.string.photoedit_choose_picture))
        l.locked -> Hint(stringResource(R.string.photoedit_locked_detail), Icons.Lock)
        else -> Hint(stringResource(R.string.photoedit_use_selection_detail))
    }
    val free = l != null && !l.locked && l.content !is Adjust
    ChipRow {
        Act(EraserIcon, stringResource(R.string.photoedit_erase_inside), free) { session.run(erase(LAYER of l?.id, OUTSIDE of false)) }
        Act(EraserIcon, stringResource(R.string.photoedit_erase_outside), free) { session.run(erase(LAYER of l?.id, OUTSIDE of true)) }
        Act(CutIcon, stringResource(R.string.photoedit_cut_layer), free) { session.run(separate(LAYER of l?.id, MOVE of true)) }
        Act(Icons.Copy, stringResource(R.string.photoedit_copy_layer), l != null && l.content !is Adjust) { session.run(separate(LAYER of l?.id, MOVE of false)) }
        Act(AdjustIcon, stringResource(R.string.photoedit_adjust_here)) {
            session.selected = p.layers.lastOrNull { it.adjustment == null }?.id
            session.tool = PhotoTool.ADJUST
        }
    }
    Part(stringResource(R.string.photoedit_edges))
    ValueSlider(stringResource(R.string.photoedit_edge_by), hand.edge.toFloat(), 1f..(minOf(p.width, p.height) / 12f).coerceIn(20f, 200f), 10f, { Formats.number(it.roundToInt().toLong()) }, {}) { hand.edge = it.roundToInt() }
    ChipRow {
        TextButton({ session.run(grow(GROW of hand.edge)) }) { Text(stringResource(R.string.photoedit_grow)) }
        TextButton({ session.run(grow(GROW of -hand.edge)) }) { Text(stringResource(R.string.photoedit_shrink)) }
        TextButton({ session.run(feather(FEATHER of hand.edge)) }) { Text(stringResource(R.string.photoedit_feather)) }
    }
}

private val CutIcon = Icons.stroke("CutOut", "M9 6a3 3 0 1 1-6 0 3 3 0 1 1 6 0M9 18a3 3 0 1 1-6 0 3 3 0 1 1 6 0M8.500 8 20 18M8.500 16 20 6")

/** I pennelli che ritoccano i punti del livello scelto. */
@Composable
internal fun RetouchPanel(session: PhotoSession) {
    val hand = session.hand
    IconChips(Brush.entries - Brush.PAINT, hand.brush, { it.icon }, { it.label }) {
        hand.put()
        hand.brush = it
    }
    Hint(stringResource(detail(hand)))
    if (hand.brush == Brush.CLONE && (hand.source != null || hand.apart != null)) ChipRow { TextButton(hand::put) { Text(stringResource(R.string.photoedit_clone_again)) } }
    if (hand.brush == Brush.PATCH) {
        // sempre al suo posto: se il pannello cambiasse altezza la foto si sposterebbe sotto il dito
        ChipRow { TextButton(hand::put, enabled = hand.patch != null) { Text(stringResource(R.string.photoedit_patch_again)) } }
        return
    }
    PartSlider(stringResource(R.string.photoedit_brush_size), hand.size, {}, 0f, 0.4f) { hand.size = it }
    PartSlider(stringResource(R.string.photoedit_hardness), hand.hardness, {}, 0f, 0.6f) { hand.hardness = it }
    if (hand.brush != Brush.HEAL) PartSlider(stringResource(R.string.photoedit_strength), hand.strength, {}, 0.05f, 0.5f) { hand.strength = it }
    if (session.project.selection != null) Hint(stringResource(R.string.photoedit_brush_selection), SelectIcon)
}

/** Dove si vede il livello scelto. */
@Composable
internal fun MaskPanel(session: PhotoSession) {
    val hand = session.hand
    val l = session.layer
    Hint(stringResource(R.string.photoedit_mask_detail))
    if (l == null) return
    if (l.locked) return Hint(stringResource(R.string.photoedit_locked_detail), Icons.Lock)
    Chips(listOf(false, true), hand.reveal, { stringResource(if (it) R.string.photoedit_mask_reveal else R.string.photoedit_mask_hide) }) { hand.reveal = it }
    PartSlider(stringResource(R.string.photoedit_brush_size), hand.size, {}, 0f, 0.4f) { hand.size = it }
    PartSlider(stringResource(R.string.photoedit_hardness), hand.hardness, {}, 0f, 0.6f) { hand.hardness = it }
    PartSlider(stringResource(R.string.photoedit_strength), hand.strength, {}, 0.05f, 0.5f) { hand.strength = it }
    val m = l.mask
    if (m != null) SwitchRow(stringResource(R.string.photoedit_mask_on), stringResource(R.string.photoedit_mask_on_detail), m.on, Modifier.padding(horizontal = 20.dp)) { on -> session.run(maskOn(LAYER of l.id, ON of on)) }
    ChipRow {
        if (session.project.selection != null) Act(SelectIcon, stringResource(R.string.photoedit_mask_selection)) { session.run(maskSelection(LAYER of l.id)) }
        if (m != null) {
            Act(InvertIcon, stringResource(R.string.photoedit_mask_invert)) { session.run(maskInvert(LAYER of l.id)) }
            Act(SelectIcon, stringResource(R.string.photoedit_mask_to_selection)) { session.run(maskToSelection(LAYER of l.id)) }
            Act(Icons.Trash, stringResource(R.string.photoedit_mask_remove)) { session.run(maskRemove(LAYER of l.id)) }
        }
    }
}
