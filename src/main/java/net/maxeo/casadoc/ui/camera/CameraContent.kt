package net.maxeo.casadoc.ui.camera

import android.view.TextureView
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Button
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
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import net.maxeo.casadoc.R
import net.maxeo.casadoc.camera.size
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.media.longClock
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.retouch.CutIcon
import net.maxeo.casadoc.video.PairLayout

internal val Flip = Icons.stroke("Flip", "M4 9a8 8 0 0 1 14-3l2 2M20 3v5h-5M20 15a8 8 0 0 1-14 3l-2-2M4 21v-5h5")
private val Two = Icons.stroke("Two", "M4 4h16v16H4zM12 12h5v5h-5z")
internal val Spark = Icons.stroke("Spark", "M12 3l2 6 6 2-6 2-2 6-2-6-6-2 6-2zM19 3v4M17 5h4")
private val Muted = Icons.stroke("Muted", "M3 3l18 18M9 9v3a3 3 0 0 0 5 2M9 5a3 3 0 0 1 6 1v5M5 11a7 7 0 0 0 12 5M19 11v2M12 18v3")
private val Red = Color(0xFFE5382C)
private val Shade = Color.Black.copy(alpha = .64f)

internal enum class CameraSheet { MIC, QUALITY, EFFECTS, PAIR }

@Composable
internal fun CameraContent(controller: CameraController, saved: @Composable () -> Unit) {
    val views = remember(controller) { arrayOfNulls<TextureView>(2) }
    var sheet by remember { mutableStateOf<CameraSheet?>(null) }
    val border = if (controller.recording) Modifier.border(4.dp, Red, RoundedCornerShape(26.dp)) else Modifier
    Box(Modifier.fillMaxSize().background(Color.Black).then(border)) {
        Viewfinder(controller, views) {
            val opacity = if (controller.arranging) .20f else 1f
            // i comandi si leggono anche su un'immagine chiara
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(.45f).alpha(opacity).background(Brush.verticalGradient(listOf(Color.Transparent, Shade))))
            if (controller.saving) Text(stringResource(R.string.cam_saving), Modifier.align(Alignment.Center).background(Shade).padding(12.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }, Color.White)
            if (controller.canRetry) {
                Button(controller::retry, Modifier.align(Alignment.Center)) { Text(stringResource(R.string.common_retry)) }
            }
            BoxWithConstraints(Modifier.fillMaxSize().alpha(opacity).safeDrawingPadding().padding(10.dp)) {
                val wide = maxWidth > maxHeight && maxHeight >= 200.dp
                val rail = if (wide) 90.dp else 0.dp
                Column(Modifier.fillMaxSize().padding(end = rail), horizontalAlignment = Alignment.CenterHorizontally) {
                    CameraStatus(controller) { sheet = it }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.BottomCenter) {
                        Column(
                            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Notice(controller)
                            saved()
                            CameraOptions(controller) { sheet = it }
                        }
                    }
                    if (!wide) Shutter(controller, false)
                }
                if (wide) Box(Modifier.align(Alignment.CenterEnd)) { Shutter(controller, true) }
            }
        }
        val visible = if (controller.pair != null && (controller.look.layout == PairLayout.SECOND ||
                controller.look.swapped && controller.look.layout != PairLayout.FIRST)) 1 else 0
        sheet?.let { CameraOptionsSheet(it, controller, views[visible]) { sheet = null } }
    }
}

@Composable
private fun CameraStatus(c: CameraController, show: (CameraSheet) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        if (c.projectMode) Pill(icon = Icons.Close, description = stringResource(R.string.common_close), onClick = c::back)
        Pill(icon = if (c.audio) Icons.Mic else Muted, description = stringResource(if (c.audio) R.string.intro_microphone else R.string.cam_silent),
            enabled = !c.recording, onClick = { if (c.audio) show(CameraSheet.MIC) else c.microphone(null) }) {
            if (c.audio) Box(Modifier.size(34.dp, 6.dp).clip(CircleShape).background(Color.White.copy(alpha = .25f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(c.level.coerceIn(0f, 1f)).background(Color(0xFF6DE789)))
            }
        }
        Pill(longClock(c.seconds.toDouble())) {
            if (c.recording) Spacer(Modifier.size(9.dp).background(Red, CircleShape))
        }
        val second = c.secondQuality.takeIf { c.pair != null && it?.height != c.quality.height }
        val label = if (second == null) c.quality.label() else stringResource(R.string.cam_format, "${c.quality.size()} + ${second.size()}", c.quality.fps)
        Pill(label, description = stringResource(R.string.cam_quality), enabled = !c.recording && c.choices.isNotEmpty(),
            onClick = { show(CameraSheet.QUALITY) })
    }
}

