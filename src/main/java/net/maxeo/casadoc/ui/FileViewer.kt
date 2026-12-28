package net.maxeo.casadoc.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.books.Books
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.ManifestItem
import net.maxeo.casadoc.ui.files.InfoSheet
import java.io.File

/** Chi apre un file che sta dentro un altro, quando questo non è un file del telefono: riceve il nome e chi lo scrive. null: si fa come al solito. */
val LocalOpenInner = staticCompositionLocalOf<((String, (File) -> Unit) -> Unit)?> { null }

/** Il visore giusto per un file. L'originale non cambia: di un PDF compilato o firmato si salva una copia in Documenti; da un archivio o da un'email se ne aprono altri sopra. [queue]: gli audio della stessa cartella; [search]: la parola con cui lo si è trovato. */
@Composable
fun FileViewer(model: AppViewModel, item: ManifestItem, file: File, kind: FileKind, actions: List<MenuAction>, onShare: () -> Unit, queue: List<File> = listOf(file), search: String? = null, onClose: () -> Unit) =
    FileViewer(model, item, file.content(), kind, actions, onShare, queue.map { it.content() }, search, onClose)

/** Come sopra, di un contenuto qualunque: se non è un file si guarda e basta. */
@Composable
fun FileViewer(model: AppViewModel, item: ManifestItem, content: Content, kind: FileKind, actions: List<MenuAction>, onShare: () -> Unit, queue: List<Content>, search: String?, onClose: () -> Unit) {
    val file = content.file
    val all = listOf(MenuAction(Icons.Share, stringResource(R.string.common_share), run = onShare)) + actions
    when (kind) {
        FileKind.PDF -> {
            // la copia nasce fra i documenti: se sono chiusi, prima si sblocca
            fun save(run: () -> Unit) {
                model.viewModelScope.launch { if (!model.closed(null) || model.app.lock.ask()) run() }
            }
            PdfViewer(model.locks, item, content, actions, onShare, model::say, true,
                model.pdfEdit?.takeIf { it.item == item.id }, { model.pdfEdit = it }, { file?.let { f -> save { model.saveEdit(null, item, f, it) } } },
                model.pdfFill?.takeIf { it.item == item.id }, { model.pdfFill = it }, { file?.let { f -> save { model.saveFill(null, item, f, it) } } }, {
                    model.copiedSignature.value = null
                    onClose()
                }, model.copiedSignature, search = search, info = file?.let { { facts, close -> InfoSheet(listOf(it), model::say, facts, close) } })
        }
        FileKind.PHOTO, FileKind.VIDEO -> MediaViewer(listOf(item), mapOf(item.id to kind), item.id, { content }, { all }, model::say, onClose)
        FileKind.ARCHIVE -> ArchiveViewer(model, item, content, all, onClose)
        FileKind.AUDIO -> AudioFileScreen(model, item, content, queue, all, onClose)
        // i libri si leggono e si ascoltano nel loro lettore, che sta sopra a tutto
        FileKind.PAGE, FileKind.OTHER -> if (file != null && Books.isText(file.name)) LaunchedEffect(file) {
            model.app.books.read(file.path, item.title)
            onClose()
        } else PageViewer(model, item, content, actions, onShare, onClose, search)
    }
}
