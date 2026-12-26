package net.maxeo.casadoc.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.video.Framing
import net.maxeo.casadoc.video.PairBorder
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairShape
import kotlin.math.roundToInt

@Composable
internal fun PairLookOptions(
    look: PairLook,
    choose: (PairLook) -> Unit,
    adjust: (PairLook) -> Unit = choose,
    finish: () -> Unit = {},
) {
    if (look.layout == PairLayout.INSET) {
        PairHeading(R.string.pair_shape)
        PairChoices(PairShape.entries, look.shape, { choose(look.copy(shape = it)) }) { option ->
            val corner = if (option == PairShape.CIRCLE) 50 else (look.corner * 50).roundToInt()
            val shape = RoundedCornerShape(corner)
            val h = if (option == PairShape.TALL) 36.dp else 30.dp
            Box(Modifier.size(30.dp, h).clip(shape).background(MaterialTheme.colorScheme.primary))
            ChoiceText(when (option) {
                PairShape.TALL -> R.string.pair_tall
                PairShape.SQUARE -> R.string.pair_square
                PairShape.CIRCLE -> R.string.pair_circle
            })
        }
        if (look.shape != PairShape.CIRCLE) {
            PairSlider(R.string.pair_corners, look.corner, 0f..1f, { adjust(look.copy(corner = it)) }, finish)
        }
        PairSlider(R.string.pair_size, look.size, PairLook.MIN_SIZE..PairLook.MAX_SIZE, { adjust(look.copy(size = it)) }, finish)
        PairHeading(R.string.pair_border)
        PairChoices(PairBorder.entries, look.border, { choose(look.copy(border = it)) }) { option ->
            val ink = when (option) {
                PairBorder.NONE -> Color.Transparent
                PairBorder.WHITE -> Color.White
                PairBorder.ACCENT -> Color(PairLook.ACCENT)
            }
            val shape = MaterialTheme.shapes.extraSmall
            Box(Modifier.size(28.dp).background(Color(0xFF242931), shape).border(2.dp, ink, shape))
            ChoiceText(when (option) {
                PairBorder.NONE -> R.string.pair_border_none
                PairBorder.WHITE -> R.string.pair_border_white
                PairBorder.ACCENT -> R.string.pair_border_accent
            })
        }
    }
    if (look.layout == PairLayout.HALVES) {
        PairSlider(R.string.pair_split, look.split, PairLook.MIN_SPLIT..1 - PairLook.MIN_SPLIT, { adjust(look.copy(split = it).settled()) }, finish)
        // i giri interi già fatti restano: qui si sceglie solo l'angolo
        val turns = (look.tilt / 360).roundToInt() * 360f
        PairSlider(R.string.pair_tilt, look.tilt - turns, -180f..180f, { adjust(look.copy(tilt = turns + it).settled()) }, finish)
    }
    TextButton(onClick = { choose(look.copy(first = Framing(), other = Framing(), split = .5f, tilt = 0f)) }, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(stringResource(R.string.pair_center))
    }
}

@Composable
private fun PairHeading(id: Int) =
    Text(stringResource(id), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)

@Composable
private fun PairSlider(label: Int, value: Float, range: ClosedFloatingPointRange<Float>, change: (Float) -> Unit, finish: () -> Unit) {
    val name = stringResource(label)
    Text(name, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
    Slider(value, change, Modifier.fillMaxWidth().semantics { contentDescription = name }, valueRange = range, onValueChangeFinished = finish)
}

@Composable
private fun <T> PairChoices(all: List<T>, chosen: T, choose: (T) -> Unit, content: @Composable (T) -> Unit) =
    BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
        val columns = (maxWidth / (100.dp * LocalDensity.current.fontScale)).toInt().coerceIn(1, all.size)
        val cell = (maxWidth - 8.dp * (columns - 1)) / columns
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in all.chunked(columns)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (value in row) {
                    val shape = MaterialTheme.shapes.medium
                    val highlight = if (value == chosen) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape) else Modifier
                    Column(
                        Modifier.width(cell).heightIn(min = 48.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .then(highlight).selectable(value == chosen, role = Role.RadioButton) { choose(value) }.padding(8.dp),
                        Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally,
                    ) { content(value) }
                }
            }
        }
    }

@Composable
private fun ChoiceText(id: Int) =
    Text(stringResource(id), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium)
