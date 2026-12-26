package net.maxeo.casadoc.ui.studio

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.PlayButton
import net.maxeo.casadoc.ui.SeekBar
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.OverlayEdits
import net.maxeo.casadoc.video.VideoProject

/** I passaggi fra le due strisce, col dito o coi pulsanti: ognuno è un passo solo da annullare. */
internal class OverlayTools(private val s: EditorSession, private val pair: PairEditing, private val say: (UiText) -> Unit, private val seek: (Long) -> Unit) {
    /** Il pezzo [index] di A passa su B, e si apre lo spazio delle due camere per dire come sta sopra. */
    fun toSecond(index: Int, at: Long? = null) {
        val clip = s.project.clips.getOrNull(index) ?: return
        val next = OverlayEdits.toSecond(s.project, index, at) ?: return say(UiText(when {
            clip.second != null -> R.string.over_is_pair
            s.project.clips.size < 2 -> R.string.over_last
            else -> R.string.over_no_room
        }))
        s.step(next)
        // dal suo inizio: così forma e posizione valgono per tutto il pezzo
        seek(OverlayEdits.find(next, clip.id)?.at ?: 0)
        pair.enter()
        say(UiText(R.string.over_moved_second))
    }

    /** Lo spazio delle due camere sul pezzo [id] di B: se il cursore è altrove ci si va. */
    fun style(id: String) {
        val over = OverlayEdits.find(s.project, id) ?: return
        if (s.position !in over.at until over.until) seek(over.at)
        pair.enter()
    }

    fun toFirst(id: String, at: Long? = null) {
        if (pair.open) pair.leave()
        s.step(OverlayEdits.toFirst(s.project, id, at))
        s.clear()
        s.selected = s.project.clips.indexOfFirst { it.id == id }
        s.project.starts.getOrNull(s.selected)?.let(seek)
        say(UiText(R.string.over_moved_first))
    }

    fun drop(index: Int, id: String?, first: Boolean, at: Long) {
        if (id != null) if (first) toFirst(id, at) else s.step(OverlayEdits.move(s.project, id, at))
        else if (!first) toSecond(index, at)
        else {
            val clip = s.project.clips.getOrNull(index)?.id
            val next = OverlayEdits.reorder(s.project, index, at)
            if (next == s.project) return
            s.step(next)
            s.clear()
            s.selected = next.clips.indexOfFirst { it.id == clip }
        }
    }

    /** Quello che TalkBack può fare all'istante dove si è, senza toccare la striscia nel punto giusto. */
    @Composable
    fun spoken(): List<Pair<String, () -> Unit>> {
        val index = Edits.clipAt(s.project, s.position)
        val over = OverlayEdits.at(s.project, s.position)
        return buildList {
            if (index >= 0) add(stringResource(R.string.over_choose_first) to { s.clear(); s.selected = index })
            if (OverlayEdits.movable(s.project, index)) add(stringResource(R.string.over_to_second) to { toSecond(index) })
            if (over != null) {
                add(stringResource(R.string.over_choose_second) to { s.clear(); s.selectedOver = over.id })
                add(stringResource(R.string.over_to_first) to { toFirst(over.id) })
            }
        }
    }
}

/** A sinistra delle strisce: la lettera e l'occhio di A e di B, e l'altoparlante di A. Restano fermi mentre la striscia scorre. */
@Composable
internal fun StripHeaders(state: StripState, change: (VideoProject) -> Unit) {
    val p = state.project
    Box(Modifier.width(HEADER.dp).height(state.height.dp)) {
        Header(TOP, state.row, 0, if (p.hiddenFirst) EyeOffIcon else Icons.Eye, stringResource(R.string.over_show_first), !p.hiddenFirst) { change(p.copy(hiddenFirst = !it)) }
        Header(state.under, state.row, 1, if (p.hiddenSecond) EyeOffIcon else Icons.Eye, stringResource(R.string.over_show_second), !p.hiddenSecond) { change(p.copy(hiddenSecond = !it)) }
        Header(state.soundTop, state.sound, null, if (p.mutedFirst) SpeakerOffIcon else SpeakerIcon, stringResource(R.string.over_hear_first), !p.mutedFirst) { change(p.copy(mutedFirst = !it)) }
    }
}

@Composable
private fun Header(top: Int, height: Int, shot: Int?, icon: ImageVector, label: String, on: Boolean, change: (Boolean) -> Unit) =
    Row(Modifier.offset(y = top.dp).size(HEADER.dp, height.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .88f), RoundedCornerShape(topEnd = 8.dp, bottomEnd = 8.dp))
        .toggleable(on, role = Role.Switch, onValueChange = change).semantics { contentDescription = label },
        Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        if (shot != null) ShotBadge(shot, Modifier.alpha(if (on) 1f else .5f))
        Icon(icon, null, Modifier.size(20.dp), if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
    }

/** Finché si guarda a schermo intero: niente barre di Android, e girando il telefono si gira anche se la rotazione è bloccata. */
@Composable
internal fun WatchingWindow() {
    val activity = LocalContext.current as? Activity ?: return
    val view = LocalView.current
    DisposableEffect(activity) {
        val control = WindowCompat.getInsetsController(activity.window, view)
        val before = activity.requestedOrientation
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        control.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        control.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            activity.requestedOrientation = before
            control.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

/** Sopra il video a schermo intero: un tocco fa vedere e nasconde i comandi, che mentre va se ne vanno da soli. */
@Composable
internal fun WatchingControls(position: Long, length: Long, playing: Boolean, play: () -> Unit, seek: (Long) -> Unit, close: () -> Unit) {
    var shown by remember { mutableStateOf(true) }
    var touched by remember { mutableStateOf(0) }
    LaunchedEffect(shown, playing, touched) {
        if (!shown || !playing) return@LaunchedEffect
        delay(3000)
        shown = false
    }
    Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null, onClickLabel = stringResource(R.string.over_controls), role = Role.Button) { shown = !shown }) {
        if (!shown) return@Box
        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
            Box(Modifier.align(Alignment.TopStart).padding(8.dp).background(Color.Black.copy(alpha = .55f), RoundedCornerShape(24.dp))) {
                IconAction(Icons.Close, stringResource(R.string.over_full_close), tint = Color.White, onClick = close)
            }
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = .55f)).padding(horizontal = 16.dp, vertical = 8.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                PlayButton(playing, 56.dp, label = stringResource(R.string.common_play)) { touched++; play() }
                Column(Modifier.weight(1f)) {
                    SeekBar(position / 1e6, length / 1e6, { touched++; seek((it * 1_000_000).toLong()) }, Modifier.fillMaxWidth(), label = stringResource(R.string.video_position))
                    Text("${clock(position)} / ${clock(length)}", color = Color.White, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

private val EyeOffIcon = Icons.stroke("EyeOff", "M2 12q4-7 10-7t10 7q-4 7-10 7T2 12zM4 4l16 16")
private val SpeakerIcon = Icons.stroke("Speaker", "M4 9v6h4l5 4V5L8 9zM16 9a4 4 0 0 1 0 6M19 6a8 8 0 0 1 0 12")
private val SpeakerOffIcon = Icons.stroke("SpeakerOff", "M4 9v6h4l5 4V5L8 9zM16 9l5 6M21 9l-5 6")
internal val FullIcon = Icons.stroke("Full", "M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5")
internal val ToSecondIcon = Icons.stroke("ToSecond", "M4 4h16v6H4zM4 15h9M12 12v8M8 17l4 4 4-4")
internal val ToFirstIcon = Icons.stroke("ToFirst", "M4 14h16v6H4zM12 12V4M8 8l4-4 4 4")
