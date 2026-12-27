package net.maxeo.casadoc.ui.camera

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import net.maxeo.casadoc.R
import net.maxeo.casadoc.camera.CameraTool
import net.maxeo.casadoc.camera.PhotoFormat
import net.maxeo.casadoc.camera.PhotoMode
import net.maxeo.casadoc.camera.Steady
import net.maxeo.casadoc.ui.Icons

internal val FlashIcon = Icons.stroke("Flash", "M13 2 4 14h7l-1 8 10-12h-7z")
internal val FlashOffIcon = Icons.stroke("FlashOff", "M13 2 9 8m5 2h6l-3 4m-3 3-4 5 1-8H4l2-3M3 3l18 18")
internal val Flip = Icons.stroke("Flip", "M4 9a8 8 0 0 1 14-3l2 2M20 3v5h-5M20 15a8 8 0 0 1-14 3l-2-2M4 21v-5h5")
internal val Spark = Icons.stroke("Spark", "M12 3l2 6 6 2-6 2-2 6-2-6-6-2 6-2zM19 3v4M17 5h4")
internal val FormatIcon = Icons.stroke("PhotoFormat", "M5 5h14q2 0 2 2v10q0 2-2 2H5q-2 0-2-2V7q0-2 2-2zM7 12V9h3M17 12v3h-3")
internal val QualityIcon = Icons.stroke("VideoQuality", "M5 5h14q2 0 2 2v10q0 2-2 2H5q-2 0-2-2V7q0-2 2-2zM7 9v6M7 12h4M11 9v6M14 9v6h1a3 3 0 0 0 0-6z")
private val RulesIcon = Icons.stroke("Rules", "M4 4h16v16H4zM9.300 4v16M14.700 4v16M4 9.300h16M4 14.700h16")
private val LevelIcon = Icons.stroke("Level", "M2 12h5M17 12h5M16 12a4 4 0 1 1-8 0 4 4 0 1 1 8 0M12 5v1M12 18v1")
private val SlowZoomIcon = Icons.stroke("SlowZoom", "M17 10a7 7 0 1 1-14 0 7 7 0 0 1 14 0Zm-2 5 6 6M10 6.500V10l2.500 1.500")
private val MirrorIcon = Icons.stroke("Mirror", "M12 3v18M9 7v10H3zM15 7v10h6z")
private val ModeIcon = Icons.stroke("PhotoMode", "M20 14.500A8.500 8.500 0 1 1 9.500 4 7 7 0 0 0 20 14.500ZM17 3v4M15 5h4")
private val SpeedIcon = Icons.stroke("VideoSpeed", "M4 18a9 9 0 1 1 16 0M12 14l4-5M12 13a1 1 0 1 0 0 2 1 1 0 0 0 0-2")
private val ManualIcon = Icons.stroke("Manual", "M4 7h9M17 7h3M4 17h3M11 17h9M15 5a2 2 0 1 0 0 4 2 2 0 0 0 0-4M9 15a2 2 0 1 0 0 4 2 2 0 0 0 0-4")
private val FullIcon = Icons.stroke("FullSize", "M4 9V4h5M15 4h5v5M20 15v5h-5M9 20H4v-5M9 9h6v6H9z")
internal val ShotIcon = Icons.stroke("Shot", "M4 8h3l2-3h6l2 3h3v11H4zM12 10a3.500 3.500 0 1 0 0 7 3.500 3.500 0 0 0 0-7")
private val SteadyIcon = Icons.stroke("Steady", "M8 7h8q1 0 1 1v8q0 1-1 1H8q-1 0-1-1V8q0-1 1-1zM4 9q-2 3 0 6M20 9q2 3 0 6")

/** Le scritte in evidenza sul nero: la stessa tinta del cerchio del fuoco. */
internal val Glow = Color(0xFFFBE3B0)
internal val Shade = Color.Black.copy(alpha = .64f)

internal val CameraTool.icon get() = when (this) {
    CameraTool.MODE -> ModeIcon
    CameraTool.SPEED -> SpeedIcon
    CameraTool.MANUAL -> ManualIcon
    CameraTool.FULL -> FullIcon
    CameraTool.LOCK -> Icons.Lock
    CameraTool.TIMER -> Icons.Clock
    CameraTool.GRID -> RulesIcon
    CameraTool.LEVEL -> LevelIcon
    CameraTool.SLOW_ZOOM -> SlowZoomIcon
    CameraTool.MIRROR -> MirrorIcon
    CameraTool.STEADY -> SteadyIcon
}

internal val CameraTool.label get() = when (this) {
    CameraTool.MODE -> R.string.cam_mode
    CameraTool.SPEED -> R.string.cam_speed
    CameraTool.MANUAL -> R.string.cam_manual
    CameraTool.FULL -> R.string.cam_full
    CameraTool.LOCK -> R.string.cam_tool_lock
    CameraTool.TIMER -> R.string.cam_timer
    CameraTool.GRID -> R.string.cam_grid
    CameraTool.LEVEL -> R.string.cam_level
    CameraTool.SLOW_ZOOM -> R.string.cam_slow_zoom
    CameraTool.MIRROR -> R.string.cam_mirror
    CameraTool.STEADY -> R.string.cam_steady
}

