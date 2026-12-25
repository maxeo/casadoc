package net.maxeo.casadoc.ui

import androidx.compose.ui.platform.LocalContext
import net.maxeo.casadoc.CasadocApp
import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.audio.FileAudioPlayer
import net.maxeo.casadoc.audio.FileAudioState
import net.maxeo.casadoc.audio.RepeatMode
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.ManifestItem
import net.maxeo.casadoc.media.Chapter
import net.maxeo.casadoc.media.LyricLine
import net.maxeo.casadoc.media.Lyrics
import net.maxeo.casadoc.media.Mp4
import net.maxeo.casadoc.media.Waveform
import net.maxeo.casadoc.media.longClock
import java.io.File

/** Suonerie e spartiti: non sono suoni registrati, li suona il sintetizzatore di Android. */
private val SCORES = setOf("mid", "midi", "imy", "ota", "xmf", "mxmf", "rtttl", "rtx")

/**
 * Un file audio da ascoltare, anche a schermo spento. [queue] sono gli altri audio della stessa cartella, nell'ordine in cui si
 * vedono ([file] compreso): finito uno si passa al successivo. Chiudendo la schermata l'ascolto finisce.
 */
@Composable
fun AudioFileScreen(model: AppViewModel, item: ManifestItem, file: File, queue: List<File>, actions: List<MenuAction>, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    if (FileTypes.extensionOf(file.name) in SCORES) ScoreScreen(model, item, file, actions, onClose)
    else SoundScreen(model.app.fileAudio, item, file, queue, actions, onClose)
}

/** Vero se la schermata sparisce perché la si è chiusa, non perché Android la ricrea o se la riprende mentre si ascolta, né perché si è chiuso il blocco. */
@Composable
private fun rememberLeaving(): () -> Boolean {
    val activity = LocalActivity.current
    val owner = LocalLifecycleOwner.current
    val lock = (LocalContext.current.applicationContext as CasadocApp).lock
    return { !lock.covering && (activity == null || activity.isFinishing || !activity.isChangingConfigurations && owner.lifecycle.currentState != Lifecycle.State.DESTROYED) }
}

@Composable
private fun ScoreScreen(model: AppViewModel, item: ManifestItem, file: File, actions: List<MenuAction>, onClose: () -> Unit) {
    val player = model.app.player
    val state by player.state.collectAsState()
    val leaving = rememberLeaving()
    DisposableEffect(file) {
        player.load(file.path, file, item.title, "CasaDoc", 0.0)
        onDispose { if (player.state.value.key == file.path && leaving()) player.stop() }
    }
    PanelScreen(item.title, onClose, stringResource(R.string.common_back), { OverflowMenu(stringResource(R.string.common_more), actions) }) {
        Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) {
            if (state.key == file.path) {
                val position by rememberPosition(player, state.key)
                Column(Modifier.widthIn(max = 520.dp)) { PlayerControls(player, state, position) }
            }
        }
    }
}

/** Quello che sta intorno a un audio: parole, capitoli, forma del suono. */
private class Extras(val lyrics: List<LyricLine>, val chapters: List<Chapter>)

private enum class SoundSheet { SPEED, TIMER, CHAPTERS, QUEUE }

