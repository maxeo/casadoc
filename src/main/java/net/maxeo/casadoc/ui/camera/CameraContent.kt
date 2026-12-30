package net.maxeo.casadoc.ui.camera

import android.view.TextureView
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import net.maxeo.casadoc.R
import net.maxeo.casadoc.camera.Speed
import net.maxeo.casadoc.camera.played
import net.maxeo.casadoc.camera.size
import net.maxeo.casadoc.camera.zoomStep
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.media.longClock
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.retouch.CutIcon
import net.maxeo.casadoc.video.PairLayout

private val Two = Icons.stroke("Two", "M4 4h16v16H4zM12 12h5v5h-5z")
private val Muted = Icons.stroke("Muted", "M3 3l18 18M9 9v3a3 3 0 0 0 5 2M9 5a3 3 0 0 1 6 1v5M5 11a7 7 0 0 0 12 5M19 11v2M12 18v3")
private val Red = Color(0xFFE5382C)

internal enum class CameraSheet { MIC, QUALITY, PAIR, TOOLS }

@Composable
internal fun CameraContent(controller: CameraController, guide: () -> Unit, saved: @Composable () -> Unit) {
    val views = remember(controller) { arrayOfNulls<TextureView>(2) }
    var sheet by remember { mutableStateOf<CameraSheet?>(null) }
    val visible = if (controller.pair != null && (controller.look.layout == PairLayout.SECOND ||
            controller.look.swapped && controller.look.layout != PairLayout.FIRST)) 1 else 0
    val border = if (controller.recording && !controller.paused) Modifier.border(4.dp, Red, RoundedCornerShape(26.dp)) else Modifier
    Box(Modifier.fillMaxSize().background(Color.Black).then(border)) {
        Viewfinder(controller, views) {
            val opacity = if (controller.arranging) .20f else 1f
            BoxWithConstraints(Modifier.fillMaxSize().alpha(opacity)) {
                val wide = maxWidth > maxHeight && maxHeight >= 200.dp
                // i comandi si leggono anche su un'immagine chiara
                if (wide) {
                    Box(Modifier.align(Alignment.CenterStart).fillMaxHeight().fillMaxWidth(.22f).background(Brush.horizontalGradient(0f to Shade, .6f to Shade, 1f to Color.Transparent)))
                    Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(.22f).background(Brush.horizontalGradient(listOf(Color.Transparent, Shade))))
                } else {
                    Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(190.dp).background(Brush.verticalGradient(0f to Shade, .65f to Shade, 1f to Color.Transparent)))
                    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(.4f).background(Brush.verticalGradient(listOf(Color.Transparent, Shade))))
                }
                val commands = videoCommands(controller) { sheet = it }
                Row(Modifier.fillMaxSize().safeDrawingPadding().padding(8.dp)) {
                    if (wide) CommandBar(commands, true)
                    Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (!wide) CommandBar(commands, false)
                        CameraStatus(controller)
                        Box(Modifier.weight(1f), contentAlignment = Alignment.BottomCenter) {
                            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                                Notice(controller)
                                saved()
                                Marks(controller)
                                ProjectChoice(controller)
                            }
                        }
                        ManualPanel(controller, Modifier.heightIn(max = 210.dp))
                        if (controller.filtersOpen) LiveStrip(controller, wide, Modifier.clip(RoundedCornerShape(16.dp)).background(Shade)) { views[visible] as? Preview }
                        ZoomRow(controller, controller.free)
                        if (!wide) Shutter(controller, false)
                    }
                    if (wide) Shutter(controller, true)
                }
            }
            if (controller.saving) Text(stringResource(R.string.cam_saving), Modifier.align(Alignment.Center).background(Shade).padding(12.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }, Color.White)
            if (controller.canRetry) {
                Button(controller::retry, Modifier.align(Alignment.Center)) { Text(stringResource(R.string.common_retry)) }
            }
            SaidLabel(controller, Modifier.align(Alignment.Center))
            Countdown(controller, Modifier.align(Alignment.Center))
        }
        sheet?.let {
            if (it == CameraSheet.TOOLS) CameraToolsSheet(controller, guide) { sheet = null }
            else CameraOptionsSheet(it, controller) { sheet = null }
        }
    }
}

/** Mentre si conta, i secondi che mancano e il modo di fermarsi. */
@Composable
internal fun Countdown(c: CameraController, modifier: Modifier) {
    if (c.counting > 0) Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(Formats.number(c.counting.toDouble(), 0), Modifier.background(Color.Black.copy(alpha = .7f), RoundedCornerShape(16.dp)).padding(horizontal = 24.dp, vertical = 12.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }, Color.White, style = MaterialTheme.typography.displaySmall)
        Button(c::shutter) { Text(stringResource(R.string.common_cancel)) }
    }
}

