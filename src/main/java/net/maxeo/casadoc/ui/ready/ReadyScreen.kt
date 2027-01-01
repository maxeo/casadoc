package net.maxeo.casadoc.ui.ready

import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ReadySession
import net.maxeo.casadoc.audio.sound
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.ui.CasadocTheme
import net.maxeo.casadoc.ui.ConfirmDialog
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LightSystemIcons
import net.maxeo.casadoc.ui.edit.TopBackHandler
import net.maxeo.casadoc.ui.files.rememberFilePicker
import net.maxeo.casadoc.ui.studio.MontagePreview
import net.maxeo.casadoc.ui.studio.clock
import net.maxeo.casadoc.video.VideoShape
import net.maxeo.casadoc.video.ready.ReadyVideo

/** «Crea un video»: sopra il montaggio che scorre, sotto (o di fianco) le scelte. */
@Composable
internal fun ReadyScreen(model: AppViewModel, session: ReadySession) = CasadocTheme(dark = true) {
    val making = model.ready
    var leaving by rememberSaveable { mutableStateOf(false) }
    val leave = { if (session.touched) leaving = true else making.close() }
    LightSystemIcons(true)
    TopBackHandler(model) { leave() }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 4.dp, end = 8.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                IconAction(Icons.Back, stringResource(R.string.common_close), onClick = leave)
                Text(stringResource(R.string.ready_title), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Button(making::edit, Modifier.heightIn(min = 48.dp), enabled = session.project != null) { Text(stringResource(R.string.common_edit), maxLines = 1) }
            }
            val read = session.reading
            if (read != null) Reading(read, session.files.size, leave)
            else BoxWithConstraints(Modifier.weight(1f)) {
                // di traverso, o su un tablet, le scelte stanno di fianco
                val wide = maxWidth > maxHeight * 1.1f || maxWidth >= 840.dp
                if (wide) Row(Modifier.fillMaxSize()) {
                    Preview(session, Modifier.weight(1f).fillMaxHeight())
                    Panel(model, session, Modifier.width(360.dp.coerceAtMost(this@BoxWithConstraints.maxWidth / 2)).fillMaxHeight())
                } else Column(Modifier.fillMaxSize()) {
                    Preview(session, Modifier.weight(1f).fillMaxWidth())
                    Panel(model, session, Modifier.fillMaxWidth().heightIn(max = this@BoxWithConstraints.maxHeight * 0.55f))
                }
            }
        }
    }
    if (leaving) ConfirmDialog(stringResource(R.string.ready_leave), stringResource(R.string.ready_leave_text), stringResource(R.string.ready_leave_action), true, { leaving = false }) { making.close() }
}

@Composable
private fun Reading(read: Int, of: Int, cancel: () -> Unit) =
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        CircularProgressIndicator()
        Text(stringResource(R.string.ready_reading, minOf(read + 1, of), of), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
        OutlinedButton(cancel, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.common_cancel)) }
    }