@Composable
private fun SoundScreen(player: FileAudioPlayer, item: ManifestItem, file: File, queue: List<File>, actions: List<MenuAction>, onClose: () -> Unit) {
    val state by player.state.collectAsState()
    val leaving = rememberLeaving()
    DisposableEffect(file) {
        // gli spartiti li suona un altro lettore: nella coda non ci possono stare
        player.open(file, item.title, queue.filter { it == file || FileTypes.extensionOf(it.name) !in SCORES })
        onDispose { if (leaving()) player.close() }
    }
    val current = state.file ?: return
    val owner = LocalLifecycleOwner.current
    val position by produceState(player.position(), player, current) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = player.position()
                delay(100)
            }
        }
    }
    val extras by produceState(Extras(emptyList(), emptyList()), current) {
        value = Extras(emptyList(), emptyList())
        value = withContext(Dispatchers.IO) { Extras(Lyrics.beside(current), if (FileTypes.extensionOf(current.name) in setOf("m4b", "m4a", "mp4")) Mp4.chapters(current) else emptyList()) }
    }
    val wave by produceState<FloatArray?>(null, current) {
        value = null
        value = Waveform.of(current, 90)
    }
    val cover by produceState<ImageBitmap?>(null, state.cover) { value = state.cover?.let { b -> withContext(Dispatchers.IO) { decodeCover(b) } } }
    var sheet by remember { mutableStateOf<SoundSheet?>(null) }

    val title = state.title ?: player.nameOf(current)
    // le azioni sono del file da cui si è partiti: mentre se ne sente un altro non si mostrano, per non eliminare quello sbagliato
    PanelScreen(if (state.queue.size > 1) stringResource(R.string.common_position, state.queue.indexOf(current) + 1, state.queue.size) else item.title, onClose, stringResource(R.string.common_back), { if (current == file) OverflowMenu(stringResource(R.string.common_more), actions) }) {
        val problem = state.problem
        val names = @Composable { center: Boolean ->
            val align = if (center) TextAlign.Center else TextAlign.Start
            Text(title, Modifier.fillMaxWidth(), style = MaterialTheme.typography.headlineSmall, textAlign = align, maxLines = 3, overflow = TextOverflow.Ellipsis)
            val detail = listOfNotNull(state.artist, state.album).distinct().joinToString(" · ")
            if (detail.isNotEmpty()) Text(detail, Modifier.fillMaxWidth(), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge, textAlign = align, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        val controls = @Composable {
            if (problem != null) {
                if (state.queue.size > 1) SheetRow(Icons.List, stringResource(R.string.audio_others_in_folder)) { sheet = SoundSheet.QUEUE }
            } else SoundControls(player, state, position, wave, extras.chapters) { sheet = it }
        }
        // al posto della copertina: le parole se ci sono, o perché non si sente
        val lyrics = extras.lyrics.takeIf { it.isNotEmpty() }
        val main = @Composable { side: Dp ->
            if (problem != null) ProblemNote(problem.toString(), actions.firstOrNull { it.icon == Icons.Open && current == file })
            else if (lyrics != null) LyricsView(lyrics, position, player::seek)
            else Cover(cover, Modifier.sizeIn(maxWidth = side, maxHeight = side))
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            if (maxWidth > 600.dp && maxWidth > maxHeight) Row(Modifier.fillMaxSize().padding(horizontal = 24.dp), Arrangement.spacedBy(28.dp), Alignment.CenterVertically) {
                Box(Modifier.weight(1f).fillMaxHeight().padding(vertical = 12.dp), Alignment.Center) {
                    main(320.dp)
                }
                Column(Modifier.weight(1.3f).verticalScroll(rememberScrollState())) {
                    names(false)
                    controls()
                }
            } else Column(Modifier.fillMaxSize().padding(horizontal = 24.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 14.dp), Alignment.Center) {
                    main(340.dp)
                }
                if (lyrics != null && problem == null && cover != null) Cover(cover, Modifier.sizeIn(maxWidth = 120.dp, maxHeight = 120.dp))
                Column(Modifier.widthIn(max = 560.dp).padding(bottom = 16.dp)) {
                    names(true)
                    controls()
                }
            }
        }
    }
    sheet?.let { SoundSheets(player, state, it, extras.chapters, position) { sheet = null } }
}

private fun decodeCover(b: ByteArray): ImageBitmap? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(b, 0, b.size, o)
    if (o.outWidth <= 0) return null
    var sample = 1
    while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= 700) sample *= 2
    return BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
}

@Composable
private fun Cover(cover: ImageBitmap?, modifier: Modifier) {
    if (cover != null) Image(cover, stringResource(R.string.audio_cover), modifier.clip(MaterialTheme.shapes.large), contentScale = ContentScale.Fit)
    else Surface(modifier.aspectRatio(1f), MaterialTheme.shapes.large, MaterialTheme.colorScheme.primaryContainer) {
        Box(contentAlignment = Alignment.Center) { Icon(Icons.Wave, null, Modifier.size(110.dp), MaterialTheme.colorScheme.onPrimaryContainer) }
    }
}