@Composable
private fun CameraStatus(c: CameraController) {
    if (!c.projectMode && !c.recording) return
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            if (c.projectMode) Pill(icon = Icons.Close, description = stringResource(R.string.common_close), onClick = c::back)
        }
        val paused = stringResource(R.string.cam_paused)
        val played = if (c.speed == Speed.Normal) "" else " · " + stringResource(R.string.cam_played, longClock(c.speed.played(c.seconds)))
        if (c.recording) Pill(longClock(c.seconds.toDouble()) + if (c.paused) " · $paused" else played) {
            if (!c.paused) Spacer(Modifier.size(9.dp).background(Red, CircleShape))
        }
        Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun videoCommands(c: CameraController, show: (CameraSheet) -> Unit): List<Command> {
    val more = moreCommand(c) { show(CameraSheet.TOOLS) }
    val light = Command(if (c.torch) FlashIcon else FlashOffIcon, stringResource(R.string.cam_light), onOff(c.torch), c.torch, c.free, onClick = c::toggleTorch)
    val second = c.secondQuality.takeIf { c.pair != null && it?.height != c.quality.height }
    val quality = if (second == null) c.taken.label() else stringResource(R.string.cam_format, "${c.quality.size()} + ${second.size()}", c.quality.fps)
    val still = c.free && !c.recording
    val qualities = Command(QualityIcon, stringResource(R.string.convert_quality), quality, enabled = still && c.choices.isNotEmpty() && c.speed !is Speed.Slow,
        spoken = stringResource(R.string.cam_quality)) { show(CameraSheet.QUALITY) }
    val microphone = Command(if (c.audio) Icons.Mic else Muted, stringResource(R.string.intro_microphone), onOff(c.audio && c.speed == Speed.Normal), enabled = still && c.speed == Speed.Normal,
        spoken = stringResource(if (!c.audio) R.string.cam_silent else if (c.devices.size > 1) R.string.intro_microphone else R.string.cam_mic_off), level = c.volume.takeIf { c.audio && c.speed == Speed.Normal }) {
        // con un microfono solo non c'è niente da scegliere: si spegne e si riaccende
        if (!c.audio) c.microphone(c.mic) else if (c.devices.size > 1) show(CameraSheet.MIC) else c.mute()
    }
    val effects = filterCommand(c)
    val dual = dualCommand(c) { show(CameraSheet.PAIR) }
    // mentre si registra la qualità non si cambia: al suo posto c'è la foto
    val shot = Command(ShotIcon, stringResource(R.string.cam_snap), null, enabled = c.free && !c.snapping, spoken = stringResource(R.string.cam_snap_detail), onClick = c::snap)
    return listOfNotNull(light.takeIf { c.hasTorch }, if (c.recording && c.canSnap) shot else qualities, microphone, effects, dual.takeIf { c.pairs.isNotEmpty() }, more)
}

@Composable
internal fun moreCommand(c: CameraController, open: () -> Unit) = Command(Icons.More, stringResource(R.string.common_more), null, enabled = c.free, onClick = open)

/** Prima di registrare apre le scelte; mentre si registra accende e spegne la seconda, e le scelte si aprono tenendolo premuto. */
@Composable
private fun dualCommand(c: CameraController, open: () -> Unit): Command {
    val name = stringResource(R.string.cam_dual)
    if (!c.recording) return Command(Two, name, onOff(c.pair != null), c.pair != null, c.free && c.speed == Speed.Normal, onClick = open)
    val possible = c.secondButton == SecondButton.ON || c.secondButton == SecondButton.OFF
    return Command(Two, name, onOff(c.secondShown), c.secondShown, c.speed == Speed.Normal, faded = !possible,
        spoken = stringResource(if (c.secondShown) R.string.cam_second_off else R.string.cam_second_on),
        holdLabel = stringResource(R.string.cam_layout), onHold = open.takeIf { c.pair != null }, onClick = c::toggleSecond)
}

/** Gli obiettivi del telefono; quello acceso dice lo zoom di adesso, anche fra uno e l'altro. */
@Composable
internal fun ZoomRow(c: CameraController, enabled: Boolean) {
    val steps = c.zoomButtons
    val now = zoomStep(steps, c.zoom) ?: return
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 3.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        for (step in steps) {
            val value = if (step == now) c.zoom else step
            Pill(times(value), active = step == now, enabled = enabled, zoom = true, onClick = { c.zoomTo(step) })
        }
    }
}

internal fun times(zoom: Float): String {
    val tenths = (zoom * 10).roundToInt()
    return Formats.number(tenths / 10.0, if (tenths % 10 == 0) 0 else 1) + "×"
}

@Composable
private fun ProjectChoice(c: CameraController) {
    if (!c.projectMode) return
    val name = c.projectName
    val create = c.newProject || name == null
    Pill(if (create) stringResource(R.string.cam_new) else stringResource(R.string.cam_append, name.orEmpty()),
        if (create) Icons.Add else Icons.Film, enabled = !c.recording && name != null, onClick = { c.newProject = !c.newProject })
}

@Composable
private fun Notice(c: CameraController) {
    val text = c.notice ?: return
    LaunchedEffect(text) {
        delay(7_000)
        c.notice = null
    }
    Text(text, Modifier.widthIn(max = 510.dp).padding(4.dp).background(Color.Black.copy(alpha = .8f), MaterialTheme.shapes.medium).padding(14.dp)
        .semantics { liveRegion = LiveRegionMode.Polite }, Color.White, style = MaterialTheme.typography.bodyMedium)
}

