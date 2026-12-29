package net.maxeo.casadoc.ui.photoedit

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.PhotoTool
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.photoedit.Adjustment
import net.maxeo.casadoc.photoedit.Balance
import net.maxeo.casadoc.photoedit.BlackWhite
import net.maxeo.casadoc.photoedit.Blend
import net.maxeo.casadoc.photoedit.Blur
import net.maxeo.casadoc.photoedit.Curves
import net.maxeo.casadoc.photoedit.Exposure
import net.maxeo.casadoc.photoedit.Filter
import net.maxeo.casadoc.photoedit.Grain
import net.maxeo.casadoc.photoedit.HueSaturation
import net.maxeo.casadoc.photoedit.Invert
import net.maxeo.casadoc.photoedit.Levels
import net.maxeo.casadoc.photoedit.Light
import net.maxeo.casadoc.photoedit.Lost
import net.maxeo.casadoc.photoedit.Mixer
import net.maxeo.casadoc.photoedit.SaveFormat
import net.maxeo.casadoc.photoedit.Sharpen
import net.maxeo.casadoc.photoedit.Style
import net.maxeo.casadoc.photoedit.Vignette
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.retouch.ColorsIcon
import net.maxeo.casadoc.ui.retouch.CropIcon
import kotlin.math.abs
import kotlin.math.roundToInt

internal val LayersIcon = Icons.stroke("Layers", "M12 3 3 8l9 5 9-5zM3 12.500l9 5 9-5M3 17l9 5 9-5")
internal val MoveIcon = Icons.stroke("MoveLayer", "M12 3v18M3 12h18M9 6l3-3 3 3M9 18l3 3 3-3M6 9l-3 3 3 3M18 9l3 3-3 3")
internal val SizeIcon = Icons.stroke("ImageSize", "M4 9V4h5M20 15v5h-5M4 4l6 6M20 20l-6-6M14 4h6v6M10 20H4v-6")
internal val HiddenIcon = Icons.stroke("Hidden", "M3 12q9-13 18 0-9 13-18 0zM4 20 20 4")
internal val ClippedIcon = Icons.stroke("Clipped", "M8 4v11q0 2 2 2h8m-4-4 4 4-4 4")
internal val AdjustIcon = Icons.stroke("Adjustment", "M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0M12 3v18M12 7h6.500M12 12h9M12 17h6.500")
private val LevelsIcon = Icons.stroke("Levels", "M3 19h18M5 19v-4M8 19v-8M11 19V5M14 19V9M17 19v-6M20 19v-3")
private val CurveIcon = Icons.stroke("Curves", "M4 4v16h16M4 18q8 0 9-7t7-7")
private val DropIcon = Icons.stroke("Drop", "M12 3q7 8 7 12a7 7 0 1 1-14 0q0-4 7-12zM8.500 15a3.500 3.500 0 0 0 3.500 3.500")
private val BalanceIcon = Icons.stroke("Balance", "M12 4v16M7 20h10M4 7h16M4 7l-2 7h5zM20 7l-3 7h5z")
private val HalfIcon = Icons.stroke("BlackWhite", "M4 4h16v16H4zM4 20 20 4M13 20l7-7M17 20l3-3")
private val ExposureIcon = Icons.stroke("Exposure", "M4 4h16v16H4zM4 20 20 4M7 9h5M9.500 6.500v5M13 16h5")
internal val InvertIcon = Icons.stroke("Invert", "M4 4h16v16H4zM12 8a4 4 0 0 1 0 8zM12 4v4M12 16v4")
private val MixIcon = Icons.stroke("Mixer", "M16 9a5 5 0 1 1-10 0 5 5 0 1 1 10 0M13 15a5 5 0 1 1-10 0 5 5 0 1 1 10 0M21 15a5 5 0 1 1-10 0 5 5 0 1 1 10 0")
private val SharpenIcon = Icons.stroke("Sharpen", "M12 3 3 20h18zM12 3v17")
private val BlurIcon = Icons.stroke("Blur", "M5 8h.01M5 12h.01M5 16h.01M9 5h.01M9 9h.01M9 13h.01M9 17h.01M13 5h.01M13 9h.01M13 13h.01M13 17h.01M17 8h.01M17 12h.01M17 16h.01M13 21h.01M9 21h.01M21 12h.01", 2.4f)
private val GrainIcon = Icons.stroke("Grain", "M5 5h.01M10 8h.01M16 5h.01M20 9h.01M6 12h.01M13 12h.01M18 14h.01M4 18h.01M9 17h.01M14 19h.01M20 19h.01", 2.4f)
private val VignetteIcon = Icons.stroke("Vignette", "M3 5h18v14H3zM19 12a7 5 0 1 1-14 0 7 5 0 1 1 14 0")

