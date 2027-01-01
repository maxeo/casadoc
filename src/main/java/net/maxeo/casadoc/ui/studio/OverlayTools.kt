package net.maxeo.casadoc.ui.studio

import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import net.maxeo.casadoc.video.KeepEdits
import net.maxeo.casadoc.video.OverlayEdits
import net.maxeo.casadoc.video.SoundEdits
import net.maxeo.casadoc.video.Tracks
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.studio.VideoCommands.PIECE
import net.maxeo.casadoc.studio.VideoCommands.TRACK
import net.maxeo.casadoc.studio.VideoCommands.PLACE
import net.maxeo.casadoc.studio.VideoCommands.SOUND
import net.maxeo.casadoc.studio.VideoCommands.ON
import net.maxeo.casadoc.studio.VideoOrder
import net.maxeo.casadoc.studio.VideoCommands

/** I passaggi fra le tracce, col dito o coi pulsanti: ognuno è un passo solo da annullare. */
internal class OverlayTools(private val s: EditorSession, private val pair: PairEditing, private val say: (UiText) -> Unit, private val seek: (Long) -> Unit, private val open: (Sheet) -> Unit) {
    /** Il pezzo [index] di A passa sulla traccia [track], e si apre lo spazio delle due camere per dire come sta sopra. */
    private fun raise(index: Int, track: Int, at: Long? = null) {
        val clip = s.project.clips.getOrNull(index) ?: return
        if (s.run(VideoCommands.move(PIECE of clip.id, TRACK of track, PLACE of at))) style(clip.id, start = true)
    }

    /** Il pezzo [id] di A, di cui si tiene solo una parte, passa intero sopra gli altri: così sotto c'è qualcosa. [leave] chiude lo spazio da cui si viene, se si può. */
    fun above(id: String, leave: () -> Unit) {
        // chi lascia lo spazio finisce il gesto: prima si guarda se si può
        if (!movable(s.project.clips.indexOfFirst { it.id == id })) return
        if (KeepEdits.lift(s.project, s.project.clips.indexOfFirst { it.id == id }) == null) return say(UiText(R.string.over_no_room, shotLetter(Tracks.SECOND)))
        leave()
        if (!s.run(VideoCommands.lift(PIECE of id))) return
        s.clear()
        s.selectedOver = id
        val over = OverlayEdits.find(s.project, id) ?: return
        if (s.position !in over.at until over.until) seek(over.at)
        say(UiText(R.string.over_moved, shotLetter(over.track)))
    }

    /** Se il pezzo di A può passare su un'altra traccia; se no dice perché. */
    private fun movable(index: Int): Boolean {
        if (OverlayEdits.movable(s.project, index)) return true
        say(UiText(if (s.project.clips.getOrNull(index)?.second != null) R.string.over_is_pair else R.string.over_last))
        return false
    }

    /** Il foglio con le tracce dove può andare quello che è scelto. */
    fun choose() {
        val held = held() ?: return
        if (held.id == null && !movable(held.index)) return
        open(Sheet.Move(held))
    }

    private fun held() = s.selectedSound?.let { Held(-1, it, true) } ?: s.selectedOver?.let { Held(-1, it) } ?: s.selected.takeIf { it >= 0 && s.markEnd == null }?.let { Held(it, null) }

    /** Lo spazio delle due camere sul pezzo [id]: se il cursore è altrove ci si va; con [start] sempre, così forma e posizione valgono per tutto il pezzo. */
    fun style(id: String, start: Boolean = false) {
        val over = OverlayEdits.find(s.project, id) ?: return
        if (start || s.position !in over.at until over.until) seek(over.at)
        pair.enter(over.track)
    }

    fun toFirst(id: String, at: Long? = null) {
        if (pair.open) pair.leave()
        s.run(VideoCommands.move(PIECE of id, TRACK of 0, PLACE of at))
        s.clear()
        s.selected = s.project.clips.indexOfFirst { it.id == id }
        s.project.starts.getOrNull(s.selected)?.let(seek)
        say(UiText(R.string.over_moved, shotLetter(0)))
    }

