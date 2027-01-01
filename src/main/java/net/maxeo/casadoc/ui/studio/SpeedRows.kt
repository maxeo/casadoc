package net.maxeo.casadoc.ui.studio

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.media.SpeedScale
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.ui.SpeedPicker
import net.maxeo.casadoc.video.OverlayEdits
import net.maxeo.casadoc.video.Speed
import java.io.File
import net.maxeo.casadoc.studio.VideoCommands.PIECE
import net.maxeo.casadoc.studio.VideoCommands.SPEED
import net.maxeo.casadoc.studio.VideoCommands.MUTED
import androidx.compose.runtime.LaunchedEffect
import net.maxeo.casadoc.studio.VideoCommands

/** La velocità del pezzo [id], di A o di un'altra traccia; per una foto niente. */
@Composable
internal fun SpeedRows(id: String, s: EditorSession, sources: Sources) {
    val p = s.project
    val index = p.clips.indexOfFirst { it.id == id }
    val clip = p.clips.getOrNull(index)
    val over = OverlayEdits.find(p, id)
    val piece = clip ?: over ?: return
    if (clip?.still ?: over?.still == true) return
    // quanto durano gli audio serve a sapere fin dove possono arrivare
    LaunchedEffect(p.sounds.map { it.file }.toSet()) { withContext(Dispatchers.IO) { p.sounds.forEach { sources.length(it.file) } } }
    Text(stringResource(R.string.audio_speed), Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall)
    // un pezzo corto non può andare tanto veloce: se diventa meno di quello che si è chiesto, si riparte da quello che è
    var refused by remember { mutableIntStateOf(0) }
    key(id, refused) {
        SpeedPicker(piece.speed, SpeedScale.montage(Speed.fastest(piece)), { x ->
            s.run(VideoCommands.speed(PIECE of id, SPEED of x))
            if (s.project.clips.find { it.id == id }?.speed ?: OverlayEdits.find(s.project, id)?.speed != x) refused++
        }, live = false)
    }
    Note(stringResource(R.string.video_speed_length, clock(piece.length)))
    if (piece.speed < 1f) Note(stringResource(R.string.video_speed_jerky))
    val sound = clip?.sound ?: over?.sound ?: return
    val heard by produceState(false, piece) { value = withContext(Dispatchers.IO) { sources.audio(clip?.file ?: over!!.file) } }
    if (heard && (piece.speed < .5f || piece.speed > 2f)) Switch(stringResource(R.string.studio_mute), stringResource(R.string.video_speed_sound), sound.muted) { on ->
        s.run(VideoCommands.pieceSound(PIECE of id, MUTED of on))
    }
}