internal val PhotoTool.icon get() = when (this) {
    PhotoTool.LAYERS -> LayersIcon
    PhotoTool.MOVE -> MoveIcon
    PhotoTool.ADJUST -> ColorsIcon
    PhotoTool.FILTERS -> FilterIcon
    PhotoTool.TEXT -> WordsIcon
    PhotoTool.DRAW -> PencilIcon
    PhotoTool.CUTOUT -> CutoutIcon
    PhotoTool.SELECT -> SelectIcon
    PhotoTool.RETOUCH -> HealIcon
    PhotoTool.MASK -> MaskIcon
    PhotoTool.CROP -> CropIcon
    PhotoTool.SIZE -> SizeIcon
}

internal val PhotoTool.label get() = when (this) {
    PhotoTool.LAYERS -> R.string.photoedit_layers
    PhotoTool.MOVE -> R.string.photoedit_move
    PhotoTool.ADJUST -> R.string.photoedit_adjust
    PhotoTool.FILTERS -> R.string.photoedit_filters
    PhotoTool.TEXT -> R.string.photoedit_text
    PhotoTool.DRAW -> R.string.photoedit_draw
    PhotoTool.CUTOUT -> R.string.cutout_title
    PhotoTool.SELECT -> R.string.photoedit_select
    PhotoTool.RETOUCH -> R.string.photoedit_retouch
    PhotoTool.MASK -> R.string.photoedit_mask
    PhotoTool.CROP -> R.string.retouch_crop
    PhotoTool.SIZE -> R.string.photoedit_size
}

internal val PhotoTool.detail get() = when (this) {
    PhotoTool.LAYERS -> R.string.photoedit_layers_detail
    PhotoTool.MOVE -> R.string.photoedit_move_detail
    PhotoTool.ADJUST -> R.string.photoedit_adjust_detail
    PhotoTool.FILTERS -> R.string.photoedit_filters_detail
    PhotoTool.TEXT -> R.string.photoedit_text_detail
    PhotoTool.DRAW -> R.string.photoedit_pen_brush_detail
    PhotoTool.CUTOUT -> R.string.cutout_tap
    PhotoTool.SELECT -> R.string.photoedit_select_detail
    PhotoTool.RETOUCH -> R.string.photoedit_brush_heal_detail
    PhotoTool.MASK -> R.string.photoedit_mask_detail
    PhotoTool.CROP -> R.string.photoedit_crop_detail
    PhotoTool.SIZE -> R.string.photoedit_size_detail
}

/** Un tipo di regolazione da aggiungere. */
internal class AdjustKind(val icon: ImageVector, val label: Int, val detail: Int, val start: Adjustment)

internal val ADJUSTMENTS = listOf(
    AdjustKind(ColorsIcon, R.string.photoedit_light, R.string.photoedit_light_detail, Light()),
    AdjustKind(LevelsIcon, R.string.photoedit_levels, R.string.photoedit_levels_detail, Levels()),
    AdjustKind(CurveIcon, R.string.photoedit_curves, R.string.photoedit_curves_detail, Curves()),
    AdjustKind(DropIcon, R.string.photoedit_hue, R.string.photoedit_hue_detail, HueSaturation()),
    AdjustKind(BalanceIcon, R.string.photoedit_balance, R.string.photoedit_balance_detail, Balance()),
    AdjustKind(HalfIcon, R.string.photoedit_gray, R.string.photoedit_gray_detail, BlackWhite()),
    AdjustKind(ExposureIcon, R.string.photoedit_exposure, R.string.photoedit_exposure_detail, Exposure()),
    AdjustKind(SharpenIcon, R.string.photoedit_sharpen, R.string.photoedit_sharpen_detail, Sharpen()),
    AdjustKind(BlurIcon, R.string.photoedit_blur, R.string.photoedit_blur_detail, Blur()),
    AdjustKind(GrainIcon, R.string.photoedit_grain, R.string.photoedit_grain_detail, Grain()),
    AdjustKind(VignetteIcon, R.string.photoedit_vignette, R.string.photoedit_vignette_detail, Vignette()),
    AdjustKind(MixIcon, R.string.photoedit_mixer, R.string.photoedit_mixer_detail, Mixer()),
    AdjustKind(InvertIcon, R.string.photoedit_invert, R.string.photoedit_invert_detail, Invert),
)

/** I filtri e gli effetti si aggiungono dal loro pannello, ma si regolano anche da qui. */
internal fun kindOf(a: Adjustment) = when (a) {
    is Filter -> AdjustKind(FilterIcon, a.mood.label, R.string.photoedit_filters_detail, a)
    is Style -> AdjustKind(StyleIcon, a.kind.label, R.string.photoedit_effects_detail, Style(a.kind))
    else -> ADJUSTMENTS.first { it.start::class == a::class }
}

internal val Blend.label get() = when (this) {
    Blend.NORMAL -> R.string.photoedit_blend_normal
    Blend.MULTIPLY -> R.string.photoedit_blend_multiply
    Blend.SCREEN -> R.string.photoedit_blend_screen
    Blend.OVERLAY -> R.string.photoedit_blend_overlay
    Blend.SOFT_LIGHT -> R.string.photoedit_blend_soft_light
    Blend.LIGHTEN -> R.string.photoedit_blend_lighten
    Blend.DARKEN -> R.string.photoedit_blend_darken
    Blend.DIFFERENCE -> R.string.photoedit_blend_difference
    Blend.COLOR -> R.string.photoedit_blend_color
    Blend.LUMINOSITY -> R.string.photoedit_blend_luminosity
    // quelli dei file di altri programmi
    else -> R.string.photoedit_blend_other
}

