@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.ui.retouch

import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.VideoEditing
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.media.LocalPlayer
import net.maxeo.casadoc.retouch.TrimRange
import net.maxeo.casadoc.retouch.VideoSource
import net.maxeo.casadoc.ui.CasadocTheme
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LightSystemIcons
import net.maxeo.casadoc.ui.edit.TopBackHandler
import net.maxeo.casadoc.ui.guides.HowToButton

/** Il taglio di un video: da dove a dove, e se tenere l'audio. */
@Composable
internal fun VideoTrimScreen(model: AppViewModel, editing: VideoEditing) = CasadocTheme(dark = true) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var leaving by rememberSaveable { mutableStateOf(false) }
    var atEnd by rememberSaveable { mutableStateOf(false) }
    val saving = model.retouching.saving
    val leave = { if (editing.untouched) model.retouching.close() else leaving = true }
    LightSystemIcons()
    TopBackHandler(model) { if (!saving) leave() }

    val player = remember(editing) { LocalPlayer.create(context.applicationContext, true).apply { setMediaItem(MediaItem.fromUri(LocalPlayer.uriOf(editing.target.file))); prepare() } }
    var ratio by remember { mutableFloatStateOf(16f / 9) }
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(editing.range.start) }
    DisposableEffect(player, owner) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.height > 0) ratio = size.width * size.pixelWidthHeightRatio / size.height
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }
        }
        player.addListener(listener)
        val watch = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) player.pause() }
        owner.lifecycle.addObserver(watch)
        onDispose {
            owner.lifecycle.removeObserver(watch)
            player.release()
        }
    }
    LaunchedEffect(saving) { if (saving) player.pause() }
    LaunchedEffect(editing.mute) { player.volume = if (editing.mute) 0f else 1f }

    /** Fa vedere il fotogramma del bordo che si muove: della fine, l'ultimo che resta. */
    fun look(end: Boolean) {
        player.pause()
        val r = editing.range
        position = if (end) r.end else r.start
        player.seekTo(if (end) maxOf(r.start, r.end - 20_000) / 1000 else (r.start + 500) / 1000)
    }
    LaunchedEffect(playing) {
        while (playing) {
            val at = player.currentPosition * 1000
            position = at.coerceIn(editing.range.start, editing.range.end)
            if (at >= editing.range.end) look(end = false)
            delay(30)
        }
    }
    fun play() {
        if (playing) return player.pause()
        if (!model.sound.mayPlay()) return
        player.seekTo(editing.range.start / 1000)
        player.play()
    }
    fun move(end: Boolean, to: Long) {
        atEnd = end
        editing.range = if (end) editing.range.withEnd(to) else editing.range.withStart(to)
        look(end)
    }
    fun shift(start: Long) {
        editing.range = editing.range.shiftedBy(start - editing.range.start)
        look(atEnd)
    }
    var stepping by remember { mutableStateOf<Job?>(null) }
    fun step(forward: Boolean) {
        if (stepping?.isActive == true) return
        val end = atEnd
        val at = if (end) editing.range.end else editing.range.start
        stepping = scope.launch {
            val frames = withContext(Dispatchers.IO) { VideoSource.frames(context, editing.target.file, at) }
            move(end, TrimRange.next(frames, at, forward) ?: if (forward) editing.source.length else 0)
        }
    }

    Surface(Modifier.fillMaxSize(), color = Color.Black) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            RetouchTop(stringResource(R.string.retouch_video_title), !editing.untouched && !saving, leave, model.retouching::saveVideo) { HowToButton(model, "trim") }
            BoxWithConstraints(Modifier.weight(1f)) {
                val wide = maxWidth > maxHeight * 1.1f
                val view: @Composable (Modifier) -> Unit = { m ->
                    BoxWithConstraints(m.clipToBounds(), Alignment.Center) {
                        val fits = if (maxWidth / maxHeight > ratio) Modifier.requiredSize(maxHeight * ratio, maxHeight) else Modifier.requiredSize(maxWidth, maxWidth / ratio)
                        AndroidView({ SurfaceView(it).also(player::setVideoSurfaceView) }, fits)
                        Box(Modifier.align(Alignment.BottomStart).padding(8.dp).background(Color.Black.copy(alpha = 0.6f), MaterialTheme.shapes.large)) {
                            IconAction(if (playing) Icons.Pause else Icons.Play, stringResource(if (playing) R.string.audio_pause else R.string.retouch_play_kept), onClick = ::play)
                        }
                    }
                }
                val panel: @Composable (Modifier) -> Unit = { m -> TrimPanel(editing, position, atEnd, { atEnd = it; look(it) }, ::move, ::shift, ::step, m) }
                if (wide) Row(Modifier.fillMaxSize()) {
                    view(Modifier.weight(1f).fillMaxHeight())
                    panel(Modifier.width(400.dp.coerceAtMost(this@BoxWithConstraints.maxWidth / 2)).fillMaxHeight())
                } else Column(Modifier.fillMaxSize()) {
                    view(Modifier.weight(1f).fillMaxWidth())
                    panel(Modifier.fillMaxWidth().heightIn(max = this@BoxWithConstraints.maxHeight * 0.6f))
                }
            }
        }
    }
    if (saving) SavingDialog(model.jobs, stringResource(R.string.retouch_saving_video), stringResource(R.string.retouch_saving_hint))
    if (leaving) LeaveDialog({ leaving = false }) { model.retouching.close() }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrimPanel(editing: VideoEditing, position: Long, atEnd: Boolean, onSide: (Boolean) -> Unit, onMove: (Boolean, Long) -> Unit, onShift: (Long) -> Unit, onStep: (Boolean) -> Unit, modifier: Modifier) = Surface(modifier, color = MaterialTheme.colorScheme.surfaceContainer) {
    val range = editing.range
    fun clock(us: Long) = TrimRange.clock(us, Formats.locale)
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(10.dp)) {
        FrameStrip(editing, position, onMove, onShift)
        val back = stringResource(R.string.retouch_shift_back)
        val forward = stringResource(R.string.retouch_shift_forward)
        Text(stringResource(R.string.retouch_kept, clock(range.kept), clock(range.length)), Modifier.semantics {
            customActions = buildList {
                if (range.start > 0) add(CustomAccessibilityAction(back) { onShift(range.start - 100_000); true })
                if (range.end < range.length) add(CustomAccessibilityAction(forward) { onShift(range.start + 100_000); true })
            }
        }, style = MaterialTheme.typography.bodyLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!atEnd, { onSide(false) }, { Text(stringResource(R.string.retouch_start, clock(range.start))) }, Modifier.heightIn(min = 48.dp))
            FilterChip(atEnd, { onSide(true) }, { Text(stringResource(R.string.retouch_end, clock(range.end))) }, Modifier.heightIn(min = 48.dp))
        }
        val at = if (atEnd) range.end else range.start
        val tenth = Formats.number(0.1, 1)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StepButton("− $tenth s", stringResource(R.string.retouch_tenth_back)) { onMove(atEnd, at - 100_000) }
            StepButton("− 1", stringResource(R.string.retouch_frame_back)) { onStep(false) }
            StepButton("+ 1", stringResource(R.string.retouch_frame_forward)) { onStep(true) }
            StepButton("+ $tenth s", stringResource(R.string.retouch_tenth_forward)) { onMove(atEnd, at + 100_000) }
        }
        Text(stringResource(R.string.retouch_steps_hint, tenth), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (editing.source.audio.isNotEmpty()) SwitchRow(stringResource(R.string.retouch_mute), null, editing.mute) { editing.mute = it }
    }
}

@Composable
private fun StepButton(text: String, description: String, onClick: () -> Unit) = OutlinedButton(onClick, Modifier.heightIn(min = 48.dp).semantics { contentDescription = description }) { Text(text) }
