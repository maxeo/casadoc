package net.maxeo.casadoc.ui.studio

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.PhotoEditor
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.SheetRow
import net.maxeo.casadoc.video.PhotoEdits

/** «Modifica»: quello che si può fare al pezzo [id], di A o di un'altra traccia. Ogni novità è una riga. */
@Composable
internal fun ClipSheet(id: String, s: EditorSession, photos: PhotoEditor, close: () -> Unit) {
    Title(stringResource(R.string.video_clip_edit))
    PhotoEdits.find(s.project, id)?.let { PhotoRows(it, s, photos, close) }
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
        photos.original(s, photo)
    }
}