    fun move(held: Held, track: Int) = move(held, track, null)

    /** [held] passa sulla traccia [track], 0 la A, restando dov'è o andando ad [at]. */
    fun move(held: Held, track: Int, at: Long?) {
        val p = s.project
        val id = held.id
        if (held.sound) {
            val sound = SoundEdits.find(p, id) ?: return
            if (!s.run(VideoCommands.moveSound(SOUND of sound.id, TRACK of track, PLACE of at))) return
            val now = SoundEdits.find(s.project, id)?.track ?: return
            if (now != sound.track) say(UiText(R.string.over_moved_sound, now))
        } else if (id == null) {
            if (track > 0) return raise(held.index, track, at)
            val clip = p.clips.getOrNull(held.index)?.id ?: return
            s.run(VideoCommands.move(PIECE of clip, TRACK of 0, PLACE of (at ?: return)))
            if (s.project == p) return
            s.clear()
            s.selected = s.project.clips.indexOfFirst { it.id == clip }
        } else if (track == 0) toFirst(id, at) else {
            val over = OverlayEdits.find(p, id) ?: return
            if (!s.run(VideoCommands.move(PIECE of id, TRACK of track, PLACE of at))) return
            val now = OverlayEdits.find(s.project, id)?.track ?: return
            if (now != over.track) say(UiText(R.string.over_moved, shotLetter(now)))
        }
    }

    /** Quello che TalkBack può fare all'istante dove si è, senza toccare la striscia nel punto giusto. */
    @Composable
    fun spoken(): List<Pair<String, () -> Unit>> {
        val p = s.project
        val index = Edits.clipAt(p, s.position)
        return buildList {
            if (index >= 0) add(stringResource(R.string.over_choose, shotLetter(0)) to { s.clear(); s.selected = index })
            for (o in OverlayEdits.all(p, s.position)) add(stringResource(R.string.over_choose, shotLetter(o.track)) to { s.clear(); s.selectedOver = o.id })
            for (m in p.sounds) if (s.position >= m.at && s.position < m.until) add(stringResource(if (m.recorded) R.string.voice_choose else R.string.over_choose_sound, m.track) to { s.clear(); s.selectedSound = m.id })
            if (held() != null) add(stringResource(R.string.over_move) to ::choose)
        }
    }
}

/**
 * A sinistra delle strisce: la lettera e l'occhio di ogni traccia, e gli altoparlanti. Restano fermi mentre il video scorre, e vanno su e giù con le
 * tracce.
 */
@Composable
internal fun StripHeaders(state: StripState, hold: StripHold, change: (VideoOrder) -> Unit) {
    val p = state.project
    Box(Modifier.offset(y = TOP.dp).width(HEADER.dp).height((state.height - TOP).dp).verticalScroll(hold.scroll)) {
        Box(Modifier.width(HEADER.dp).height((state.rows.bottom - TOP).dp)) {
            for (row in state.rows.all) if (!row.fresh) key(row.kind, row.track) {
                // la traccia di quello che è scelto è accesa; una ripresa a due camere sta su due
                val on = state.lit(row)
                val place = Modifier.offset(y = (row.top - TOP).dp).size(HEADER.dp, row.height.dp).semantics { if (on) selected = true }
                CompositionLocalProvider(LocalLit provides on) {
                when (row.kind) {
                    StripRows.Kind.VIDEO -> if (row.track == 0) Header(place, p.hiddenFirst, EyeOffIcon, Icons.Eye, stringResource(R.string.over_show, shotLetter(0)), 0) { change(VideoCommands.showTrack(TRACK of 0, ON of !it)) }
                        else TrackHeader(place, p, row.track, change)
                    StripRows.Kind.FIRST_SOUND -> Header(place, p.mutedFirst, SpeakerOffIcon, SpeakerIcon, stringResource(R.string.over_hear, shotLetter(0)), null) { change(VideoCommands.hearTrack(TRACK of 0, ON of !it)) }
                    StripRows.Kind.SOUND -> (row.track in p.mutedSounds).let { muted ->
                        Header(place, muted, SpeakerOffIcon, if (p.sounds.filter { it.track == row.track }.all { it.recorded }) Icons.Mic else Icons.Music, stringResource(R.string.over_hear_sound, row.track), null, "${row.track}") { change(VideoCommands.hearSounds(TRACK of row.track, ON of !it)) }
                    }
                    StripRows.Kind.LANES -> Unit
                }
                }
            }
        }
    }
}

