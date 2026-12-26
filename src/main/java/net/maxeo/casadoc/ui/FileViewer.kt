package net.maxeo.casadoc.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.stringResource
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.books.Books
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.ManifestItem
import java.io.File

/** Il visore giusto per un file, in sola lettura; da un archivio o da un'email se ne aprono altri sopra. [queue]: gli audio della stessa cartella; [search]: la parola con cui lo si è trovato. */
@Composable
fun FileViewer(model: AppViewModel, item: ManifestItem, file: File, kind: FileKind, actions: List<MenuAction>, onShare: () -> Unit, queue: List<File> = listOf(file), search: String? = null, onClose: () -> Unit) {
    val all = listOf(MenuAction(Icons.Share, stringResource(R.string.common_share), run = onShare)) + actions
    when (kind) {
        FileKind.PDF -> PdfViewer(model.locks, item, file, actions, onShare, model::say, false, null, {}, {}, null, {}, {}, onClose, search = search)
        FileKind.PHOTO, FileKind.VIDEO -> MediaViewer(listOf(item), mapOf(item.id to kind), item.id, { file }, { all }, onClose)
        FileKind.ARCHIVE -> ArchiveViewer(model, item, file, all, onClose)
        FileKind.AUDIO -> AudioFileScreen(model, item, file, queue, all, onClose)
        // i libri si leggono e si ascoltano nel loro lettore, che sta sopra a tutto
        FileKind.PAGE, FileKind.OTHER -> if (Books.isText(file.name)) LaunchedEffect(file) {
            model.app.books.read(file.path, item.title)
            onClose()
        } else PageViewer(model, item, file, actions, onShare, onClose, search)
    }
}