@Composable
private fun SoundControls(player: FileAudioPlayer, state: FileAudioState, position: Double, wave: FloatArray?, chapters: List<Chapter>, onSheet: (SoundSheet) -> Unit) {
    var dragging by remember { mutableStateOf<Double?>(null) }
    val at = dragging ?: position
    if (chapters.isNotEmpty()) chapters.lastOrNull { it.start <= at + 0.05 }?.let {
        Text(it.title, Modifier.fillMaxWidth().padding(top = 6.dp), MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (state.seekable && state.duration > 0) SeekBar(position, state.duration, player::seek, Modifier.fillMaxWidth(), wave = wave) { dragging = it }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        Text(longClock(at), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
        if (state.duration > 0) Text(longClock(state.duration), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        if (state.queue.size > 1) IconAction(PlayerIcons.Previous, stringResource(R.string.audio_previous)) { player.previous() }
        SkipButton(false) { player.skip(-15.0) }
        PlayButton(state.playing, 68.dp, onClick = player::toggle)
        SkipButton(true) { player.skip(15.0) }
        if (state.queue.size > 1) IconAction(PlayerIcons.Next, stringResource(R.string.audio_next), enabled = state.repeat == RepeatMode.ALL || state.queue.last() != state.file) { player.next() }
    }
    val left by produceState<Long?>(null, state.sleepAt) {
        while (state.sleepAt != null) {
            value = (state.sleepAt - SystemClock.elapsedRealtime()).coerceAtLeast(0) / 1000
            delay(500)
        }
        value = null
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        BarButton(PlayerIcons.Tune, speedLabel(state.speed), color = if (state.speed == 1f) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary) { onSheet(SoundSheet.SPEED) }
        val repeat = state.repeat
        BarButton(if (repeat == RepeatMode.ONE) PlayerIcons.RepeatOne else PlayerIcons.Repeat, when (repeat) { RepeatMode.OFF -> stringResource(R.string.audio_repeat); RepeatMode.ONE -> stringResource(R.string.audio_repeat_one); RepeatMode.ALL -> stringResource(R.string.audio_repeat_all) },
            color = if (repeat == RepeatMode.OFF) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary) {
            player.setRepeat(when (repeat) { RepeatMode.OFF -> RepeatMode.ONE; RepeatMode.ONE -> if (state.queue.size > 1) RepeatMode.ALL else RepeatMode.OFF; RepeatMode.ALL -> RepeatMode.OFF })
        }
        val timed = state.sleepAt != null || state.sleepAtEnd
        BarButton(PlayerIcons.Timer, left?.let { longClock(it.toDouble()) } ?: if (state.sleepAtEnd) stringResource(R.string.audio_timer_end) else stringResource(R.string.audio_timer), color = if (timed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) { onSheet(SoundSheet.TIMER) }
        if (chapters.isNotEmpty()) BarButton(Icons.List, stringResource(R.string.audio_chapters), color = MaterialTheme.colorScheme.onSurfaceVariant) { onSheet(SoundSheet.CHAPTERS) }
        if (state.queue.size > 1) BarButton(PlayerIcons.Queue, stringResource(R.string.audio_queue), color = MaterialTheme.colorScheme.onSurfaceVariant) { onSheet(SoundSheet.QUEUE) }
    }
}

/** Le parole, con la riga che si canta sempre in vista; toccandone una l'audio ci va. */
@Composable
private fun LyricsView(lines: List<LyricLine>, position: Double, onSeek: (Double) -> Unit) {
    val now = Lyrics.current(lines, position)
    val list = rememberLazyListState()
    LaunchedEffect(now) { if (now >= 0 && !list.isScrollInProgress) list.animateScrollToItem((now - 2).coerceAtLeast(0)) }
    LazyColumn(Modifier.fillMaxSize(), list) {
        itemsIndexed(lines) { i, l ->
            Text(l.text.ifEmpty { "♪" }, Modifier.fillMaxWidth().clickable { onSeek(l.start) }.heightIn(min = 48.dp).padding(vertical = 10.dp),
                if (i == now) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.titleLarge,
                fontWeight = if (i == now) FontWeight.Bold else FontWeight.Normal, textAlign = TextAlign.Center)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SoundSheets(player: FileAudioPlayer, state: FileAudioState, sheet: SoundSheet, chapters: List<Chapter>, position: Double, onClose: () -> Unit) =
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        LazyColumn(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
            when (sheet) {
                SoundSheet.SPEED -> item {
                    SheetTitle(stringResource(R.string.audio_speed))
                    SpeedChips(state.speed, player::setSpeed)
                }
                SoundSheet.TIMER -> item {
                    SheetTitle(stringResource(R.string.audio_stop_playing))
                    if (state.sleepAt != null || state.sleepAtEnd) SheetRow(Icons.Close, stringResource(R.string.audio_timer_remove)) { player.sleepIn(null); onClose() }
                    SheetRow(PlayerIcons.Timer, stringResource(R.string.audio_timer_at_end)) { player.sleepAtEnd(); onClose() }
                    for (m in listOf(5, 15, 30, 45, 60, 90)) SheetRow(PlayerIcons.Timer, stringResource(R.string.audio_timer_in, m)) { player.sleepIn(m); onClose() }
                }
                SoundSheet.CHAPTERS -> {
                    item { SheetTitle(stringResource(R.string.audio_chapters)) }
                    val now = chapters.indexOfLast { it.start <= position + 0.05 }
                    itemsIndexed(chapters) { i, c -> SheetRow(if (i == now) Icons.Play else Icons.List, c.title, longClock(c.start)) { player.seek(c.start); onClose() } }
                }
                SoundSheet.QUEUE -> {
                    item { SheetTitle(stringResource(R.string.audio_in_folder)) }
                    itemsIndexed(state.queue) { i, f -> SheetRow(if (f == state.file) Icons.Play else Icons.Wave, player.nameOf(f)) { player.jump(i); onClose() } }
                }
            }
        }
    }