internal val SaveFormat.label get() = when (this) {
    SaveFormat.PSD -> R.string.photoedit_format_psd
    SaveFormat.ORA -> R.string.photoedit_format_ora
    SaveFormat.PCRAFT -> R.string.photoedit_format_pcraft
    SaveFormat.PSB -> R.string.photoedit_format_psb
    SaveFormat.XCF -> R.string.photoedit_format_xcf
    SaveFormat.KRA -> R.string.photoedit_format_kra
    SaveFormat.JPG -> R.string.photoedit_format_jpg
    SaveFormat.PNG -> R.string.photoedit_format_png
    SaveFormat.WEBP -> R.string.photoedit_format_webp
}

internal val SaveFormat.detail get() = when (this) {
    SaveFormat.PSD -> R.string.photoedit_format_psd_detail
    SaveFormat.ORA -> R.string.photoedit_format_ora_detail
    SaveFormat.PCRAFT -> R.string.photoedit_format_pcraft_detail
    SaveFormat.PSB -> R.string.photoedit_format_psb_detail
    SaveFormat.XCF -> R.string.photoedit_format_xcf_detail
    SaveFormat.KRA -> R.string.photoedit_format_kra_detail
    SaveFormat.JPG -> R.string.photoedit_format_jpg_detail
    SaveFormat.PNG -> R.string.photoedit_format_png_detail
    SaveFormat.WEBP -> R.string.photoedit_format_webp_detail
}

internal val Lost.label get() = when (this) {
    Lost.TEXT -> R.string.photoedit_lost_text
    Lost.EFFECTS -> R.string.photoedit_lost_effects
    Lost.SMART -> R.string.photoedit_lost_smart
    Lost.SHAPES -> R.string.photoedit_lost_shapes
    Lost.ADJUSTMENTS -> R.string.photoedit_lost_adjustments
    Lost.BLENDING -> R.string.photoedit_lost_blending
    Lost.DEPTH -> R.string.photoedit_lost_depth
    Lost.COLORS -> R.string.photoedit_lost_colors
    Lost.CHANNELS -> R.string.photoedit_lost_channels
    Lost.LOOK -> R.string.photoedit_lost_look
    Lost.DAMAGED -> R.string.photoedit_lost_damaged
}

/** Un cursore col nome e il valore; due tocchi lo riportano a [zero], e vicino a quello si ferma da solo. */
@Composable
internal fun ValueSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, zero: Float, shown: (Float) -> String = { Formats.number(it.roundToInt().toLong()) }, onDone: () -> Unit, onChange: (Float) -> Unit) {
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    val text = shown(value)
    val reset = stringResource(R.string.photoedit_reset)
    Column(Modifier.pointerInput(Unit) {
        // prima del cursore, che i tocchi se li prende lui
        var last = 0L
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.uptimeMillis - last < viewConfiguration.doubleTapTimeoutMillis) {
                last = 0
                do {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    e.changes.forEach { it.consume() }
                } while (e.changes.any { it.pressed })
                change(zero)
                done()
            } else {
                var still = true
                do {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    if (e.changes.any { (it.position - down.position).getDistance() > viewConfiguration.touchSlop }) still = false
                } while (e.changes.any { it.pressed })
                last = if (still) down.uptimeMillis else 0
            }
        }
    }) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp)) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val near = (range.endInclusive - range.start) * 0.012f
        Slider(value.coerceIn(range), { change(if (abs(it - zero) < near) zero else it) }, Modifier.padding(horizontal = 20.dp).semantics {
            contentDescription = label
            stateDescription = text
            customActions = listOf(CustomAccessibilityAction(reset) { change(zero); done(); true })
        }, valueRange = range, onValueChangeFinished = { done() })
    }
}

/** Da -1 a 1 o da 0 a 1, mostrato in centesimi. */
@Composable
internal fun PartSlider(label: String, value: Float, onDone: () -> Unit, low: Float = -1f, zero: Float = 0f, onChange: (Float) -> Unit) =
    ValueSlider(label, value, low..1f, zero, { Formats.number((it * 100).roundToInt().toLong()) }, onDone) { onChange((it * 100).roundToInt() / 100f) }

/** Pastiglie una accanto all'altra, da scegliere una sola. */
@Composable
internal fun <T> Chips(all: List<T>, chosen: T, label: @Composable (T) -> String, modifier: Modifier = Modifier, onChoose: (T) -> Unit) =
    ChipRow(modifier.selectableGroup()) { for (x in all) FilterChip(x == chosen, { onChoose(x) }, { Text(label(x)) }, Modifier.heightIn(min = 48.dp)) }

@Composable
internal fun ChipRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) =
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically, content)

/** Una riga che spiega che cosa fa quello che c'è sotto. */
@Composable
internal fun Hint(text: String, icon: ImageVector? = null) = Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
    if (icon != null) Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