@Composable
private fun CameraOptions(c: CameraController, show: (CameraSheet) -> Unit) {
    Controls {
        if (c.hasTorch) Pill(icon = if (c.torch) FlashIcon else FlashOffIcon, active = c.torch, enabled = c.ready,
            description = stringResource(if (c.torch) R.string.cam_flash_on else R.string.cam_flash_off), onClick = c::toggleTorch)
        Pill(stringResource(R.string.cam_focus), Icons.Lock, active = c.locked, onClick = { c.locked = !c.locked })
        Pill(effectName(c.effect, R.string.cam_effects), Spark, active = c.effect != null, onClick = { show(CameraSheet.EFFECTS) })
        if (c.pairs.isNotEmpty()) DualPill(c) { show(CameraSheet.PAIR) }
    }
    if (c.zoomButtons.isNotEmpty()) Controls {
        for (z in c.zoomButtons) {
            val label = Formats.number(z.toDouble(), if (z < 1f) 1 else 0) + "×"
            Pill(label, active = z == c.zoom, zoom = true, onClick = { c.zoomTo(z) })
        }
        val duration = if (c.zoomSeconds == 0) stringResource(R.string.cam_immediate) else Formats.duration(c.zoomSeconds.toLong())
        Pill(duration, Icons.Clock, description = stringResource(R.string.cam_zoom), onClick = {
            c.zoomSeconds = when (c.zoomSeconds) { 0 -> 1; 1 -> 3; 3 -> 5; else -> 0 }
        })
    }
    if (!c.projectMode) return
    val name = c.projectName
    val create = c.newProject || name == null
    Controls {
        Pill(if (create) stringResource(R.string.cam_new) else stringResource(R.string.cam_append, name.orEmpty()),
            if (create) Icons.Add else Icons.Film, enabled = !c.recording && name != null, onClick = { c.newProject = !c.newProject })
    }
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

/** Prima di registrare apre le scelte; mentre si registra accende e spegne la seconda, e le scelte si aprono tenendolo premuto. */
@Composable
private fun DualPill(c: CameraController, open: () -> Unit) {
    val possible = c.secondButton == SecondButton.ON || c.secondButton == SecondButton.OFF
    val name = stringResource(R.string.cam_dual)
    if (!c.recording) Pill(name, Two, active = c.pair != null, onClick = open)
    else Box(Modifier.alpha(if (possible) 1f else .55f)) {
        Pill(name, Two, active = c.secondShown, description = stringResource(if (c.secondShown) R.string.cam_second_off else R.string.cam_second_on),
            holdLabel = stringResource(R.string.cam_layout), onHold = open.takeIf { c.pair != null }, onClick = c::toggleSecond)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Controls(content: @Composable () -> Unit) = FlowRow(
    Modifier.fillMaxWidth().padding(vertical = 3.dp), Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    itemVerticalAlignment = Alignment.CenterVertically,
) { content() }

@Composable
internal fun Pill(
    text: String? = null,
    icon: ImageVector? = null,
    active: Boolean? = null,
    zoom: Boolean = false,
    description: String? = null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    holdLabel: String? = null,
    onHold: (() -> Unit)? = null,
    extra: @Composable RowScope.() -> Unit = {},
) {
    val background = if (active != true) Shade else if (zoom) Color.White else MaterialTheme.colorScheme.primary
    val foreground = if (active != true) Color.White else if (zoom) Color.Black else MaterialTheme.colorScheme.onPrimary
    val action = if (onClick == null) Modifier else Modifier.combinedClickable(enabled, role = Role.Button, onLongClickLabel = holdLabel.takeIf { onHold != null }, onLongClick = onHold, onClick = onClick)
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
            if (text != null) Text(text, color = foreground, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        }
    }
}

@Composable
private fun Shutter(c: CameraController, wide: Boolean) {
    val editLabel = stringResource(R.string.cam_edit)
    val controls: @Composable () -> Unit = {
        // anche la scritta si tocca
        if (c.projectMode) Column(Modifier.clip(RoundedCornerShape(16.dp)).clickable(c.canEdit && !c.recording, role = Role.Button, onClick = c::edit)
            .clearAndSetSemantics {
                contentDescription = editLabel
                role = Role.Button
                if (!c.canEdit || c.recording) disabled()
                onClick { c.edit(); true }
            }, horizontalAlignment = Alignment.CenterHorizontally) {
            Round(CutIcon, editLabel, c.canEdit && !c.recording, c::edit)
            Text(stringResource(R.string.cam_edit_action), color = Color.White, style = MaterialTheme.typography.labelMedium)
        } else Round(Icons.Close, stringResource(R.string.common_close), true, c::back)
        val label = stringResource(if (c.recording) R.string.audio_recording_stop else R.string.document_record)
        val ready = c.ready
        val size by animateDpAsState(if (c.recording) 30.dp else 58.dp)
        val radius by animateDpAsState(if (c.recording) 8.dp else 29.dp)
        Box(
            Modifier.size(76.dp).alpha(if (ready) 1f else .55f).clip(CircleShape).border(4.dp, Color.White, CircleShape)
                .semantics { contentDescription = label }.clickable(ready, role = Role.Button, onClick = c::record),
            contentAlignment = Alignment.Center,
        ) { Spacer(Modifier.size(size).background(Red, RoundedCornerShape(radius))) }
        Round(Flip, stringResource(if (c.pair == null) R.string.cam_flip else R.string.cam_swap),
            c.pair != null || (c.canFlip && !c.recording), c::flip)
    }
    if (wide) Column(Modifier.fillMaxHeight(), Arrangement.SpaceBetween, Alignment.CenterHorizontally) { controls() }
    else Row(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(vertical = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { controls() }
}

@Composable
internal fun Round(icon: ImageVector, label: String, enabled: Boolean, click: () -> Unit) =
    Box(Modifier.size(54.dp).clip(CircleShape).background(Shade).clickable(enabled, role = Role.Button, onClick = click),
        contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = Color.White.copy(alpha = if (enabled) 1f else .55f))
    }
