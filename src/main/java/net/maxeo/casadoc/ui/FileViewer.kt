package net.maxeo.casadoc.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.books.Books
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.ManifestItem
import net.maxeo.casadoc.ui.files.InfoSheet
import java.io.File

/** Il visore giusto per un file. L'originale non cambia: di un PDF compilato o firmato si salva una copia in Documenti; da un archivio o da un'email se ne aprono altri sopra. [queue]: gli audio della stessa cartella; [search]: la parola con cui lo si è trovato. */
@Composable
fun FileViewer(model: AppViewModel, item: ManifestItem, file: File, kind: FileKind, actions: List<MenuAction>, onShare: () -> Unit, queue: List<File> = listOf(file), search: String? = null, onClose: () -> Unit) {
    val all = listOf(MenuAction(Icons.Share, stringResource(R.string.common_share), run = onShare)) + actions
    when (kind) {
        FileKind.PDF -> {
            // la copia nasce fra i documenti: se sono chiusi, prima si sblocca
            fun save(run: () -> Unit) {
                model.viewModelScope.launch { if (!model.closed(null) || model.app.lock.ask()) run() }
            }
            PdfViewer(model.locks, item, file, actions, onShare, model::say, true,
                model.pdfEdit?.takeIf { it.item == item.id }, { model.pdfEdit = it }, { save { model.saveEdit(null, item, file, it) } },
                model.pdfFill?.takeIf { it.item == item.id }, { model.pdfFill = it }, { save { model.saveFill(null, item, file, it) } }, {
                    model.copiedSignature.value = null
                    onClose()
                }, model.copiedSignature, search = search, info = { facts, close -> InfoSheet(listOf(file), model::say, facts, close) })
        }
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