internal val CameraTool.detail get() = when (this) {
    CameraTool.MODE -> R.string.cam_mode_detail
    CameraTool.SPEED -> R.string.cam_speed_detail
    CameraTool.MANUAL -> R.string.cam_manual_detail
    CameraTool.FULL -> R.string.cam_full_detail
    CameraTool.LOCK -> R.string.cam_tool_lock_detail
    CameraTool.TIMER -> R.string.cam_timer_detail
    CameraTool.GRID -> R.string.cam_grid_detail
    CameraTool.LEVEL -> R.string.cam_level_detail
    CameraTool.SLOW_ZOOM -> R.string.cam_slow_zoom_detail
    CameraTool.MIRROR -> R.string.cam_mirror_detail
    CameraTool.STEADY -> R.string.cam_steady_detail
}

internal val Steady.label get() = when (this) {
    Steady.OFF -> R.string.office_off
    Steady.ON -> R.string.office_on
    Steady.STRONG -> R.string.cam_steady_strong
}

internal val PhotoMode.label get() = when (this) {
    PhotoMode.NORMAL -> R.string.cam_normal
    PhotoMode.NIGHT -> R.string.cam_night
    PhotoMode.HDR -> R.string.cam_hdr
    PhotoMode.PORTRAIT -> R.string.cam_portrait
}

internal val PhotoMode.detail get() = when (this) {
    PhotoMode.NORMAL -> R.string.cam_normal_detail
    PhotoMode.NIGHT -> R.string.cam_night_detail
    PhotoMode.HDR -> R.string.cam_hdr_detail
    PhotoMode.PORTRAIT -> R.string.cam_portrait_detail
}

internal val PhotoFormat.label get() = when (this) {
    PhotoFormat.CLASSIC -> R.string.cam_four_three
    PhotoFormat.WIDE -> R.string.cam_widescreen
    PhotoFormat.SQUARE -> R.string.cam_square
}

/** Com'è adesso un comando del pannello. */
@Composable
internal fun CameraController.state(tool: CameraTool): String = when (tool) {
    CameraTool.MODE -> stringResource(mode.label)
    CameraTool.SPEED -> name(speed)
    CameraTool.MANUAL -> if (manual.any) onOff(true) else stringResource(R.string.cam_auto)
    CameraTool.FULL -> onOff(full)
    CameraTool.LOCK -> onOff(locked)
    CameraTool.TIMER -> seconds(timer)
    CameraTool.GRID -> onOff(grid)
    CameraTool.LEVEL -> onOff(level)
    CameraTool.SLOW_ZOOM -> seconds(zoomSeconds)
    CameraTool.MIRROR -> onOff(mirror)
    CameraTool.STEADY -> stringResource(steadyNow.label)
}

@Composable
internal fun onOff(on: Boolean) = stringResource(if (on) R.string.office_on else R.string.office_off)

/** Un comando di ogni giorno. [spoken] sostituisce il nome per TalkBack quando un tocco fa una cosa precisa. */
internal class Command(
    val icon: ImageVector, val name: String, val state: String?, val active: Boolean = false, val enabled: Boolean = true, val faded: Boolean = false,
    val spoken: String? = null, val level: Float? = null, val holdLabel: String? = null, val onHold: (() -> Unit)? = null, val onClick: () -> Unit,
)

