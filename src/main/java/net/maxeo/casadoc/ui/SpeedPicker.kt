package net.maxeo.casadoc.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import net.maxeo.casadoc.R
import net.maxeo.casadoc.media.SpeedScale
import kotlin.math.roundToInt

/**
 * La scelta della velocità, uguale per tutti i lettori: il valore con − e +, il cursore, e una riga di velocità pronte. Con [live] cambia già mentre si trascina
 * il cursore; se no solo quando lo si lascia.
 */
@Composable
fun SpeedPicker(speed: Float, scale: SpeedScale, onChange: (Float) -> Unit, live: Boolean = true) {
    var shown by remember { mutableFloatStateOf(speed) }
    var waiting by remember { mutableStateOf(false) }
    val change by rememberUpdatedState(onChange)
    val now by rememberUpdatedState(speed)
    fun apply() {
        if (waiting && shown != now) change(shown)
        waiting = false
    }
    LaunchedEffect(speed) { if (!waiting) shown = speed }
    // la voce per cambiare velocità ricomincia la frase: mentre si trascina o si tocca più volte si aspetta un momento
    LaunchedEffect(shown, waiting) {
        if (!waiting || !live) return@LaunchedEffect
        delay(PAUSE)
        apply()
    }
    DisposableEffect(Unit) { onDispose(::apply) }
    fun choose(x: Float) {
        if (x == shown) return
        shown = x
        waiting = true
    }
    val value = @Composable { modifier: Modifier -> Value(shown, scale, modifier) {
        choose(scale.next(shown, it))
        if (!live) apply()
    } }
    val slider = @Composable { modifier: Modifier -> SpeedSlider(shown, scale, modifier, ::apply, ::choose) }
    val window = LocalConfiguration.current
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        // in orizzontale non c'è altezza: il cursore va di fianco
        if (window.screenHeightDp < 480 && window.screenWidthDp >= 560) Row(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
            value(Modifier)
            slider(Modifier.weight(1f))
        } else {
            value(Modifier.fillMaxWidth().padding(horizontal = 24.dp))
            slider(Modifier.fillMaxWidth().padding(horizontal = 24.dp))
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 24.dp), Arrangement.spacedBy(6.dp)) {
            for (x in scale.ready) {
                val here = remember { BringIntoViewRequester() }
                if (x == shown) LaunchedEffect(Unit) { here.bringIntoView() }
                FilterChip(x == shown, {
                    choose(x)
                    apply()
                }, { Text(speedLabel(x), Modifier.padding(vertical = 10.dp), style = MaterialTheme.typography.titleMedium, maxLines = 1) }, Modifier.bringIntoViewRequester(here))
            }
        }
    }
}

@Composable
private fun Value(speed: Float, scale: SpeedScale, modifier: Modifier, onStep: (Int) -> Unit) =
    Row(modifier, Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        StepButton(Icons.Minus, stringResource(R.string.audio_slower), speed, speed > scale.stops.first()) { onStep(-1) }
        val style = MaterialTheme.typography.displaySmall
        // largo quanto il valore più lungo: i pulsanti non si spostano sotto il dito
        Box(contentAlignment = Alignment.Center) {
            Text(speedLabel(1.25f), Modifier.clearAndSetSemantics { }.alpha(0f), style = style, maxLines = 1)
            Text(speedLabel(speed), style = style, maxLines = 1, textAlign = TextAlign.Center)
        }
        StepButton(Icons.Add, stringResource(R.string.audio_faster), speed, speed < scale.max) { onStep(1) }
    }

@Composable
private fun StepButton(icon: ImageVector, label: String, speed: Float, enabled: Boolean, onClick: () -> Unit) {
    val now = stringResource(R.string.audio_speed_words, speedNumber(speed))
    FilledTonalIconButton(onClick, Modifier.size(56.dp).semantics { stateDescription = now }, enabled) { Icon(icon, label, Modifier.size(26.dp)) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SpeedSlider(speed: Float, scale: SpeedScale, modifier: Modifier, onDone: () -> Unit, onChoose: (Float) -> Unit) = Column(modifier) {
    val colors = MaterialTheme.colorScheme
    val last = scale.stops.lastIndex
    val at = scale.indexOf(speed)
    val label = stringResource(R.string.audio_speed)
    val now = stringResource(R.string.audio_speed_words, speedNumber(speed))
    Slider(
        at.toFloat(), { onChoose(scale.stops[it.roundToInt()]) },
        Modifier.fillMaxWidth().semantics {
            contentDescription = label
            stateDescription = now
        },
        valueRange = 0f..last.toFloat(), steps = last - 1, onValueChangeFinished = onDone,
        thumb = { Box(Modifier.size(THUMB).background(colors.primary, CircleShape)) },
        track = {
            Canvas(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape)) {
                drawRect(colors.surfaceContainerHighest)
                drawRect(colors.primary, size = Size(size.width * at / last, size.height))
            }
        },
    )
    // le tacche ogni quarto, più lunghe quelle intere, che hanno anche il numero
    val whole = scale.stops.indices.filter { scale.stops[it] % 1f == 0f }
    val inset = Modifier.fillMaxWidth().padding(horizontal = THUMB / 2)
    Canvas(inset.height(8.dp)) {
        for ((i, x) in scale.stops.withIndex()) if (x % 0.25f == 0f) {
            val left = size.width * i / last
            drawLine(colors.outline, Offset(left, 0f), Offset(left, if (i in whole) size.height else size.height / 2), 1.5.dp.toPx())
        }
    }
    Layout({ for (i in whole) Text("${scale.stops[i].toInt()}", color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium) }, inset.clearAndSetSemantics { }) { all, c ->
        val numbers = all.map { it.measure(Constraints()) }
        layout(c.maxWidth, numbers.maxOf { it.height }) {
            numbers.forEachIndexed { n, p -> p.place(c.maxWidth * whole[n] / last - p.width / 2, 0) }
        }
    }
}

private val THUMB = 24.dp
private const val PAUSE = 250L
