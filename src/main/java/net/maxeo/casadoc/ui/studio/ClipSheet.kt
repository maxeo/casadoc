package net.maxeo.casadoc.ui.studio

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.PhotoEditor
import net.maxeo.casadoc.R
import net.maxeo.casadoc.VideoEditor
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.SheetRow
import net.maxeo.casadoc.ui.photoedit.ImproveIcon
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.PhotoEdits
import net.maxeo.casadoc.video.Pose
import net.maxeo.casadoc.video.poseOf
import net.maxeo.casadoc.studio.VideoCommands.PIECE
import net.maxeo.casadoc.studio.VideoCommands

/** «Modifica»: quello che si può fare al pezzo [id], di A o di un'altra traccia. Ogni novità è una riga. */
@Composable
internal fun ClipSheet(id: String, s: EditorSession, editor: VideoEditor, photos: PhotoEditor, sources: Sources, hide: (String) -> Unit, keep: (String) -> Unit, improve: (String) -> Unit, open: (Sheet) -> Unit, close: () -> Unit) {
    Title(stringResource(R.string.video_clip_edit))
    s.project.poseOf(id)?.let { PoseRows(id, it, s) }
    SpeedRows(id, s, sources)
    FreezeRow(id, s, editor, sources, close)
    FrameRows(id, s, photos, sources, open, close)
    SheetRow(ImproveIcon, stringResource(R.string.improve), stringResource(R.string.improve_detail)) {
        close()
        improve(id)
    }
    SheetRow(ZoneIcon, stringResource(R.string.zones_title), stringResource(R.string.zones_title_detail)) {
        close()
        hide(id)
    }
    SheetRow(KeepIcon, stringResource(R.string.keep_title), stringResource(R.string.keep_detail)) {
        close()
        keep(id)
    }
    PhotoEdits.find(s.project, id)?.let { PhotoRows(it, s, photos, close) }
}

/** Solo per le riprese di A: il fotogramma è quello sotto l'indicatore, che deve stare sul pezzo. */
@Composable
private fun FreezeRow(id: String, s: EditorSession, editor: VideoEditor, sources: Sources, close: () -> Unit) {
    val index = s.project.clips.indexOfFirst { it.id == id && !it.still }
    if (index < 0) return
    val inside = Edits.clipAt(s.project, s.position) == index
    SheetRow(Icons.Photo, stringResource(R.string.video_freeze), if (inside) null else stringResource(R.string.video_freeze_move)) {
        close()
        if (inside) editor.freeze(s)
    }
}

/** Il foglio resta aperto: si può girare più volte, e ogni tocco è un passo da annullare. */
@Composable
private fun PoseRows(id: String, pose: Pose, s: EditorSession) {
    SheetRow(Icons.Rotate, stringResource(R.string.studio_rotate), pose.turn.takeIf { it != 0 }?.let { "$it°" }) { s.run(VideoCommands.turn(PIECE of id)) }
    Switch(stringResource(R.string.studio_mirror), null, pose.mirror) { s.run(VideoCommands.mirror(PIECE of id)) }
}

/** Solo per le foto: l'editor avanzato, e il ritorno a quella di partenza. */
@Composable
private fun PhotoRows(photo: PhotoEdits.Piece, s: EditorSession, photos: PhotoEditor, close: () -> Unit) {
    SheetRow(Icons.Retouch, stringResource(R.string.video_photo_open), null) {
        close()
        photos.open(s.project.id, photo.id)
    }
    if (photo.made != null) SheetRow(Icons.Undo, stringResource(R.string.video_photo_original), null) {
        close()
        s.run(VideoCommands.photoOriginal(PIECE of photo.id))
    }
}
