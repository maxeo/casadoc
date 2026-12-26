package net.maxeo.casadoc.ui.camera

import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.CameraMaking
import net.maxeo.casadoc.R
import net.maxeo.casadoc.camera.Flash
import net.maxeo.casadoc.camera.PhotoFormat
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.ChoiceSheet
import net.maxeo.casadoc.video.EffectKind

internal val FlashIcon = Icons.stroke("Flash", "M13 2 4 14h7l-1 8 10-12h-7z")
internal val FlashOffIcon = Icons.stroke("FlashOff", "M13 2 9 8m5 2h6l-3 4m-3 3-4 5 1-8H4l2-3M3 3l18 18")

@Composable
internal fun PhotoCameraContent(c: CameraController, making: CameraMaking) {
    val views = remember(c) { arrayOfNulls<TextureView>(2) }
    var effects by remember { mutableStateOf(false) }
    val ready = c.ready && c.counting == 0
    Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            if (c.burst && c.canFlip) Round(Flip, stringResource(R.string.cam_flip), ready, c::flip)
            Pill(icon = Icons.Lock, description = stringResource(R.string.cam_photo_lock),
                active = c.locked, enabled = ready, onClick = { c.locked = !c.locked })
            if (c.hasFlash) {
                val flashLabel = stringResource(when (c.flash) {
                    Flash.AUTO -> R.string.cam_flash_auto
                    Flash.ON -> R.string.cam_flash_on
                    Flash.OFF -> R.string.cam_flash_off
                })
                Pill(text = "A".takeIf { c.flash == Flash.AUTO }, icon = if (c.flash == Flash.OFF) FlashOffIcon else FlashIcon,
                    description = flashLabel, active = c.flash == Flash.ON, enabled = ready, onClick = c::cycleFlash)
            }
            Pill(icon = Icons.Grid, description = stringResource(R.string.cam_grid), active = c.grid, onClick = c::toggleGrid)
            if (!c.burst) {
                val format = stringResource(when (c.format) {
                    PhotoFormat.CLASSIC -> R.string.cam_four_three
                    PhotoFormat.WIDE -> R.string.cam_widescreen
                    PhotoFormat.SQUARE -> R.string.cam_square
                })
                val formatLabel = stringResource(R.string.cam_photo_format)
                Pill(format, description = "$formatLabel $format", enabled = ready, onClick = c::cycleFormat)
                val timerLabel = stringResource(R.string.cam_timer)
                val timer = if (c.timer == 0) timerLabel else Formats.duration(c.timer.toLong())
                Pill(timer.takeIf { c.timer > 0 }, Icons.Clock, description = if (c.timer == 0) timerLabel else "$timerLabel $timer",
                    active = c.timer > 0, enabled = ready, onClick = c::cycleTimer)
                Pill(icon = Spark, description = effectName(c.effect, R.string.cam_effects),
                    active = c.effect != null, enabled = ready, onClick = { effects = true })
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Viewfinder(c, views)
            if (c.shooting) CircularProgressIndicator(Modifier.size(42.dp), color = Color.White)
            if (c.counting > 0) Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(Formats.number(c.counting.toDouble(), 0), Modifier.background(Color.Black.copy(alpha = .7f)).padding(12.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }, Color.White, style = MaterialTheme.typography.displaySmall)
                Button(c::shutter) { Text(stringResource(R.string.common_cancel)) }
            }
        }
        if (c.zoomButtons.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()),
            Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            for (zoom in c.zoomButtons) {
                val label = Formats.number(zoom.toDouble(), if (zoom < 1f) 1 else 0) + "×"
                Pill(label, active = zoom == c.zoom, enabled = ready, zoom = true, onClick = { c.zoomTo(zoom) })
            }
        }
        Row(Modifier.widthIn(max = 540.dp).fillMaxWidth().padding(top = 8.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (c.burst) {
                    val count = making.burstCount
                    val last = making.lastPage
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (last != null && count > 0) CaptureThumbnail(last, 128, Modifier.size(44.dp))
                        val described = androidx.compose.ui.res.pluralStringResource(R.plurals.cam_pages_taken, count, count)
                        Text(Formats.number(count.toDouble(), 0), Modifier.semantics {
                            contentDescription = described
                            liveRegion = LiveRegionMode.Polite
                        }, Color.White)
                    }
                } else Round(Icons.Close, stringResource(R.string.common_close), true, c::back)
            }
            val label = stringResource(R.string.document_take_photo)
            Box(Modifier.size(64.dp).alpha(if (ready) 1f else .55f).clip(CircleShape).border(3.dp, Color.White, CircleShape)
                .semantics { contentDescription = label }.clickable(ready, role = Role.Button, onClick = c::shutter),
                contentAlignment = Alignment.Center) {
                Spacer(Modifier.size(48.dp).background(Color.White, CircleShape))
            }
            Row(Modifier.weight(1f), Arrangement.End, Alignment.CenterVertically) {
                if (!c.burst && c.canFlip) Round(Flip, stringResource(R.string.cam_flip), ready, c::flip)
                if (c.burst) TextButton(c::back, Modifier.heightIn(min = 48.dp), enabled = !c.shooting) {
                    Text(stringResource(R.string.common_done), color = Color.White)
                }
            }
        }
    }
    if (effects) PhotoEffects(c.effect, { effects = false }) { c.effect = it }
}

@Composable
internal fun PhotoEffects(effect: EffectKind?, close: () -> Unit, choose: (EffectKind?) -> Unit) {
    val choices = listOf(null, EffectKind.GRAY, EffectKind.SEPIA, EffectKind.VIVID, EffectKind.BRIGHTER)
    ChoiceSheet(stringResource(R.string.cam_effects), choices, effect, close, choose) {
        Text(effectName(it, R.string.cam_none))
    }
}
