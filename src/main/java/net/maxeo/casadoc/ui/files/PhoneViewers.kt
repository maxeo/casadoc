package net.maxeo.casadoc.ui.files

import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.ui.NameDialog
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.files.FileNames
import androidx.compose.ui.res.stringResource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.InnerFile
import net.maxeo.casadoc.PdfPlace
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ShareOptions
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.cloud.Remotes
import net.maxeo.casadoc.ui.AudioFileScreen
import net.maxeo.casadoc.ui.FileViewer
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LibraryViewer
import net.maxeo.casadoc.ui.MediaViewer
import net.maxeo.casadoc.ui.MenuAction
import net.maxeo.casadoc.ui.edit.editActions
import net.maxeo.casadoc.ui.pdf.pdfToolActions
import net.maxeo.casadoc.ui.retouch.retouchActions
import java.io.File

/** I file di Documenti e del telefono aperti nei visori dell'app, e quelli aperti da dentro un archivio o un'email, uno sopra l'altro. */
@Composable
fun PhoneViewers(model: AppViewModel, files: FilesViewModel) {
    MovePicker(files)
    var info by remember { mutableStateOf<File?>(null) }
    var renaming by remember { mutableStateOf<Pair<InnerFile, File>?>(null) }
    // Android può ricreare la schermata mentre si sceglie dove
    var copying by rememberSaveable { mutableStateOf<String?>(null) }
    val pick = rememberSavePlace(SaveAction.COPY) { place ->
        val source = copying?.let(::File)
        if (source != null && place != null) model.copyTo(source, place)
        copying = null
    }
    val copy = { file: File ->
        copying = file.path
        pick()
    }
    for (x in model.inner) key(x.option.id) {
        val close: () -> Unit = { model.inner.remove(x) }
        // un file che si legge da un collegamento non è sul telefono: non c'è niente da condividere o copiare
        if (Remotes.streamOf(x.file) != null) {
            if (x.kind == FileKind.VIDEO) MediaViewer(listOf(x.item), mapOf(x.item.id to x.kind), x.item.id, { x.file.content() }, { emptyList() }, model::say, close)
            else AudioFileScreen(model, x.item, x.file.content(), listOf(x.file.content()), emptyList(), close)
        }
        else if (model.app.library.idOf(x.file) != null) LibraryViewer(model, x, copy) {
            model.copiedSignature.value = null
            close()
        }
        else if (x.siblings.size > 1 && x.kind.media) MediaPages(model, files, x, { info = it }, copy, { renaming = x to it }, close)
        else FileViewer(model, x.item, x.file, x.kind, editActions(model, x.shared ?: x.file.takeIf { !it.startsWith(model.app.cacheDir) }?.let { model.editing.targetOf(it, x.kind) }, x.file.name) + actions(model, files, x.file, x.kind, { info = it }, copy, { renaming = x to it }, close, close), { model.share(x.option) }, x.siblings.ifEmpty { listOf(x.file) }, x.search, close)
    }
    info?.let { InfoSheet(listOf(it), model::say) { info = null } }
    renaming?.let { (x, file) ->
        NameDialog(stringResource(R.string.common_rename), stringResource(R.string.common_name), file.name, stringResource(R.string.common_rename), { renaming = null }, FileNames.split(file.name, false).first.length) { name ->
            files.rename(file, name) { new -> model.reopen(x, file, new) }
        }
    }
}

@Composable
private fun MediaPages(model: AppViewModel, files: FilesViewModel, x: InnerFile, onInfo: (File) -> Unit, onCopy: (File) -> Unit, onRename: (File) -> Unit, close: () -> Unit) {
    var gone by remember { mutableStateOf(emptySet<String>()) }
    val items = remember { x.siblings.map(model::itemOf) }
    val byId = remember { x.siblings.associateBy { model.itemOf(it).id } }
    val kinds = remember { byId.mapValues { (id, f) -> if (id == x.item.id) x.kind else if (FileTypes.of(f.name)?.kind == FileKind.VIDEO) FileKind.VIDEO else FileKind.PHOTO } }
    val shown = remember(gone) { items.filter { it.id !in gone } }
    MediaViewer(shown, kinds, x.item.id, { byId.getValue(it.id).content() }, { item ->
        val file = byId.getValue(item.id)
        listOf(MenuAction(Icons.Share, tr(R.string.common_share)) { model.shareFiles(listOf(file)) }) +
            actions(model, files, file, kinds.getValue(item.id), onInfo, onCopy, onRename, close) { if (shown.size == 1) close() else gone = gone + item.id }
    }, model::say, close)
}

private fun actions(model: AppViewModel, files: FilesViewModel, file: File, kind: FileKind, onInfo: (File) -> Unit, onCopy: (File) -> Unit, onRename: (File) -> Unit, close: () -> Unit, onGone: () -> Unit) = buildList {
    // un file tirato fuori da un archivio è una copia nella cache: non ha una sua cartella, e non c'è niente da eliminare
    val own = !file.startsWith(model.app.cacheDir)
    if (own) {
        // il file cambia posto o nome: quello che si è scritto nel modulo andrebbe perso
        fun saved(run: () -> Unit) = if (model.pdfFill?.changed == true) model.say(UiText(R.string.pdf_save_first)) else run()
        add(MenuAction(Icons.Edit, tr(R.string.common_rename)) { saved { onRename(file) } })
        add(MenuAction(Icons.Move, tr(R.string.files_move_to)) { saved { files.move(listOf(file), onGone) } })
    }
    if (own && files.place !is Place.Folder) add(MenuAction(Icons.Folder, tr(R.string.files_go_to_folder)) {
        close()
        files.reveal(file)
    })
    addAll(pdfToolActions(model, file, PdfPlace.Folder(if (own) NewPlace.Phone(file.parentFile!!, files.volumeOf(file)) else NewPlace.Documents(null))))
    // la copia di una foto senza una sua cartella va in Documenti
    if (own || kind == FileKind.PHOTO) addAll(retouchActions(model, file, model.itemOf(file), kind, volume = if (own) files.volumeOf(file) else file))
    if (ShareOptions.canOpen(model.itemOf(file))) add(MenuAction(Icons.Open, tr(R.string.common_open_with_other_app)) { model.openWithOtherApp(ShareOptions.inner(file)) })
    add(MenuAction(Icons.Document, tr(R.string.files_add_to_documents)) { model.addFiles(listOf(file)) })
    add(MenuAction(Icons.Save, tr(R.string.common_copy_to)) { onCopy(file) })
    addAll(convertActions(model, listOf(file)))
    // quelle di un PDF le mostra il suo visore, che ne sa di più
    if (kind != FileKind.PDF) add(MenuAction(Icons.Info, tr(R.string.common_info)) { onInfo(file) })
    if (own) add(MenuAction(Icons.Trash, tr(R.string.common_delete), danger = true) { files.remove(listOf(file), onGone) })
}