/** Il montaggio, con lo stesso lettore dell'editor: parte da solo e riparte a ogni cambiamento. */
@Composable
private fun Preview(session: ReadySession, modifier: Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val owner = LocalLifecycleOwner.current
    val preview = remember(session) { MontagePreview(context.applicationContext, Sources(context.applicationContext), scope, context.sound()::mayPlay) }
    var position by remember { mutableLongStateOf(0L) }
    val project = session.project
    DisposableEffect(preview, owner) {
        val watch = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) preview.pause() }
        owner.lifecycle.addObserver(watch)
        onDispose {
            owner.lifecycle.removeObserver(watch)
            preview.release()
        }
    }
    LaunchedEffect(preview, project) {
        if (project == null) return@LaunchedEffect
        position = 0
        preview.seek(0)
        preview.show(project, 0, emptySet())
        preview.play()
    }
    LaunchedEffect(preview.playing) {
        while (preview.playing) {
            position = preview.position.coerceIn(0, session.project?.length ?: 0)
            delay(100)
        }
    }
    val view = LocalView.current
    DisposableEffect(preview.playing) {
        view.keepScreenOn = preview.playing
        onDispose { view.keepScreenOn = false }
    }
    Column(modifier.background(Color.Black)) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            val (w, h) = preview.size
            val ratio = w.toFloat() / h.coerceAtLeast(1)
            val wide = ratio > maxWidth / maxHeight
            Box(Modifier.size(if (wide) maxWidth else maxHeight * ratio, if (wide) maxWidth / ratio else maxHeight)) {
                key(preview) { AndroidView({ SurfaceView(it).also(preview::attach) }, Modifier.fillMaxSize(), onRelease = preview::detach) }
            }
            if (project == null) CircularProgressIndicator()
            else if (preview.broken) Text(stringResource(R.string.studio_broken), color = Color.White, modifier = Modifier.padding(24.dp))
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            IconAction(if (preview.playing) Icons.Pause else Icons.Play, stringResource(if (preview.playing) R.string.studio_pause else R.string.common_play), enabled = project != null, tint = Color.White) {
                if (preview.playing) preview.pause() else {
                    if (position >= (session.project?.length ?: 0) - 200_000) preview.seek(0)
                    preview.play()
                }
            }
            Text("${clock(position)} / ${clock(project?.length ?: 0)}", color = Color.White, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Panel(model: AppViewModel, session: ReadySession, modifier: Modifier) {
    val making = model.ready
    val choices = session.choices
    val pickMusic = rememberFilePicker(PickKind.AUDIO, multiple = false) { uris -> uris.firstOrNull()?.let(making::music) }
    Surface(modifier, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
            Button(making::again, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = session.project != null) {
                Icon(Icons.Redo, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.ready_again))
            }
            val used = session.project?.clips?.map { it.file }?.distinct()?.size ?: 0
            val notes = listOfNotNull(
                stringResource(R.string.ready_used, used).takeIf { session.project != null },
                stringResource(R.string.ready_left, session.left).takeIf { session.left > 0 },
                stringResource(R.string.ready_alike, session.alike).takeIf { session.alike > 0 },
                stringResource(R.string.ready_short, session.short).takeIf { session.short > 0 },
                stringResource(R.string.ready_lost, session.lost.joinToString()).takeIf { session.lost.isNotEmpty() },
            )
            Text(notes.joinToString("\n"), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Heading(R.string.ready_music_title)
            val song = session.music
            if (session.listening) Text(stringResource(R.string.ready_listening), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
            else if (song != null) Text(song.file.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                OutlinedButton(pickMusic, Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Music, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.ready_music))
                }
                if (song != null || session.listening) OutlinedButton(making::removeMusic, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.ready_music_remove)) }
            }

            Heading(R.string.ready_length)
            FlowRow(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(8.dp)) {
                for (length in ReadyVideo.LENGTHS) FilterChip(length == choices.length, { making.choose { it.copy(length = length) } }, {
                    val seconds = (length / 1_000_000).toInt()
                    Text(if (seconds < 60) stringResource(R.string.ready_seconds, seconds) else stringResource(R.string.ready_minutes, seconds / 60))
                }, Modifier.heightIn(min = 48.dp))
            }

            Heading(R.string.studio_shape)
            FlowRow(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(8.dp)) {
                for ((shape, name) in SHAPES) FilterChip(shape == choices.shape, { making.choose { it.copy(shape = shape) } }, { Text(stringResource(name)) }, Modifier.heightIn(min = 48.dp))
            }

            OutlinedTextField(choices.title, { text -> making.choose { it.copy(title = text.take(TITLE_MOST)) } }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.common_title)) }, maxLines = 3)

            Heading(R.string.ready_order)
            FlowRow(Modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(8.dp)) {
                FilterChip(!choices.byDate, { making.choose { it.copy(byDate = false) } }, { Text(stringResource(R.string.ready_order_chosen)) }, Modifier.heightIn(min = 48.dp))
                FilterChip(choices.byDate, { making.choose { it.copy(byDate = true) } }, { Text(stringResource(R.string.ready_order_date)) }, Modifier.heightIn(min = 48.dp))
            }
        }
    }
}

@Composable
private fun Heading(text: Int) = Text(stringResource(text), Modifier.padding(top = 4.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall)

private val SHAPES = listOf(
    VideoShape.VERTICAL to R.string.studio_shape_vertical, VideoShape.SQUARE to R.string.studio_shape_square, VideoShape.HORIZONTAL to R.string.studio_shape_horizontal,
)

private const val TITLE_MOST = 100
