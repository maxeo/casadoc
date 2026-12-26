package net.maxeo.casadoc.ui

import android.content.ActivityNotFoundException
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.media.longClock
import java.text.DecimalFormatSymbols
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.ui.files.rememberFilePicker

/** I fogli che escono dal basso. */
enum class VideoSheet { SPEED, TRACKS, MORE }

/** Per i video; per quello che si ascolta e basta ci sono anche quelle di AudioPlayer.SPEEDS. */
val PLAYER_SPEEDS = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)

fun speedLabel(x: Float) = "${if (x % 1f == 0f) x.toInt().toString() else x.toString().replace('.', DecimalFormatSymbols.getInstance(Formats.locale).decimalSeparator)}×"

/** I comandi sopra il video: in mezzo quelli per suonare, in basso barra e pulsanti. */
@Composable
fun BoxScope.VideoControls(video: VideoState, jump: Int, position: Double, dragging: Double?, middle: Boolean, full: Boolean, fill: Boolean, onDrag: (Double?) -> Unit, onSeek: (Double) -> Unit, onUse: () -> Unit, onJump: (Int) -> Unit,
                           onLock: () -> Unit, onFill: () -> Unit, onFull: () -> Unit, onSheet: (VideoSheet) -> Unit) {
    if (dragging == null && !middle) Unit   // lì in mezzo c'è già scritto che cosa sta cambiando
    else if (dragging == null) Row(Modifier.align(Alignment.Center), Arrangement.spacedBy(28.dp), Alignment.CenterVertically) {
        if (video.seekable) Shade { SkipButton(false, jump) { onJump(-jump) } }
        PlayButton(video.wanted, 72.dp, waiting = video.loading && video.wanted, label = stringResource(R.string.common_play)) {
            video.toggle()
            onUse()
        }
        if (video.seekable) Shade { SkipButton(true, jump) { onJump(jump) } }
    }
    else Column(Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.6f), MaterialTheme.shapes.medium).padding(horizontal = 22.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(longClock(dragging), color = Color.White, style = MaterialTheme.typography.headlineMedium)
        Text(stringResource(R.string.video_length, longClock(video.duration)), color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyMedium)
    }
    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f))
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)).padding(horizontal = 12.dp, vertical = 2.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Text(longClock(dragging ?: position), color = Color.White, style = MaterialTheme.typography.labelLarge)
            if (video.seekable) SeekBar(position, video.duration, {
                video.seek(it)
                onSeek(it)
            }, Modifier.weight(1f), label = stringResource(R.string.video_position)) {
                onDrag(it)
                // il video segue il dito: si vede dove si sta andando
                if (it != null) video.seek(it, exact = false)
            } else Box(Modifier.weight(1f))
            Text(longClock(video.duration), color = Color.White, style = MaterialTheme.typography.labelLarge)
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            IconAction(Icons.Lock, stringResource(R.string.video_lock), tint = Color.White, onClick = onLock)
            TextButton({ onSheet(VideoSheet.SPEED) }, Modifier.heightIn(min = 48.dp).widthIn(min = 56.dp).semantics { contentDescription = tr(R.string.audio_speed_value, speedLabel(video.speed)) }) {
                Text(speedLabel(video.speed), color = Color.White, style = MaterialTheme.typography.titleMedium)
            }
            IconAction(PlayerIcons.Subtitles, stringResource(R.string.video_tracks), tint = if (video.subtitles.any { it.selected }) MaterialTheme.colorScheme.primary else Color.White) { onSheet(VideoSheet.TRACKS) }
            IconAction(if (fill) PlayerIcons.Fit else PlayerIcons.Fill, if (fill) stringResource(R.string.video_fit) else stringResource(R.string.video_fill), tint = Color.White, onClick = onFill)
            IconAction(PlayerIcons.Tune, stringResource(R.string.video_more), tint = Color.White) { onSheet(VideoSheet.MORE) }
            IconAction(if (full) PlayerIcons.Shrink else PlayerIcons.Expand, if (full) stringResource(R.string.video_leave_full_screen) else stringResource(R.string.video_full_screen), tint = Color.White, onClick = onFull)
        }
    }
}

// un velo scuro sotto i pulsanti senza sfondo, che si vedano anche su un'immagine chiara
@Composable
private fun Shade(content: @Composable () -> Unit) = Box(Modifier.background(Color.Black.copy(alpha = 0.45f), CircleShape)) {
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides Color.White, content = content)
}

@Composable
fun UnlockButton(modifier: Modifier, onClick: () -> Unit) = Button(onClick, modifier.safeDrawingPadding().padding(bottom = 28.dp).heightIn(min = 56.dp)) {
    Icon(Icons.Lock, null, Modifier.padding(end = 10.dp).size(22.dp))
    Text(stringResource(R.string.video_unlock), style = MaterialTheme.typography.titleMedium)
}

/** Si riproduce solo una metà del file: lo si dice, sotto il titolo. */
@Composable
fun NoticeBar(text: UiText, openWith: MenuAction?, modifier: Modifier, bars: Boolean) {
    if (!bars) return
    Surface(modifier.safeDrawingPadding().padding(top = 64.dp, start = 12.dp, end = 12.dp).widthIn(max = 560.dp), MaterialTheme.shapes.medium, MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text(text.toString(), Modifier.weight(1f).padding(vertical = 6.dp), style = MaterialTheme.typography.bodyMedium)
            if (openWith != null) TextButton(openWith.run) { Text(stringResource(R.string.video_other_app)) }
        }
    }
}

