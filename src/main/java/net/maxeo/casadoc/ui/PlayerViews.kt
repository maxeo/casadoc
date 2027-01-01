package net.maxeo.casadoc.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import net.maxeo.casadoc.ui.window.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import net.maxeo.casadoc.R
import net.maxeo.casadoc.audio.AudioPlayer
import net.maxeo.casadoc.audio.Listening
import net.maxeo.casadoc.audio.PlayerState
import net.maxeo.casadoc.audio.RecordingState
import net.maxeo.casadoc.audio.Recordings
import net.maxeo.casadoc.format.clock
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.media.SpeedScale

/** Il secondo a cui è il lettore, riletto dieci volte al secondo finché la schermata si vede. */
@Composable
fun rememberPosition(player: Listening, key: String?): State<Double> {
    val owner = LocalLifecycleOwner.current
    return produceState(player.position(), player, key) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = player.position()
                delay(100)
            }
        }
    }
}

/** Un tratto della barra col colore di chi parla. */
class Segment(val start: Double, val end: Double, val color: Color)

/** La barra dell'audio: si trascina e l'audio ci va quando si lascia; sotto, i colori di chi parla. Con [wave] è la forma del suono. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SeekBar(position: Double, duration: Double, onSeek: (Double) -> Unit, modifier: Modifier = Modifier, segments: List<Segment> = emptyList(), label: String = stringResource(R.string.audio_position), wave: FloatArray? = null, onDrag: (Double?) -> Unit = {}) {
    var dragged by remember { mutableStateOf<Float?>(null) }
    val length = duration.toFloat().coerceAtLeast(0.1f)
    val value = (dragged ?: position.toFloat()).coerceIn(0f, length)
    val accent = MaterialTheme.colorScheme.primary
    val rail = MaterialTheme.colorScheme.surfaceContainerHighest
    val card = MaterialTheme.colorScheme.surfaceContainer
    Slider(
        value, {
            dragged = it
            onDrag(it.toDouble())
        },
        modifier.semantics {
            contentDescription = label
            stateDescription = tr(R.string.common_position_text, clock(value.toDouble()), clock(duration))
        },
        valueRange = 0f..length,
        onValueChangeFinished = {
            dragged?.let { onSeek(it.toDouble()) }
            dragged = null
            onDrag(null)
        },
        thumb = { if (wave != null) Box(Modifier.width(3.dp).height(64.dp).background(accent, CircleShape)) else Box(Modifier.size(20.dp).background(card, CircleShape).padding(2.dp).background(accent, CircleShape)) },
        track = {
            if (wave != null) Canvas(Modifier.fillMaxWidth().height(64.dp)) {
                val step = size.width / wave.size
                wave.forEachIndexed { i, x ->
                    val h = (x * size.height).coerceAtLeast(3.dp.toPx())
                    drawRoundRect(if ((i + 0.5f) / wave.size <= value / length) accent else accent.copy(alpha = 0.3f), Offset(i * step, (size.height - h) / 2), Size(step * 0.62f, h), CornerRadius(step))
                }
            } else Canvas(Modifier.fillMaxWidth().height(if (segments.isEmpty()) 6.dp else 10.dp).clip(CircleShape)) {
                drawRect(rail)
                for (s in segments) {
                    val from = (s.start / length).toFloat() * size.width
                    val to = (s.end / length).toFloat() * size.width
                    // sempre almeno un filo, e uno spazio fra un intervento e l'altro
                    drawRect(s.color.copy(alpha = 0.5f), Offset(from, 0f), Size((to - from - 1.dp.toPx()).coerceAtLeast(1.dp.toPx()), size.height))
                }
                val done = value / length * size.width
                if (segments.isEmpty()) drawRoundRect(accent, size = Size(done, size.height), cornerRadius = CornerRadius(size.height / 2))
                else drawRect(accent.copy(alpha = 0.9f), Offset(0f, size.height * 0.62f), Size(done, size.height * 0.38f))
            }
        },
    )
}

@Composable
fun SkipButton(forward: Boolean, seconds: Int = 15, onClick: () -> Unit) {
    IconButton(onClick, Modifier.size(52.dp)) {
        Box(contentAlignment = Alignment.Center) {
            Icon(Icons.Skip, pluralStringResource(if (forward) R.plurals.audio_skip_forward else R.plurals.audio_skip_back, seconds, seconds), Modifier.size(32.dp).scale(if (forward) 1f else -1f, 1f), MaterialTheme.colorScheme.onSurface)
            // il numero fa parte del disegno: non cresce col carattere del telefono
            val small = with(androidx.compose.ui.platform.LocalDensity.current) { 10.dp.toSp() }
            Text("$seconds", Modifier.clearAndSetSemantics { }.padding(top = 1.dp), fontSize = small, lineHeight = small, fontWeight = FontWeight.Bold, letterSpacing = 0.sp)
        }
    }
}

@Composable
fun PlayButton(playing: Boolean, size: Dp, waiting: Boolean = false, label: String = stringResource(R.string.audio_play), onClick: () -> Unit) {
    FilledIconButton(onClick, Modifier.size(size), colors = IconButtonDefaults.filledIconButtonColors(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary)) {
        if (waiting) CircularProgressIndicator(Modifier.size(size * 0.46f).semantics { contentDescription = tr(R.string.audio_preparing) }, MaterialTheme.colorScheme.onPrimary, 3.dp)
        else Icon(if (playing) Icons.Pause else Icons.Play, if (playing) stringResource(R.string.audio_pause) else label, Modifier.size(size * 0.46f))
    }
}

/** La velocità; toccandola si apre il foglio per sceglierla. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpeedButton(speed: Float, onChange: (Float) -> Unit) {
    var open by remember { mutableStateOf(false) }
    TextButton({ open = true }, Modifier.heightIn(min = 48.dp).widthIn(min = 60.dp).semantics { contentDescription = tr(R.string.audio_speed_value, speedLabel(speed)) }) {
        Text(speedLabel(speed), style = MaterialTheme.typography.titleMedium)
    }
    if (open) ModalBottomSheet({ open = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
            SheetTitle(stringResource(R.string.audio_speed))
            SpeedPicker(speed, SpeedScale.VOICE, onChange)
        }
    }
}

/** Barra, tempi e comandi dell'audio caricato. */
@Composable
fun PlayerControls(player: Listening, state: PlayerState, position: Double, segments: List<Segment> = emptyList(), compact: Boolean = false) {
    var dragging by remember { mutableStateOf<Double?>(null) }
    if (state.failed) {
        Text(stringResource(R.string.audio_unplayable), Modifier.padding(vertical = 12.dp), MaterialTheme.colorScheme.error)
        return
    }
    val at = dragging ?: position
    val times = @Composable {
        Text(clock(at), Modifier.widthIn(min = 44.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
    val total = @Composable { Text(clock(state.duration), Modifier.widthIn(min = 44.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge, maxLines = 1) }
    if (compact) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        SkipButton(false) { player.skip(-AudioPlayer.SKIP) }
        PlayButton(state.playing, 48.dp, waiting = state.waiting, onClick = player::toggle)
        SkipButton(true) { player.skip(AudioPlayer.SKIP) }
        times()
        SeekBar(position, state.duration, player::seek, Modifier.weight(1f), segments) { dragging = it }
        total()
        SpeedButton(state.speed, player::setSpeed)
    } else Column {
        SeekBar(position, state.duration, player::seek, Modifier.fillMaxWidth(), segments) { dragging = it }
        Box(Modifier.fillMaxWidth()) {
            Column(Modifier.align(Alignment.CenterStart)) {
                times()
                total()
            }
            Row(Modifier.align(Alignment.Center), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                SkipButton(false) { player.skip(-AudioPlayer.SKIP) }
                PlayButton(state.playing, 58.dp, waiting = state.waiting, onClick = player::toggle)
                SkipButton(true) { player.skip(AudioPlayer.SKIP) }
            }
            Box(Modifier.align(Alignment.CenterEnd)) { SpeedButton(state.speed, player::setSpeed) }
        }
    }
}

// ---------------------------------------------------------------- registrazione

/** La registrazione in corso: tempo, livello del microfono, pausa e fine; con [ask] alla fine si chiede il nome. Da un browser si vede soltanto che c'è. */
@Composable
fun RecorderBar(recordings: Recordings, state: RecordingState, modifier: Modifier = Modifier, ask: Boolean = false) {
    val reserved = LocalReserved.current
    val levels = remember { mutableStateListOf<Float>().apply { repeat(BARS) { add(0f) } } }
    var elapsed by remember { mutableLongStateOf(state.elapsed()) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(state) {
        elapsed = state.elapsed()
        if (!state.paused) owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                elapsed = state.elapsed()
                levels.removeAt(0)
                levels.add(if (reserved == null) 0f else recordings.level())
                delay(100)
            }
        }
    }
    val red = MaterialTheme.colorScheme.error
    Surface(modifier.fillMaxWidth(), MaterialTheme.shapes.large, MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer) {
        Row(Modifier.padding(start = 18.dp, end = 10.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) { }) {
                Row(Modifier, Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
                    Dot(red, !state.paused)
                    Text(clock(elapsed / 1000.0), style = MaterialTheme.typography.titleLarge)
                    Canvas(Modifier.weight(1f).height(26.dp)) {
                        val step = size.width / BARS
                        levels.forEachIndexed { i, x ->
                            // la voce sta quasi tutta in basso: la radice la rende visibile
                            val h = (kotlin.math.sqrt(x) * size.height).coerceIn(3.dp.toPx(), size.height)
                            drawRoundRect(red.copy(alpha = if (state.paused) 0.35f else 0.8f), Offset(i * step, (size.height - h) / 2), Size(step * 0.55f, h), CornerRadius(step))
                        }
                    }
                }
                Text(if (state.paused) stringResource(R.string.audio_recording_paused_title, state.title) else state.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (reserved == null) return@Row
            FilledTonalIconButton({ recordings.togglePause(reserved) }, Modifier.size(50.dp), colors = IconButtonDefaults.filledTonalIconButtonColors(red.copy(alpha = 0.16f), MaterialTheme.colorScheme.onErrorContainer)) {
                Icon(if (state.paused) Icons.Mic else Icons.Pause, if (state.paused) stringResource(R.string.audio_recording_resume) else stringResource(R.string.audio_recording_pause), Modifier.size(24.dp))
            }
            FilledIconButton({ recordings.stop(reserved, ask) }, Modifier.size(50.dp), colors = IconButtonDefaults.filledIconButtonColors(red, MaterialTheme.colorScheme.onError)) {
                Icon(Icons.Stop, stringResource(R.string.audio_recording_stop), Modifier.size(24.dp))
            }
        }
    }
}

private const val BARS = 26

@Composable
private fun Dot(color: Color, blinking: Boolean) {
    val alpha = if (!blinking) 0.5f else rememberInfiniteTransition(label = "spia").animateFloat(1f, 0.25f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "spia").value
    Box(Modifier.width(11.dp).height(11.dp).alpha(alpha).background(color, CircleShape))
}