@Composable
internal fun Pill(
    text: String? = null,
    icon: ImageVector? = null,
    active: Boolean? = null,
    zoom: Boolean = false,
    description: String? = null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    removes: Boolean = false,
    /** In una riga che scorre la scritta non va a capo. */
    single: Boolean = false,
    extra: @Composable RowScope.() -> Unit = {},
) {
    val background = if (active != true) Shade else if (zoom) Color.White else MaterialTheme.colorScheme.primary
    val foreground = if (active != true) Color.White else if (zoom) Color.Black else MaterialTheme.colorScheme.onPrimary
    val action = if (onClick == null) Modifier else Modifier.clickable(enabled, role = Role.Button, onClick = onClick)
    Box(Modifier.clip(CircleShape).then(action).semantics(mergeDescendants = true) {
        if (description != null) contentDescription = description
        if (active != null) selected = active
    }.sizeIn(minWidth = 48.dp, minHeight = 48.dp), contentAlignment = Alignment.Center) {
        Row(
            Modifier.background(background, CircleShape).sizeIn(minHeight = if (zoom) 44.dp else 40.dp, minWidth = if (zoom) 44.dp else 0.dp)
                .padding(horizontal = if (zoom) 7.dp else 12.dp, vertical = 4.dp),
            Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
        ) {
            if (icon != null) Icon(icon, null, Modifier.size(18.dp), foreground)
            extra()
            if (text != null) Text(text, if (single) Modifier else Modifier.weight(1f, fill = false), foreground, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, softWrap = !single)
            if (removes) Icon(Icons.Close, null, Modifier.size(14.dp), foreground)
        }
    }
}

@Composable
private fun Shutter(c: CameraController, wide: Boolean) {
    val main: @Composable () -> Unit = {
        val label = stringResource(if (c.recording) R.string.audio_recording_stop else R.string.document_record)
        val ready = c.ready
        val size by animateDpAsState(if (c.recording) 30.dp else 58.dp)
        val radius by animateDpAsState(if (c.recording) 8.dp else 29.dp)
        Box(
            Modifier.size(76.dp).alpha(if (ready) 1f else .55f).clip(CircleShape).border(4.dp, Color.White, CircleShape)
                .semantics { contentDescription = label }.clickable(ready, role = Role.Button, onClick = c::shutter),
            contentAlignment = Alignment.Center,
        ) { Spacer(Modifier.size(size).background(Red, RoundedCornerShape(radius))) }
    }
    ShutterLayout(c, wide, main, {
        if (c.recording) { if (c.speed == Speed.Normal) Round(if (c.paused) Icons.Play else Icons.Pause, stringResource(if (c.paused) R.string.audio_resume else R.string.audio_pause), true, c::pauseRecording) }
        else if (c.projectMode) Round(CutIcon, stringResource(R.string.cam_edit_action), c.canEdit, c::edit, stringResource(R.string.cam_edit))
        else Round(Icons.Close, stringResource(R.string.common_close), true, c::back)
    }) {
        Round(Flip, stringResource(if (c.pair == null) R.string.cam_flip else R.string.cam_swap), c.pair != null || c.canFlip && c.free && !c.recording, c::flip)
    }
}

/** Il pulsante grande fra altri due, e sotto il passaggio fra foto e video. Di traverso stanno in colonna. */
@Composable
internal fun ShutterLayout(c: CameraController, wide: Boolean, main: @Composable () -> Unit, left: @Composable () -> Unit, right: @Composable () -> Unit) {
    if (wide) BoxWithConstraints(Modifier.fillMaxHeight()) {
        Column(Modifier.verticalScroll(rememberScrollState()).heightIn(min = maxHeight), Arrangement.SpaceBetween, Alignment.CenterHorizontally) {
            right()
            main()
            left()
            ModeSwitch(c, true)
        }
    } else Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceBetween, Alignment.Top) {
            Box(Modifier.weight(1f), Alignment.TopStart) { left() }
            main()
            Box(Modifier.weight(1f), Alignment.TopEnd) { right() }
        }
        ModeSwitch(c, false)
    }
}

/** Un pulsante tondo col nome sotto; si tocca anche la scritta. [spoken] è il nome per TalkBack, se serve più lungo. */
@Composable
internal fun Round(icon: ImageVector, label: String, enabled: Boolean, click: () -> Unit, spoken: String = label) =
    Column(Modifier.width(92.dp).clip(RoundedCornerShape(16.dp)).clickable(enabled, role = Role.Button, onClick = click)
        .clearAndSetSemantics {
            contentDescription = spoken
            role = Role.Button
            if (!enabled) disabled()
            onClick { click(); true }
        }.alpha(if (enabled) 1f else .55f), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(54.dp).clip(CircleShape).background(Shade), contentAlignment = Alignment.Center) { Icon(icon, null, tint = Color.White) }
        Box(Modifier.padding(horizontal = 5.dp)) { Fitted(label, Color.White, FontWeight.Normal) }
    }
