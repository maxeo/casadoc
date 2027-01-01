package net.maxeo.casadoc.ui.studio

import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.library.Document
import net.maxeo.casadoc.media.longClock
import net.maxeo.casadoc.studio.DuckCurves
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.ui.DocumentActions
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LocalRaised
import net.maxeo.casadoc.ui.PlayButton
import net.maxeo.casadoc.ui.SeekBar
import net.maxeo.casadoc.ui.TopBar
import net.maxeo.casadoc.ui.retouch.LocalCovered
import net.maxeo.casadoc.video.VideoProject
import java.io.File

/** Un Video CasaDoc: il video montato, suonato dalle riprese senza esportarlo, e «Modifica» che apre l'editor sul documento. */
@Composable
fun VideoDocumentScreen(model: AppViewModel, d: Document, project: VideoProject) {
    // sotto l'editor e la fotocamera il lettore si chiude, così lascia liberi i decodificatori; tornando si riparte dallo stesso punto
    var position by rememberSaveable(d.id) { mutableLongStateOf(0L) }
    val covered = LocalCovered.current
    val raised = LocalRaised.current
    val density = LocalDensity.current
    DisposableEffect(Unit) { onDispose { raised.value = 0.dp } }
    val low = LocalConfiguration.current.screenHeightDp < 480
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val preview = remember(covered) { if (covered) null else MontagePreview(context, Sources(context), scope, model.sound::mayPlay) }
    DisposableEffect(preview) { onDispose { preview?.release() } }
    var missing by remember { mutableStateOf<Set<File>?>(null) }
    LaunchedEffect(project) { missing = withContext(Dispatchers.IO) { project.media.filterTo(HashSet()) { !it.isFile } } }
    LaunchedEffect(preview, project, missing) { missing?.let { preview?.show(project, position.coerceIn(0, project.length), it) } }
    LaunchedEffect(preview, project) {
        if (preview == null || project.sounds.none { it.ducks }) return@LaunchedEffect
        delay(600)
        val curves = withContext(Dispatchers.IO) { runCatching { DuckCurves.compute(model.app, project) { } }.getOrNull() } ?: return@LaunchedEffect
        preview.curves = curves
        preview.rebuild(project, position.coerceIn(0, project.length), missing.orEmpty())
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { preview?.pause() }
    val playing = preview?.playing == true
    LaunchedEffect(preview, playing) {
        while (preview?.playing == true) {
            position = preview.position.coerceIn(0, project.length)
            delay(100)
        }
    }
    val view = LocalView.current
    DisposableEffect(playing) {
        view.keepScreenOn = playing
        onDispose { view.keepScreenOn = false }
    }

    fun seek(seconds: Double) {
        position = (seconds * 1_000_000).toLong().coerceIn(0, project.length)
        preview?.seek(position)
    }
    val play = {
        if (preview != null) {
            if (preview.playing) preview.pause()
            else {
                if (position >= project.length - 50_000) seek(0.0)
                preview.play()
            }
        }
    }
    val bar: @Composable (Modifier) -> Unit = { modifier ->
        SeekBar(position / 1e6, project.length / 1e6, ::seek, modifier, label = stringResource(R.string.video_position))
    }
    val times: @Composable () -> Unit = {
        Text("${longClock(position / 1e6)} / ${longClock(project.length / 1e6)}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    val edit: @Composable () -> Unit = {
        Button({
            preview?.pause()
            model.studio.open = d.id
        }, Modifier.heightIn(min = 48.dp)) {
            Icon(Icons.Edit, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.common_edit))
        }
    }

    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
        TopBar(d.manifest.title, true, model::closeDocument) { DocumentActions(model, d) }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().background(Color.Black), Alignment.Center) {
            if (preview != null) {
                val (w, h) = preview.size
                val ratio = w.toFloat() / h.coerceAtLeast(1)
                val wide = ratio > maxWidth / maxHeight
                key(preview) {
                    AndroidView({ SurfaceView(it).also(preview::attach) }, Modifier.size(if (wide) maxWidth else maxHeight * ratio, if (wide) maxWidth / ratio else maxHeight), onRelease = preview::detach)
                }
                val problem = when {
                    preview.broken -> stringResource(R.string.studio_broken)
                    missing.orEmpty().isNotEmpty() -> stringResource(R.string.videodoc_missing)
                    project.clips.isEmpty() -> stringResource(R.string.videodoc_empty)
                    else -> null
                }
                if (problem != null) Text(problem, Modifier.align(if (preview.broken || project.clips.isEmpty()) Alignment.Center else Alignment.TopCenter)
                    .background(Color.Black.copy(alpha = .6f)).padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }, Color.White, textAlign = TextAlign.Center)
            }
        }
        Surface(Modifier.onSizeChanged { raised.value = with(density) { it.height.toDp() } }, color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                if (low) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    PlayButton(playing, 48.dp, label = stringResource(R.string.common_play), onClick = play)
                    bar(Modifier.weight(1f))
                    times()
                    edit()
                } else Column(Modifier.widthIn(max = 760.dp).padding(horizontal = 16.dp, vertical = 8.dp)) {
                    bar(Modifier.fillMaxWidth())
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        PlayButton(playing, 56.dp, label = stringResource(R.string.common_play), onClick = play)
                        Box(Modifier.weight(1f)) { times() }
                        edit()
                    }
                }
                Spacer(Modifier.navigationBarsPadding())
            }
        }
    }
}
