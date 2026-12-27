package net.maxeo.casadoc.ui.camera

import android.media.AudioDeviceInfo
import android.os.Build
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.camera.Duo
import net.maxeo.casadoc.camera.Quality
import net.maxeo.casadoc.camera.size
import net.maxeo.casadoc.ui.ChoiceSheet
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.PairLookOptions
import net.maxeo.casadoc.ui.retouch.SwitchRow
import net.maxeo.casadoc.video.EffectColors
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.PairLayout

@Composable
internal fun Quality.label() = stringResource(R.string.cam_format, size(), fps)

internal fun EffectKind?.label(fallback: Int) = when (this) {
    null -> fallback
    EffectKind.GRAY -> R.string.cam_gray
    EffectKind.SEPIA -> R.string.books_paper_sepia
    EffectKind.BRIGHTER -> R.string.cam_brighter
    EffectKind.VIVID -> R.string.cam_vivid
    EffectKind.FILM -> R.string.cam_film
    EffectKind.BLUR -> R.string.cam_blur
    // con la fotocamera gli altri non ci sono
    else -> fallback
}

@Composable
internal fun effectName(kind: EffectKind?, fallback: Int) = stringResource(kind.label(fallback))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CameraOptionsSheet(sheet: CameraSheet, c: CameraController, view: TextureView?, dismiss: () -> Unit) {
    when (sheet) {
        CameraSheet.MIC -> {
            val current = c.devices.firstOrNull { it.id == c.mic?.id } ?: c.devices.firstOrNull()
            if (current != null) ChoiceSheet(stringResource(R.string.intro_microphone), c.devices + null, current, dismiss, { if (it == null) c.mute() else c.microphone(it) }) { device ->
                if (device == null) {
                    Text(stringResource(R.string.cam_mic_off), style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.cam_mic_off_detail), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    return@ChoiceSheet
                }
                Text(stringResource(when (device.type) {
                    AudioDeviceInfo.TYPE_BUILTIN_MIC -> R.string.common_phone
                    AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY -> R.string.cam_usb
                    else -> R.string.cam_headset
                }), style = MaterialTheme.typography.bodyLarge)
                if (device.type != AudioDeviceInfo.TYPE_BUILTIN_MIC) {
                    Text(device.productName.toString(), style = MaterialTheme.typography.bodyMedium)
                }
            } else androidx.compose.runtime.LaunchedEffect(Unit) { dismiss() }
        }
        CameraSheet.QUALITY -> {
            val choices = c.choices
            val two = choices.any { it.second != null }
            ChoiceSheet(stringResource(R.string.cam_quality), choices, choices.firstOrNull { it.quality == c.quality }, dismiss, { c.choose(it!!.quality) }) {
                val choice = it ?: return@ChoiceSheet
                Text(choice.quality.label(), style = MaterialTheme.typography.bodyLarge)
                val second = choice.second
                if (two) Text(when {
                    second == null -> stringResource(R.string.cam_quality_one)
                    second.height == choice.quality.height -> stringResource(R.string.cam_quality_both)
                    else -> stringResource(R.string.cam_quality_mix, choice.quality.size(), second.size())
                }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        else -> ModalBottomSheet(
            dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(
                Modifier.fillMaxWidth().then(if (sheet == CameraSheet.PAIR) Modifier.fillMaxHeight(.60f) else Modifier)
                    .verticalScroll(rememberScrollState()).navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val dual = sheet == CameraSheet.PAIR
                Text(stringResource(if (dual) R.string.cam_together else R.string.cam_while),
                    Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                if (dual) PairOptions(c) else Effects(c, view, dismiss)
            }
        }
    }
}

@Composable
private fun PairOptions(c: CameraController) {
    val pair = c.pair ?: c.pairs.firstOrNull() ?: return
    if (!c.recording) {
        SwitchRow(stringResource(R.string.cam_both), stringResource(R.string.cam_entire), c.pair != null) {
            c.dual(if (it) pair else null)
        }
        Text(stringResource(R.string.cam_which), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
        Column(Modifier.selectableGroup()) {
            for (option in c.pairs) {
                val on = option == c.pair
                Row(Modifier.fillMaxWidth().selectable(on, role = Role.RadioButton) { c.dual(option) }.heightIn(min = 48.dp),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    RadioButton(on, null)
                    Text(stringResource(if (option == Duo.BACK_FRONT) R.string.cam_back_front else R.string.cam_wide_tele))
                }
            }
        }
        SwitchRow(stringResource(R.string.cam_ready), stringResource(R.string.cam_ready_detail), c.keepReady, onChange = c::ready)
    }
    Text(stringResource(R.string.cam_layout), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
    Grid(PairLayout.entries, 4, c.look.layout, {
        c.changeLook(c.look.copy(layout = it))
        if (c.pair == null && !c.recording) c.dual(pair)
    }) { layout ->
        val shape = MaterialTheme.shapes.small
        Box(Modifier.size(38.dp, 50.dp).clip(shape).border(2.dp, MaterialTheme.colorScheme.onSurface, shape)) {
            val fill = when (layout) {
                PairLayout.INSET -> Modifier.align(Alignment.BottomEnd).padding(5.dp).size(12.dp, 16.dp)
                PairLayout.HALVES -> Modifier.align(Alignment.BottomCenter).size(38.dp, 25.dp)
                PairLayout.FIRST -> Modifier.size(0.dp)
                PairLayout.SECOND -> Modifier.size(38.dp, 50.dp)
            }
            Box(fill.background(MaterialTheme.colorScheme.primary))
        }
        Text(stringResource(when (layout) {
            PairLayout.INSET -> R.string.cam_inset
            PairLayout.HALVES -> R.string.cam_halves
            PairLayout.FIRST -> R.string.cam_first
            PairLayout.SECOND -> R.string.cam_second
        }), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium)
    }
    if (c.canFollow) SwitchRow(stringResource(R.string.cam_follow), stringResource(R.string.cam_follow_detail), c.following, onChange = c::follow)
    if (c.pair != null) PairLookOptions(c.look, { change -> c.changeLook(change(c.look)) })
    Text(stringResource(R.string.cam_later), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Effects(c: CameraController, view: TextureView?, dismiss: () -> Unit) {
    Text(stringResource(R.string.cam_undo), style = MaterialTheme.typography.bodyMedium)
    // Una sola miniatura, mai salvata, per confrontare gli effetti sulla stessa inquadratura.
    val frame = remember(view) {
        runCatching { view?.getBitmap(160, 160 * view.height / view.width.coerceAtLeast(1))?.asImageBitmap() }.getOrNull()
    }
    val effects = listOf(null) + EffectKind.CAMERA.filter { it != EffectKind.BLUR || Build.VERSION.SDK_INT >= 31 }
    Grid(effects, 3, c.effect, { c.choose(it); dismiss() }) { kind ->
        val tile = Modifier.fillMaxWidth().aspectRatio(1.6f).clip(MaterialTheme.shapes.small)
        val blur = if (kind == EffectKind.BLUR) Modifier.blur(EffectColors.BLUR_RADIUS.dp) else Modifier
        val filter = kind?.let { ColorFilter.colorMatrix(ColorMatrix(EffectColors.matrix(it))) }
        if (frame == null) Icon(Icons.Gallery, null, tile)
        else Image(frame, null, tile.then(blur), contentScale = ContentScale.Crop, colorFilter = filter)
        Text(effectName(kind, R.string.cam_none), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun <T> Grid(all: List<T>, columns: Int, chosen: T, choose: (T) -> Unit, content: @Composable (T) -> Unit) =
    BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
        val n = (maxWidth / (100.dp * LocalDensity.current.fontScale)).toInt().coerceIn(1, columns)
        val width = (maxWidth - 8.dp * (n - 1)) / n
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in all.chunked(n)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (value in row) {
                    val shape = MaterialTheme.shapes.medium
                    val border = if (value == chosen) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, shape) else Modifier
                    Column(
                        Modifier.width(width).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh).then(border)
                            .selectable(value == chosen, role = Role.RadioButton) { choose(value) }.padding(8.dp),
                        Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally,
                    ) { content(value) }
                }
            }
        }
    }