/** Il file non si riproduce: perché, e la via d'uscita. */
@Composable
fun ProblemNote(text: String, openWith: MenuAction?) = Column(Modifier.safeDrawingPadding().widthIn(max = 480.dp).padding(28.dp), Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally) {
    Icon(Icons.Warning, null, Modifier.size(44.dp), MaterialTheme.colorScheme.tertiary)
    Text(text, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    if (openWith != null) Button(openWith.run, Modifier.heightIn(min = 52.dp)) {
        Icon(openWith.icon, null, Modifier.padding(end = 10.dp).size(22.dp))
        Text(openWith.label, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
fun FlashView(flash: Flash, modifier: Modifier = Modifier) = Box(modifier.background(Color.Black.copy(alpha = 0.65f), MaterialTheme.shapes.medium).padding(horizontal = 20.dp, vertical = 14.dp).semantics { liveRegion = LiveRegionMode.Polite }, Alignment.Center) {
    when (flash) {
        is Flash.Message -> Text(flash.text.toString(), color = Color.White, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        is Flash.Jump -> Text("${if (flash.seconds > 0) "+" else "−"}${kotlin.math.abs(flash.seconds)} s", color = Color.White, style = MaterialTheme.typography.headlineMedium)
        is Flash.Speed -> Text("${if (flash.value < 0) "◀◀  −" else "▶▶  "}${speedLabel(kotlin.math.abs(flash.value))}", color = Color.White, style = MaterialTheme.typography.titleLarge)
        is Flash.Level -> Row(Modifier, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Icon(if (flash.brightness) PlayerIcons.Brightness else PlayerIcons.Volume, if (flash.brightness) stringResource(R.string.video_brightness) else stringResource(R.string.video_volume), Modifier.size(28.dp), Color.White)
            LinearProgressIndicator({ flash.value }, Modifier.width(150.dp))
            Text("${Math.round(flash.value * 100)}%", Modifier.widthIn(min = 44.dp), Color.White, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun VideoSheets(video: VideoState, sheet: VideoSheet, onSheet: (VideoSheet?) -> Unit, onSubtitles: (Boolean) -> Unit, onSmall: () -> Unit, onFrame: () -> Unit) {
    val scope = rememberCoroutineScope()
    val pick = rememberFilePicker(PickKind.SUBTITLES, multiple = false) { uris ->
        val uri = uris.firstOrNull()
        if (uri != null) scope.launch {
            onSubtitles(video.addSubtitles(uri))
            onSheet(null)
        }
    }
    ModalBottomSheet({ onSheet(null) }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
            when (sheet) {
                VideoSheet.SPEED -> {
                    SheetTitle(stringResource(R.string.audio_speed))
                    SpeedChips(video.speed, onChange = video::changeSpeed)
                }
                VideoSheet.TRACKS -> {
                    if (video.audio.isNotEmpty()) SheetTitle(stringResource(R.string.common_audio))
                    for (t in video.audio) TrackRow(t.label, listOfNotNull(t.detail, stringResource(R.string.video_track_unsupported).takeIf { !t.supported }).joinToString(" · "), t.selected, t.supported) { video.choose(t) }
                    SheetTitle(stringResource(R.string.media_subtitles))
                    TrackRow(stringResource(R.string.video_no_subtitles), null, video.subtitles.none { it.selected }, true, video::hideSubtitles)
                    for (t in video.subtitles) TrackRow(t.label, t.detail, t.selected, t.supported) { video.choose(t) }
                    SheetRow(Icons.Open, stringResource(R.string.video_choose_subtitles), "srt, vtt, ass, ssa, sub") {
                        try {
                            pick()
                        } catch (e: ActivityNotFoundException) {
                            onSheet(null)
                        }
                    }
                }
                VideoSheet.MORE -> {
                    SheetRow(PlayerIcons.Repeat, if (video.repeat) stringResource(R.string.video_loop_stop) else stringResource(R.string.video_loop), if (video.repeat) stringResource(R.string.video_loop_on_detail) else stringResource(R.string.video_loop_off_detail)) {
                        video.toggleRepeat()
                        onSheet(null)
                    }
                    SheetRow(PlayerIcons.Small, stringResource(R.string.video_small_window), stringResource(R.string.video_small_window_detail), onSmall)
                    if (video.shown) SheetRow(Icons.Photo, stringResource(R.string.video_save_frame), stringResource(R.string.video_save_frame_detail), onFrame)
                }
            }
        }
    }
}

@Composable
fun SheetTitle(text: String) = Text(text, Modifier.padding(horizontal = 24.dp, vertical = 10.dp), style = MaterialTheme.typography.titleLarge)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpeedChips(speed: Float, speeds: List<Float> = PLAYER_SPEEDS, onChange: (Float) -> Unit) = FlowRow(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(10.dp), Arrangement.spacedBy(4.dp)) {
    for (x in speeds) FilterChip(x == speed, { onChange(x) }, { Text(speedLabel(x), Modifier.padding(vertical = 10.dp, horizontal = 4.dp), style = MaterialTheme.typography.titleMedium) })
}

@Composable
private fun TrackRow(title: String, detail: String?, selected: Boolean, enabled: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().selectable(selected, enabled, Role.RadioButton, onClick).heightIn(min = 56.dp).padding(horizontal = 24.dp, vertical = 6.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
    RadioButton(selected, null, enabled = enabled)
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (!detail.isNullOrEmpty()) Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}