/** Un interruttore: [off] è spento, e allora l'icona è [offIcon]. */
@Composable
private fun Header(modifier: Modifier, off: Boolean, offIcon: ImageVector, onIcon: ImageVector, label: String, shot: Int?, number: String? = null, change: (Boolean) -> Unit) =
    HeaderBox(modifier.headerBack().toggleable(!off, role = Role.Switch) { change(!it) }.semantics { contentDescription = label }) {
        if (shot != null) ShotBadge(shot, Modifier.alpha(if (off) .5f else 1f))
        if (number != null) Text(number, fontWeight = FontWeight.Bold, fontSize = (14 / LocalDensity.current.fontScale).sp, color = headerInk(!off))
        Icon(if (off) offIcon else onIcon, null, Modifier.size(20.dp), headerInk(!off))
    }

/** Una traccia sopra la A: toccandola si dice se si vede e se si sente. */
@Composable
private fun TrackHeader(modifier: Modifier, p: VideoProject, track: Int, change: (VideoOrder) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val letter = shotLetter(track)
    val hidden = p.hidden(track)
    val muted = track in p.mutedTracks
    val label = stringResource(R.string.over_track, letter)
    val state = listOfNotNull(stringResource(R.string.over_hidden).takeIf { hidden }, stringResource(R.string.over_muted).takeIf { muted }).joinToString(", ")
    Box(modifier) {
        HeaderBox(Modifier.fillMaxSize().headerBack().clickable(role = Role.Button) { open = true }.semantics {
            contentDescription = label
            if (state.isNotEmpty()) stateDescription = state
        }) {
            ShotBadge(track, Modifier.alpha(if (hidden) .5f else 1f))
            Icon(if (hidden) EyeOffIcon else if (muted) SpeakerOffIcon else Icons.Eye, null, Modifier.size(20.dp), headerInk(!hidden && !muted))
        }
        DropdownMenu(open, { open = false }) {
            @Composable fun choice(name: Int, on: Boolean, next: (Boolean) -> VideoOrder) = DropdownMenuItem({ Text(stringResource(name, letter)) }, { change(next(on)) },
                Modifier.semantics {
                    role = Role.Checkbox
                    toggleableState = ToggleableState(on)
                }, { Checkbox(on, null) })
            choice(R.string.over_show, !hidden) { VideoCommands.showTrack(TRACK of track, ON of it) }
            choice(R.string.over_hear, !muted) { VideoCommands.hearTrack(TRACK of track, ON of it) }
        }
    }
}

@Composable
private fun Modifier.headerBack(): Modifier {
    val shape = RoundedCornerShape(topEnd = 8.dp, bottomEnd = 8.dp)
    return if (LocalLit.current) background(MaterialTheme.colorScheme.secondaryContainer, shape).border(2.dp, Color.White, shape)
        else background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .88f), shape)
}

/** La traccia è quella di quello che è scelto. */
private val LocalLit = compositionLocalOf { false }

@Composable
private fun headerInk(on: Boolean) = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant

@Composable
private fun HeaderBox(modifier: Modifier, content: @Composable RowScope.() -> Unit) = Row(modifier, Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally), Alignment.CenterVertically, content)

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
internal val MoveIcon = Icons.stroke("MoveTrack", "M4 4h16v6H4zM4 15h9M12 12v8M8 17l4 4 4-4")
internal val ToFirstIcon = Icons.stroke("ToFirst", "M4 14h16v6H4zM12 12V4M8 8l4-4 4 4")
