package net.maxeo.casadoc.ui.camera

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.camera.Manual
import net.maxeo.casadoc.camera.ManualLimits
import net.maxeo.casadoc.camera.White
import net.maxeo.casadoc.camera.fraction
import net.maxeo.casadoc.camera.isoSteps
import net.maxeo.casadoc.camera.timeSteps
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.ui.Icons

private enum class Knob(val label: Int, val detail: Int) {
    ISO(R.string.cam_iso, R.string.cam_iso_detail),
    TIME(R.string.cam_time, R.string.cam_time_detail),
    WHITE(R.string.cam_white, R.string.cam_white_detail),
    FOCUS(R.string.cam_focus, R.string.cam_focus_detail),
}

private val White.label get() = when (this) {
    White.AUTO -> R.string.cam_auto
    White.LAMP -> R.string.cam_white_lamp
    White.NEON -> R.string.cam_white_neon
    White.SUN -> R.string.cam_white_sun
    White.CLOUDS -> R.string.cam_white_clouds
    White.SHADE -> R.string.cam_white_shade
}

/** I comandi manuali, sotto l'immagine e non davanti: si sceglie quale regolare, e l'effetto si vede subito. */
@Composable
internal fun ManualPanel(c: CameraController, modifier: Modifier = Modifier) {
    val limits = c.manualLimits.takeIf { c.manualOpen } ?: return
    val knobs = Knob.entries.filter {
        when (it) {
            Knob.ISO -> limits.iso != null
            Knob.TIME -> limits.time != null
            Knob.WHITE -> limits.whites.size > 1
            Knob.FOCUS -> limits.nearest > 0
        }
    }
    var chosen by remember { mutableStateOf(knobs.first()) }
    val knob = chosen.takeIf { it in knobs } ?: knobs.first()
    Column(modifier.widthIn(max = 560.dp).fillMaxWidth().padding(vertical = 4.dp).background(Shade, RoundedCornerShape(18.dp))
        .verticalScroll(rememberScrollState()).padding(start = 12.dp, bottom = 8.dp)) {
        val title = stringResource(R.string.cam_manual)
        // con il carattere grande la riga del titolo toglierebbe il posto ai valori: la chiusura sta accanto alle pastiglie
        val large = LocalDensity.current.fontScale > 1.3f
        val close = @Composable { IconButton({ c.manualOpen = false }) { Icon(Icons.Close, stringResource(R.string.common_close), Modifier.size(20.dp), Color.White) } }
        if (!large) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f).semantics { heading() }, Color.White, style = MaterialTheme.typography.titleSmall)
            close()
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).semantics { if (large) paneTitle = title }.selectableGroup().horizontalScroll(rememberScrollState()).padding(end = 12.dp), Arrangement.spacedBy(6.dp)) {
                for (k in knobs) Pill(stringResource(R.string.cam_said, stringResource(k.label), shown(k, c.manual)), active = k == knob, enabled = c.free, onClick = { chosen = k }, single = true)
            }
            if (large) close()
        }
        Text(stringResource(knob.detail), Modifier.padding(end = 12.dp, top = 2.dp, bottom = 2.dp), Color.White.copy(alpha = .85f), style = MaterialTheme.typography.bodySmall)
        Values(c, knob, limits)
    }
}

@Composable
private fun shown(knob: Knob, now: Manual): String = when (knob) {
    Knob.ISO -> now.iso?.let { Formats.number(it.toDouble(), 0) }
    Knob.TIME -> now.time?.let { time(it) }
    Knob.WHITE -> stringResource(now.white.label)
    Knob.FOCUS -> now.focus?.let { distance(it) }
} ?: stringResource(R.string.cam_auto)

@Composable
private fun time(ns: Long) = fraction(ns)?.let { stringResource(R.string.cam_time_part, it) } ?: Formats.duration(ns / 1_000_000_000)

/** Le diottrie sono l'inverso dei metri. */
@Composable
private fun distance(focus: Float) = if (focus < .1f) stringResource(R.string.cam_focus_far)
    else if (focus > 1) stringResource(R.string.cam_focus_cm, Formats.number(100.0 / focus, 0)) else stringResource(R.string.cam_focus_m, Formats.number(1.0 / focus, 1))

@Composable
private fun Values(c: CameraController, knob: Knob, limits: ManualLimits) = key(knob) {
    val now = c.manual
    Row(Modifier.fillMaxWidth().selectableGroup().then(if (knob == Knob.FOCUS) Modifier else Modifier.horizontalScroll(rememberScrollState())).padding(end = 12.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        @Composable fun value(text: String, on: Boolean, next: Manual) = Pill(text, active = on, enabled = c.free, zoom = true, onClick = { c.manual(next) }, single = true)
        val auto = stringResource(R.string.cam_auto)
        when (knob) {
            Knob.ISO -> {
                value(auto, now.iso == null, now.copy(iso = null))
                for (iso in isoSteps(limits.iso!!)) value(Formats.number(iso.toDouble(), 0), now.iso == iso, now.copy(iso = iso))
            }
            Knob.TIME -> {
                value(auto, now.time == null, now.copy(time = null))
                for (t in timeSteps(limits.time!!, c.longestTime)) value(time(t), now.time == t, now.copy(time = t))
            }
            Knob.WHITE -> for (w in limits.whites) value(stringResource(w.label), now.white == w, now.copy(white = w))
            Knob.FOCUS -> {
                value(auto, now.focus == null, now.copy(focus = null))
                val name = stringResource(R.string.cam_focus)
                val at = now.focus?.let { distance(it) } ?: auto
                // i vicini sono molti di più: la radice dà a tutti lo stesso spazio
                val part = 1 - kotlin.math.sqrt((now.focus ?: 0f) / limits.nearest)
                Text(stringResource(R.string.cam_focus_near), color = Color.White, style = MaterialTheme.typography.labelMedium)
                Slider(part, { c.manual(now.copy(focus = (1 - it) * (1 - it) * limits.nearest)) }, Modifier.weight(1f).heightIn(min = 48.dp)
                    .semantics { contentDescription = name; stateDescription = at }, c.free,
                    colors = SliderDefaults.colors(Color.White, Glow, inactiveTrackColor = Color.White.copy(alpha = .3f)))
                Text(stringResource(R.string.cam_focus_far), color = Color.White, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
