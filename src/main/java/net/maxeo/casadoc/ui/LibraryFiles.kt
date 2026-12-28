package net.maxeo.casadoc.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.InnerFile
import net.maxeo.casadoc.PdfPlace
import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.ShareOptions
import net.maxeo.casadoc.files.Category
import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.library.DocumentSummary
import net.maxeo.casadoc.ui.edit.addPagesAction
import net.maxeo.casadoc.ui.edit.editActions
import net.maxeo.casadoc.ui.files.convertActions
import net.maxeo.casadoc.ui.files.kindLabel
import net.maxeo.casadoc.ui.pdf.pdfToolActions
import net.maxeo.casadoc.ui.retouch.retouchActions
import java.io.File

/** Che cos'è un documento, per l'elenco e l'ordinamento: «Appunti», «Foto», «File». */
fun typeName(d: DocumentSummary): String = d.file?.let { f -> Category.of(f.name)?.let(::kindLabel) ?: tr(R.string.common_file) } ?: kindName(d.kind)

/** Un nome nuovo per un documento: di un file si seleziona solo quello, l'estensione si vede e si può cambiare. */
@Composable
fun RenameDocumentDialog(model: AppViewModel, d: DocumentSummary, onDismiss: () -> Unit) =
    if (d.file == null) NameDialog(stringResource(R.string.common_rename), stringResource(R.string.common_title), d.title, stringResource(R.string.common_rename), onDismiss) { model.rename(d.id, it) }
    else NameDialog(stringResource(R.string.common_rename), stringResource(R.string.common_name), d.title, stringResource(R.string.common_rename), onDismiss, FileNames.split(d.title, false).first.length) { model.rename(d.id, it) }

/** Un file di Documenti nel suo visore, con le azioni di un documento; [onCopy] sceglie dove copiarlo. */
@Composable
fun LibraryViewer(model: AppViewModel, x: InnerFile, onCopy: (File) -> Unit, onClose: () -> Unit) {
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var informing by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    var bundling by remember { mutableStateOf<BundleAsk?>(null) }

    fun actions(file: File, kind: FileKind): List<MenuAction> {
        val id = model.app.library.idOf(file) ?: return emptyList()
        val delete = MenuAction(Icons.Trash, tr(R.string.common_delete), danger = true) { deleting = id }
        val rename = MenuAction(Icons.Edit, tr(R.string.common_rename)) { renaming = id }
        // «Informazioni» le mette il visore, con quelle del PDF
        if (kind == FileKind.PDF) return menuGroups(
            pdfToolActions(model, file, PdfPlace.Folder(NewPlace.Documents(model.app.library.folderOf(id))), pages = addPagesAction(model, file, null, file.path)) + convertActions(model, listOf(file)),
            buildList {
                add(rename)
                add(MenuAction(Icons.Save, tr(R.string.common_copy_to)) { onCopy(file) })
                addAll(bundleActions(model, listOf(id), emptyList()) { bundling = it })
                if (ShareOptions.canOpen(model.itemOf(file))) add(MenuAction(Icons.Open, tr(R.string.common_open_with_other_app)) { model.openWithOtherApp(ShareOptions.inner(file)) })
            }, listOf(delete))
        return buildList {
            addAll(editActions(model, model.editing.targetOf(id, file, kind), file.name))
            addAll(retouchActions(model, file, model.itemOf(file), kind))
            if (ShareOptions.canOpen(model.itemOf(file))) add(MenuAction(Icons.Open, tr(R.string.common_open_with_other_app)) { model.openWithOtherApp(ShareOptions.inner(file)) })
            add(MenuAction(Icons.Save, tr(R.string.common_copy_to)) { onCopy(file) })
            addAll(convertActions(model, listOf(file)))
            add(rename)
            addAll(bundleActions(model, listOf(id), emptyList()) { bundling = it })
            add(MenuAction(Icons.Info, tr(R.string.common_info)) { informing = id })
            add(delete)
        }
    }

    val share: () -> Unit = { model.share(x.option) }
    if (x.kind.media) {
        val around = remember(x) { x.siblings.filter { it.isFile }.ifEmpty { listOf(x.file) } }
        val items = remember(x) { around.map(model::itemOf) }
        val byId = remember(x) { around.associateBy { model.itemOf(it).id } }
        val kinds = remember(x) { byId.mapValues { (id, f) -> if (id == x.item.id) x.kind else if (FileTypes.of(f.name)?.kind == FileKind.VIDEO) FileKind.VIDEO else FileKind.PHOTO } }
        MediaViewer(items, kinds, x.item.id, { byId.getValue(it.id).content() }, { item ->
            val file = byId.getValue(item.id)
            listOf(MenuAction(Icons.Share, tr(R.string.common_share)) { model.shareFiles(listOf(file)) }) + actions(file, kinds.getValue(item.id))
        }, model::say, onClose)
    } else if (x.kind == FileKind.PDF) PdfViewer(model.locks, x.item, x.file.content(), actions(x.file, x.kind), share, model::say, true,
        model.pdfEdit?.takeIf { it.item == x.item.id }, { model.pdfEdit = it }, { model.saveEdit(null, x.item, x.file, it) },
        model.pdfFill?.takeIf { it.item == x.item.id }, { model.pdfFill = it }, { model.saveFill(null, x.item, x.file, it) }, onClose, model.copiedSignature,
        info = { facts, close -> model.documents.orEmpty().firstOrNull { it.id == model.app.library.idOf(x.file) }?.let { DocumentInfoSheet(model, listOf(it), facts, close) } })
    else FileViewer(model, x.item, x.file, x.kind, actions(x.file, x.kind), share, x.siblings.ifEmpty { listOf(x.file) }, onClose = onClose)

    fun of(id: String?) = model.documents.orEmpty().firstOrNull { it.id == id }
    of(renaming)?.let { RenameDocumentDialog(model, it) { renaming = null } }
    of(informing)?.let { DocumentInfoSheet(model, listOf(it)) { informing = null } }
    of(deleting)?.let { d ->
        TrashDocumentsDialog(model, 1, d.title, { deleting = null }) {
            onClose()
            model.delete(d.id, d.title)
        }
    }
    bundling?.let { BundleDialog(model, it, { bundling = null }) }
}
