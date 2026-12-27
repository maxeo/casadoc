package net.maxeo.casadoc.ui.camera

import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.CameraMaking
import net.maxeo.casadoc.R
import net.maxeo.casadoc.camera.Flash
import net.maxeo.casadoc.camera.PhotoMode
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.ui.ChoiceSheet
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.video.EffectKind

private enum class PhotoSheet { EFFECTS, TOOLS }

@Composable
internal fun PhotoCameraContent(c: CameraController, making: CameraMaking, guide: () -> Unit) {
    val views = remember(c) { arrayOfNulls<TextureView>(2) }
    var sheet by remember { mutableStateOf<PhotoSheet?>(null) }
    val commands = photoCommands(c) { sheet = it }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().padding(8.dp)) {
        val picture: @Composable (Modifier) -> Unit = { modifier ->
            Box(modifier, contentAlignment = Alignment.Center) {
                Viewfinder(c, views) { Marks(c, Modifier.align(Alignment.BottomCenter)) }
                if (c.burstTaken > 0) BurstCount(c.burstTaken)
                else if (c.shooting) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(Modifier.size(42.dp), color = Color.White)
                    if (c.mode == PhotoMode.NIGHT) Text(stringResource(R.string.cam_hold_still), Modifier.padding(top = 12.dp).background(Shade, CircleShape)
                        .padding(horizontal = 16.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Assertive }, Color.White)
                }
                SaidLabel(c, Modifier)
                Countdown(c, Modifier)
            }
        }
        if (maxWidth > maxHeight && maxHeight >= 200.dp) Row(Modifier.fillMaxSize()) {
            CommandBar(commands, true)
            Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                picture(Modifier.weight(1f).fillMaxWidth())
                ManualPanel(c, Modifier.heightIn(max = 170.dp))
                ZoomRow(c, c.free)
            }
            PhotoShutter(c, making, true)
        } else Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            CommandBar(commands, false)
            picture(Modifier.weight(1f).fillMaxWidth())
            ManualPanel(c, Modifier.heightIn(max = 210.dp))
            ZoomRow(c, c.free)
            PhotoShutter(c, making, false)
        }
    }
    when (sheet) {
        PhotoSheet.EFFECTS -> PhotoEffects(c.effect, { sheet = null }, c::choose)
        PhotoSheet.TOOLS -> CameraToolsSheet(c, guide) { sheet = null }
        null -> Unit
    }
}

@Composable
private fun photoCommands(c: CameraController, show: (PhotoSheet) -> Unit): List<Command> {
    val more = moreCommand(c) { show(PhotoSheet.TOOLS) }
    val state = when (c.flash) {
        Flash.AUTO -> stringResource(R.string.cam_auto)
        else -> onOff(c.flash == Flash.ON)
    }
    val flash = Command(if (c.flash == Flash.OFF) FlashOffIcon else FlashIcon, stringResource(R.string.cam_flash), state, c.flash == Flash.ON, c.free, onClick = c::cycleFlash)
        .takeIf { c.hasFlash }
    // le pagine di un PDF escono intere e senza effetti
    if (c.burst) return listOfNotNull(flash,
        Command(Flip, stringResource(R.string.cam_flip), null, enabled = c.free, onClick = c::flip).takeIf { c.canFlip }, more)
    return listOfNotNull(flash,
        Command(Icons.Clock, stringResource(R.string.cam_timer), c.seconds(c.timer), c.timer > 0, c.free) { c.cycleTimer() },
        Command(FormatIcon, stringResource(R.string.model_format), stringResource(c.format.label), enabled = c.free, onClick = c::cycleFormat),
        Command(Spark, stringResource(R.string.cam_effects), effectName(c.effect, R.string.cam_none), c.effect != null, c.free) { show(PhotoSheet.EFFECTS) },
        more)
}

@Composable
private fun PhotoShutter(c: CameraController, making: CameraMaking, wide: Boolean) = ShutterLayout(c, wide, {
    val label = stringResource(R.string.document_take_photo)
    val ready = c.free
    Box(Modifier.size(76.dp).alpha(if (ready) 1f else .55f).clip(CircleShape).border(4.dp, Color.White, CircleShape)
        .semantics { contentDescription = label }.then(if (c.canBurst) Modifier.holding(c, ready) else Modifier.clickable(ready, role = Role.Button, onClick = c::shutter)),
        contentAlignment = Alignment.Center) {
        Spacer(Modifier.size(58.dp).background(Color.White, CircleShape))
    }
}, {
    if (c.burst) {
        val count = making.burstCount
        val last = making.lastPage
        Row(Modifier.heightIn(min = 76.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            if (last != null && count > 0) CaptureThumbnail(last, 128, Modifier.size(44.dp))
            val described = pluralStringResource(R.plurals.cam_pages_taken, count, count)
            Text(Formats.number(count.toDouble(), 0), Modifier.semantics {
                contentDescription = described
                liveRegion = LiveRegionMode.Polite
            }, Color.White)
        }
    } else Round(Icons.Close, stringResource(R.string.common_close), true, c::back)
}) {
    if (c.burst) TextButton(c::back, Modifier.heightIn(min = 76.dp), enabled = !c.shooting) {
        Text(stringResource(R.string.common_done), color = Color.White)
    } else if (c.canFlip) Round(Flip, stringResource(R.string.cam_flip), c.free, c::flip)
}

/** Un tocco scatta; tenendo premuto si scatta finché non si lascia. Con TalkBack, che non può tener premuto, la raffica è di dieci. */
@Composable
private fun Modifier.holding(c: CameraController, ready: Boolean): Modifier {
    val name = stringResource(R.string.cam_burst)
    return pointerInput(c) {
        detectTapGestures(onLongPress = { c.startBurst() }, onTap = { c.shutter() }, onPress = {
            tryAwaitRelease()
            c.endBurst()
        })
    }.semantics {
        role = Role.Button
        if (!ready) disabled()
        onClick { c.shutter(); true }
        onLongClick(name) { c.startBurst(10); true }
    }
}

@Composable
private fun BurstCount(count: Int) {
    val described = pluralStringResource(R.plurals.cam_burst_count, count, count)
    Text(Formats.number(count.toDouble(), 0), Modifier.background(Color.Black.copy(alpha = .7f), RoundedCornerShape(16.dp)).padding(horizontal = 24.dp, vertical = 12.dp)
        .semantics { contentDescription = described; liveRegion = LiveRegionMode.Polite }, Color.White, style = MaterialTheme.typography.displaySmall)
}

@Composable
internal fun PhotoEffects(effect: EffectKind?, close: () -> Unit, choose: (EffectKind?) -> Unit) {
    val choices = listOf(null, EffectKind.GRAY, EffectKind.SEPIA, EffectKind.VIVID, EffectKind.BRIGHTER)
    ChoiceSheet(stringResource(R.string.cam_effects), choices, effect, close, choose) {
        Text(effectName(it, R.string.cam_none))
    }
}
