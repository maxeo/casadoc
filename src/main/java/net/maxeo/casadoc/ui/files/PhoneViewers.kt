package net.maxeo.casadoc.ui.files

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.InnerFile
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ShareOptions
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.ui.FileViewer
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LibraryViewer
import net.maxeo.casadoc.ui.MediaViewer
import net.maxeo.casadoc.ui.MenuAction
import net.maxeo.casadoc.ui.SaveCopy
import net.maxeo.casadoc.ui.edit.editActions
import java.io.File

/** I file di Documenti e del telefono aperti nei visori dell'app, e quelli aperti da dentro un archivio o un'email, uno sopra l'altro. */
@Composable
fun PhoneViewers(model: AppViewModel, files: FilesViewModel) {
    var info by remember { mutableStateOf<File?>(null) }
    // Android può ricreare la schermata mentre si sceglie dove
    var copying by rememberSaveable { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(SaveCopy()) { target ->
        copying?.let { path -> if (target != null) model.copyTo(File(path), target) }
        copying = null
    }
    val copy = { file: File ->
        copying = file.path
        pick.launch(file.name to ShareOptions.inner(file).mime)
    }
    for (x in model.inner) key(x.option.id) {
        val close: () -> Unit = { model.inner.remove(x) }
        if (model.app.library.idOf(x.file) != null) LibraryViewer(model, x, copy) {
            model.copiedSignature.value = null
            close()
        }
        else if (x.siblings.size > 1 && x.kind.media) MediaPages(model, files, x, { info = it }, copy, close)
        else FileViewer(model, x.item, x.file, x.kind, editActions(model, x.shared ?: x.file.takeIf { !it.startsWith(model.app.cacheDir) }?.let { model.editing.targetOf(it, x.kind) }, x.file.name) + actions(model, files, x.file, { info = it }, copy, close, close), { model.share(x.option) }, x.siblings.ifEmpty { listOf(x.file) }, close)
    }
    info?.let { InfoSheet(listOf(it), model::say) { info = null } }
}

@Composable
private fun MediaPages(model: AppViewModel, files: FilesViewModel, x: InnerFile, onInfo: (File) -> Unit, onCopy: (File) -> Unit, close: () -> Unit) {
    var gone by remember { mutableStateOf(emptySet<String>()) }
    val items = remember { x.siblings.map(model::itemOf) }
    val byId = remember { x.siblings.associateBy { model.itemOf(it).id } }
    val kinds = remember { byId.mapValues { (id, f) -> if (id == x.item.id) x.kind else if (FileTypes.of(f.name)?.kind == FileKind.VIDEO) FileKind.VIDEO else FileKind.PHOTO } }
    val shown = remember(gone) { items.filter { it.id !in gone } }
    MediaViewer(shown, kinds, x.item.id, { byId.getValue(it.id) }, { item ->
        val file = byId.getValue(item.id)
        listOf(MenuAction(Icons.Share, tr(R.string.common_share)) { model.shareFiles(listOf(file)) }) +
            actions(model, files, file, onInfo, onCopy, close) { if (shown.size == 1) close() else gone = gone + item.id }
    }, close)
}

private fun actions(model: AppViewModel, files: FilesViewModel, file: File, onInfo: (File) -> Unit, onCopy: (File) -> Unit, close: () -> Unit, onGone: () -> Unit) = buildList {
    // un file tirato fuori da un archivio è una copia nella cache: non ha una sua cartella, e non c'è niente da eliminare
    val own = !file.startsWith(model.app.cacheDir)
    if (own && files.place !is Place.Folder) add(MenuAction(Icons.Folder, tr(R.string.files_go_to_folder)) {
        close()
        files.reveal(file)
    })
    if (ShareOptions.canOpen(model.itemOf(file))) add(MenuAction(Icons.Open, tr(R.string.common_open_with_other_app)) { model.openWithOtherApp(ShareOptions.inner(file)) })
    add(MenuAction(Icons.Document, tr(R.string.files_add_to_documents)) { model.addFiles(listOf(file)) })
    add(MenuAction(Icons.Save, tr(R.string.common_copy_to_phone)) { onCopy(file) })
    add(MenuAction(Icons.Info, tr(R.string.common_info)) { onInfo(file) })
    if (own) add(MenuAction(Icons.Trash, tr(R.string.common_delete), danger = true) { files.remove(listOf(file), onGone) })
}