/** I comandi in fila, l'ultimo sempre in vista: gli altri scorrono se non ci stanno. */
@Composable
internal fun CommandBar(commands: List<Command>, vertical: Boolean, modifier: Modifier = Modifier) {
    val scale = LocalDensity.current.fontScale.coerceIn(1f, 2f)
    if (vertical) Column(modifier.width(80.dp * scale.coerceAtMost(1.5f)).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { for (c in commands.dropLast(1)) CommandButton(c, Modifier.fillMaxWidth()) }
        CommandButton(commands.last(), Modifier.fillMaxWidth())
    } else BoxWithConstraints(modifier.fillMaxWidth(), Alignment.Center) {
        val least = 56.dp * scale
        val fits = maxWidth >= least * commands.size
        Row(Modifier.widthIn(max = if (fits) 96.dp * scale * commands.size else Dp.Unspecified), verticalAlignment = Alignment.Top) {
            if (fits) for (c in commands) CommandButton(c, Modifier.weight(1f))
            else {
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) { for (c in commands.dropLast(1)) CommandButton(c, Modifier.width(least + 10.dp)) }
                CommandButton(commands.last(), Modifier.width(least))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CommandButton(c: Command, modifier: Modifier) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier.padding(horizontal = 1.dp).clip(shape).background(if (c.active) Color.White.copy(alpha = .2f) else Color.Transparent)
            .combinedClickable(c.enabled, role = Role.Button, onLongClickLabel = c.holdLabel, onLongClick = c.onHold, onClick = c.onClick)
            .clearAndSetSemantics {
                contentDescription = c.spoken ?: c.name
                if (c.state != null) stateDescription = c.state
                role = Role.Button
                if (!c.enabled) disabled()
                onClick { c.onClick(); true }
                c.onHold?.let { hold -> onLongClick(c.holdLabel) { hold(); true } }
            }
            .alpha(if (c.enabled && !c.faded) 1f else .5f).heightIn(min = 56.dp).padding(horizontal = 1.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(c.icon, null, Modifier.size(22.dp), if (c.active) Glow else Color.White)
        Fitted(c.name, Color.White, FontWeight.Normal)
        if (c.state != null) Fitted(c.state, if (c.active) Glow else Color.White.copy(alpha = .8f), FontWeight.SemiBold)
        if (c.level != null) VolumeBar(c.level)
    }
}

/** Una scritta corta che sta sempre nel suo posto: va a capo fra le parole e, se non basta, rimpicciolisce. */
@Composable
internal fun Fitted(text: String, color: Color, weight: FontWeight) = BasicText(
    text, style = TextStyle(color, 11.sp, weight, textAlign = TextAlign.Center, lineHeight = 13.sp),
    maxLines = if (' ' in text) 2 else 1, overflow = TextOverflow.Ellipsis, autoSize = TextAutoSize.StepBased(8.sp, 11.sp, .5.sp),
)

@Composable
private fun VolumeBar(level: Float) = Box(Modifier.padding(top = 2.dp).size(34.dp, 4.dp).clip(CircleShape).background(Color.White.copy(alpha = .3f))) {
    Box(Modifier.fillMaxHeight().fillMaxWidth(level.coerceIn(0f, 1f)).background(Color(0xFF6DE789)))
}

/** Le scelte del pannello che cambiano il risultato, scritte sull'immagine: un tocco le toglie. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Marks(c: CameraController, modifier: Modifier = Modifier) {
    val marks = c.marks
    if (marks.isEmpty() && c.exposure == 0) return
    FlowRow(modifier.padding(4.dp), Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
        for (tool in marks) {
            val name = stringResource(tool.label)
            val text = if (tool == CameraTool.SPEED || tool == CameraTool.MODE) c.state(tool)
                else if (tool in listOf(CameraTool.LOCK, CameraTool.MIRROR, CameraTool.MANUAL, CameraTool.FULL)) name else stringResource(R.string.cam_said, name, c.state(tool))
            Pill(text, tool.icon, enabled = c.free && c.changeable(tool), description = stringResource(R.string.cam_remove, text), onClick = { c.clear(tool) }, removes = true)
        }
        if (c.exposure != 0) {
            val text = stringResource(R.string.cam_said, stringResource(R.string.video_brightness), stops(c.exposureStops))
            Pill(text, Sun, enabled = c.free, description = stringResource(R.string.cam_remove, text), onClick = { c.expose(0) }, removes = true)
        }
    }
}

/** Per un attimo, al centro: il nome della scelta appena fatta e com'è adesso. */
@Composable
internal fun SaidLabel(c: CameraController, modifier: Modifier) {
    val said = c.said
    var last by remember { mutableStateOf("") }
    if (said != null) last = said.text
    LaunchedEffect(said) {
        if (said != null) {
            delay(1_400)
            c.said = null
        }
    }
    val alpha by animateFloatAsState(if (said == null) 0f else 1f)
    // la regione resta anche vuota: TalkBack legge quello che cambia, non quello che compare
    Box(modifier.semantics { liveRegion = LiveRegionMode.Polite; contentDescription = said?.text.orEmpty() }) {
        if (alpha > 0f) Text(last, Modifier.alpha(alpha).background(Color.Black.copy(alpha = .72f), CircleShape).padding(horizontal = 20.dp, vertical = 10.dp)
            .clearAndSetSemantics {}, Color.White, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }
}

/** Foto o video, quando non è già deciso. [narrow]: di traverso le due scritte stanno in fila anche col carattere grande. */
@Composable
internal fun ModeSwitch(c: CameraController, narrow: Boolean) {
    if (!c.canSwitch) return
    // le due scritte restano uguali: se una deve rimpicciolire, lo fanno entrambe
    val most = if (narrow && LocalDensity.current.fontScale > 1.3f) 10.sp else 14.sp
    Row(Modifier.selectableGroup()) {
        for (video in listOf(false, true)) {
            val on = video != c.photo
            val size = if (narrow) Modifier.width(70.dp).heightIn(min = 48.dp) else Modifier.sizeIn(minWidth = 72.dp, minHeight = 48.dp)
            Box(Modifier.clip(CircleShape).selectable(on, c.canSwitchNow, Role.Tab) { c.switchTo(video) }.then(size), Alignment.Center) {
                val color = if (on) Color.Black else Color.White.copy(alpha = if (c.canSwitchNow) 1f else .5f)
                BasicText(stringResource(if (video) R.string.common_video else R.string.common_photo),
                    Modifier.background(if (on) Color.White else Color.Transparent, CircleShape).padding(horizontal = if (narrow) 9.dp else 16.dp, vertical = 5.dp),
                    TextStyle(color, most, FontWeight.SemiBold), maxLines = 1, autoSize = TextAutoSize.StepBased(8.sp, most, .5.sp))
            }
        }
    }
}
