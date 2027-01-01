package net.maxeo.casadoc.ui.studio

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.PhotoEditor
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.SheetRow
import net.maxeo.casadoc.ui.window.AlertDialog
import net.maxeo.casadoc.video.PatchEdits
import net.maxeo.casadoc.studio.VideoCommands.PIECE
import net.maxeo.casadoc.studio.VideoCommands.PATCH
import net.maxeo.casadoc.studio.VideoCommands.END
import net.maxeo.casadoc.studio.VideoCommands.TIME
import net.maxeo.casadoc.studio.VideoCommands.BY
import net.maxeo.casadoc.studio.VideoCommands

/** Solo per le riprese, di A o di un'altra traccia: il fotogramma sotto l'indicatore si ritocca nell'editor avanzato, e i ritocchi già fatti si cambiano. */
@Composable
internal fun FrameRows(id: String, s: EditorSession, photos: PhotoEditor, sources: Sources, open: (Sheet) -> Unit, close: () -> Unit) {
    val piece = PatchEdits.find(s.project, id) ?: return
    val inside = piece.time(s.position) != null
    SheetRow(Icons.Retouch, stringResource(R.string.video_frame_edit), stringResource(if (inside) R.string.video_frame_detail else R.string.video_freeze_move)) {
        close()
        if (inside) photos.frame(s, id, sources)
    }
    piece.patches.forEachIndexed { i, p ->
        SheetRow(Icons.Photo, stringResource(R.string.video_frame_number, i + 1), piece.shown(p)?.let(::range) ?: stringResource(R.string.video_frame_out)) { open(Sheet.Frame(id, p.id)) }
    }
}

/** Da dove a dove vale un ritocco, e riaprirlo o toglierlo. Ogni tocco è un passo da annullare. */
@Composable
internal fun FrameSheet(sheet: Sheet.Frame, s: EditorSession, photos: PhotoEditor, sources: Sources, close: () -> Unit) {
    val piece = PatchEdits.find(s.project, sheet.clip) ?: return
    val i = piece.patches.indexOfFirst { it.id == sheet.patch }
    val patch = piece.patches.getOrNull(i) ?: return
    val shown = piece.shown(patch)
    Title(stringResource(R.string.video_frame_number, i + 1))
    if (shown == null) Note(stringResource(R.string.video_frame_out))
    if (PatchEdits.covered(piece, patch)) Note(stringResource(R.string.video_frame_covered))
    val here = piece.time(s.position)
    val scope = rememberCoroutineScope()
    // il fotogramma sotto l'indicatore può essere cominciato un po' prima; si cerca quando si preme, se no può essere ancora quello di dov'era l'indicatore
    fun cut(end: Boolean) = here?.let { time -> scope.launch {
        val f = withContext(Dispatchers.IO) { sources.frameAt(piece.file, time) }
        s.run(VideoCommands.patchEdge(PIECE of sheet.clip, PATCH of sheet.patch, END of end, TIME of if (end) PatchEdits.until(f) else f))
    } }
    if (shown != null) for (end in listOf(false, true)) {
        val name = stringResource(if (end) R.string.video_frame_end else R.string.video_frame_start)
        // coi caratteri grandi i pulsanti vanno sotto
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp), Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
            Text("$name  ${clock(if (end) shown.last else shown.first)}", Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                for (more in listOf(false, true)) {
                    val amount = (if (more) "+" else "−") + stringResource(R.string.studio_seconds, Formats.decimal(STEP / 1_000_000.0))
                    OutlinedButton({ s.run(VideoCommands.patchNudge(PIECE of sheet.clip, PATCH of sheet.patch, END of end, BY of if (more) STEP else -STEP)) },
                        Modifier.heightIn(min = 48.dp).semantics { contentDescription = "$name $amount" }, contentPadding = PaddingValues(horizontal = 12.dp)) { Text(amount) }
                }
                OutlinedButton({ cut(end) }, Modifier.heightIn(min = 48.dp), enabled = here != null, contentPadding = PaddingValues(horizontal = 12.dp)) { Text(stringResource(if (end) R.string.zones_to else R.string.zones_from)) }
            }
        }
    }
    SheetRow(Icons.Retouch, stringResource(R.string.video_frame_again)) {
        close()
        photos.frame(s, sheet.clip, sources, sheet.patch)
    }
    SheetRow(Icons.Trash, stringResource(R.string.video_frame_remove)) {
        close()
        s.run(VideoCommands.removePatch(PIECE of sheet.clip, PATCH of sheet.patch))
    }
}

/** È cambiata quasi tutta l'immagine: per un colore o un filtro c'è un modo che segue il video. [keep] anche chiudendo. */
@Composable
internal fun WholeFrameDialog(keep: () -> Unit, color: () -> Unit) = AlertDialog(
    onDismissRequest = keep,
    title = { Text(stringResource(R.string.video_frame_whole_title), style = MaterialTheme.typography.headlineSmall) },
    text = { Text(stringResource(R.string.video_frame_whole), style = MaterialTheme.typography.bodyLarge) },
    confirmButton = { TextButton(color) { Text(stringResource(R.string.video_frame_use_color)) } },
    dismissButton = { TextButton(keep) { Text(stringResource(R.string.video_frame_keep)) } },
)

private const val STEP = 100_000L
