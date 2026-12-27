package net.maxeo.casadoc.ui.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.studio.VoiceOver.Phase
import net.maxeo.casadoc.video.Sound

/** In cima mentre si registra la voce, al posto della barra dell'editor. */
@Composable
internal fun VoiceTitle() = Box(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 4.dp), Alignment.CenterStart) {
    Text(stringResource(R.string.voice_record), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

/** Il conto alla rovescia sopra il video: toccandolo si comincia subito. TalkBack lo dice una volta sola, così tace quando si registra. */
@Composable
internal fun VoiceCountdown(count: Int, skip: () -> Unit) {
    val soon = stringResource(R.string.voice_countdown)
    val now = stringResource(R.string.voice_skip)
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .4f)).clickable(onClick = skip).clearAndSetSemantics {
        contentDescription = soon
        role = Role.Button
        liveRegion = LiveRegionMode.Polite
        onClick(now) { skip(); true }
    }, Alignment.Center) { Text("$count", color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.displayLarge) }
}

/** Al posto degli strumenti: il pulsante rosso, il tempo, il livello del microfono, l'audio del video e Annulla. */
@Composable
internal fun VoiceBar(voice: VoiceOver, record: () -> Unit) = Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // sui telefoni coricati l'altezza serve al video
        if (maxWidth >= 600.dp) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Cancel(voice)
            RecordButton(voice, record)
            Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
                Elapsed(voice, TextAlign.Start)
                Level(voice)
            }
            VideoSound(voice, Modifier.weight(1.4f))
        } else Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f), Alignment.CenterStart) { Cancel(voice) }
                RecordButton(voice, record)
                Box(Modifier.weight(1f), Alignment.CenterEnd) { Elapsed(voice, TextAlign.End) }
            }
            Level(voice)
            VideoSound(voice, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Cancel(voice: VoiceOver) = TextButton(voice::cancel, Modifier.heightIn(min = 48.dp), enabled = voice.phase != Phase.SAVING) { Text(stringResource(R.string.common_cancel)) }

@Composable
private fun RecordButton(voice: VoiceOver, record: () -> Unit) {
    val going = voice.phase == Phase.RECORDING
    val waiting = voice.phase == Phase.STARTING || voice.phase == Phase.SAVING
    val label = stringResource(if (going) R.string.voice_stop else if (voice.phase == Phase.SAVING) R.string.voice_saving else R.string.voice_start)
    Box(Modifier.size(72.dp).clip(CircleShape).background(Color.White).padding(4.dp).clip(CircleShape).background(RED)
        .clickable(enabled = !waiting, role = Role.Button) { if (going) voice.stop() else if (voice.phase == Phase.COUNTING) voice.skipCount() else record() }
        .semantics { contentDescription = label }, Alignment.Center) {
        if (waiting) CircularProgressIndicator(Modifier.size(32.dp).clearAndSetSemantics { }, Color.White)
        else Icon(if (going) Icons.Stop else Icons.Mic, null, Modifier.size(32.dp), Color.White)
    }
}

/** Il tempo cambia in continuazione: TalkBack lo legge solo a chi ci va sopra. */
@Composable
private fun Elapsed(voice: VoiceOver, align: TextAlign) =
    Text(clock(voice.elapsed), textAlign = align, maxLines = 1, style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"), color = if (voice.phase == Phase.RECORDING) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)

@Composable
private fun Level(voice: VoiceOver) = Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest).clearAndSetSemantics { }) {
    // la radice alza la voce normale, che di picco sta fra un decimo e metà
    Box(Modifier.fillMaxWidth(kotlin.math.sqrt(voice.level)).fillMaxHeight().background(if (voice.level > .97f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary))
}

@Composable
private fun VideoSound(voice: VoiceOver, modifier: Modifier) =
    Row(modifier.toggleable(voice.videoSound, enabled = voice.phase != Phase.SAVING, role = Role.Switch, onValueChange = voice::changeSound).heightIn(min = 52.dp).padding(horizontal = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.voice_video_sound), style = MaterialTheme.typography.bodyLarge)
            if (!voice.headphones) Text(stringResource(R.string.voice_video_sound_detail), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(voice.videoSound, null, enabled = voice.phase != Phase.SAVING)
    }

/** Finita la registrazione: si riascolta, si rifà o si tiene. */
@Composable
internal fun VoiceReviewBar(voice: VoiceOver, sound: Sound, playing: Boolean, replay: () -> Unit, redo: () -> Unit) = Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
    Column(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.voice_recorded, clock(sound.length)), Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
            textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            CompositionLocalProvider(LocalToolWidth provides maxWidth / 3) { Row(Modifier.fillMaxWidth()) { ReviewButtons(voice, playing, replay, redo) } }
        }
    }
}

@Composable
private fun RowScope.ReviewButtons(voice: VoiceOver, playing: Boolean, replay: () -> Unit, redo: () -> Unit) {
    Box(Modifier.weight(1f), Alignment.Center) { ToolButton(if (playing) Icons.Pause else Icons.Play, stringResource(if (playing) R.string.studio_pause else R.string.voice_replay), onClick = replay) }
    Box(Modifier.weight(1f), Alignment.Center) { ToolButton(Icons.Mic, stringResource(R.string.voice_again), onClick = redo) }
    Box(Modifier.weight(1f), Alignment.Center) { ToolButton(Icons.Check, stringResource(R.string.common_done), onClick = voice::done) }
}

/** Il rosso di chi registra, uguale in tutti i temi. */
private val RED = Color(0xFFD32F2F)
