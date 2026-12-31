package net.maxeo.casadoc.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import net.maxeo.casadoc.ui.window.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.library.LibraryFolder
import net.maxeo.casadoc.ui.files.copyText

/** Quello che si sta chiedendo su una cartella della libreria. */
sealed interface FolderAsk {
    data object Create : FolderAsk
    class Rename(val folder: LibraryFolder) : FolderAsk
    class Delete(val folder: LibraryFolder) : FolderAsk

    /** Dove mettere dei documenti e delle cartelle. */
    class Move(val documents: List<String>, val folders: List<LibraryFolder> = emptyList()) : FolderAsk
}

fun folderActions(f: LibraryFolder, ask: (FolderAsk) -> Unit) = listOf(
    MenuAction(Icons.Edit, tr(R.string.library_rename_folder)) { ask(FolderAsk.Rename(f)) },
    MenuAction(Icons.Move, tr(R.string.library_move_folder)) { ask(FolderAsk.Move(emptyList(), listOf(f))) },
    MenuAction(Icons.Trash, tr(R.string.library_delete_folder), danger = true) { ask(FolderAsk.Delete(f)) },
)

fun copyPath(model: AppViewModel, path: String) {
    copyText(model.app, path)
    model.say(UiText(R.string.common_path_copied))
}

@Composable
fun FolderCard(f: LibraryFolder, documents: Int, folders: Int, modifier: Modifier, selected: Boolean?, onOpen: () -> Unit, onSelect: () -> Unit, actions: List<MenuAction>, locked: Boolean = false, closed: Boolean = false) = SelectablePanel(modifier.fillMaxWidth(), selected, onOpen, onSelect) {
    Row(Modifier.padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        if (selected == true) IconTile(Icons.Check, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary)
        else IconTile(if (locked) Icons.Lock else Icons.Folder, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
        Column(Modifier.weight(1f).padding(start = 14.dp), Arrangement.spacedBy(3.dp)) {
            Text(f.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(if (closed) stringResource(R.string.lock_closed) else listOfNotNull(
                if (folders > 0) pluralStringResource(R.plurals.library_folders_count, folders, folders) else null,
                if (documents > 0) pluralStringResource(R.plurals.library_documents_count, documents, documents) else null,
            ).joinToString(" · ").ifEmpty { stringResource(R.string.common_empty) }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (selected == null) OverflowMenu(stringResource(R.string.common_more_for, f.name), actions) else Spacer(Modifier.size(12.dp))
    }
}

@Composable
fun FolderDialogs(model: AppViewModel, ask: FolderAsk, onAsk: (FolderAsk?) -> Unit, onGone: () -> Unit) {
    val close = { onAsk(null) }
    when (ask) {
        FolderAsk.Create -> NameDialog(stringResource(R.string.common_new_folder), stringResource(R.string.common_name), stringResource(R.string.common_new_folder), stringResource(R.string.common_create), close) { model.createFolder(it) }
        is FolderAsk.Rename -> NameDialog(stringResource(R.string.common_rename), stringResource(R.string.common_name), ask.folder.name, stringResource(R.string.common_rename), close) { model.renameFolder(ask.folder.id, it) }
        is FolderAsk.Delete -> TrashFoldersDialog(model, listOf(ask.folder), emptySet(), close) {
            model.deleteAll(emptySet(), listOf(ask.folder))
            onGone()
        }
        is FolderAsk.Move -> MoveSheet(model, ask, close, onGone)
    }
}

/** La conferma prima di mandare nel cestino delle cartelle, anche insieme a dei [documents], con quanti documenti se ne vanno. */
@Composable
fun TrashFoldersDialog(model: AppViewModel, folders: List<LibraryFolder>, documents: Set<String>, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val days = model.app.settings.keepTrash
    val all = (documents + model.documentsIn(folders.map { it.id }.toSet())).size
    val count = if (all == 0) stringResource(R.string.library_no_documents_inside) else pluralStringResource(R.plurals.library_documents_count, all, all)
    val single = folders.singleOrNull()?.takeIf { documents.isEmpty() }
    val chosen = folders.size + documents.size
    TrashDialog(model.app.settings, pluralStringResource(if (documents.isEmpty()) R.plurals.library_delete_folders_title else R.plurals.files_delete_many_title, chosen, chosen),
        if (single != null) pluralStringResource(R.plurals.library_trash_folder_text, days, days, single.name, count)
        else pluralStringResource(R.plurals.library_trash_folders_text, days, days, count), onDismiss, onConfirm)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MoveSheet(model: AppViewModel, ask: FolderAsk.Move, onDismiss: () -> Unit, onMoved: () -> Unit) {
    val tree = model.folders
    var creating by rememberSaveable { mutableStateOf(false) }
    // nasce dove si è; spostando proprio la cartella in cui si è, accanto a lei
    val parent = if (ask.folders.all { tree.canMove(it.id, model.folder) }) model.folder else ask.folders.first().parent
    if (creating) return NameDialog(stringResource(R.string.common_new_folder), stringResource(R.string.common_name), stringResource(R.string.common_new_folder), stringResource(R.string.common_create), onDismiss) {
        model.moveToNew(it, parent, ask.documents, ask.folders.map { f -> f.id })
        onMoved()
    }
    fun move(target: String?) {
        onDismiss()
        model.moveTo(target, ask.documents, ask.folders.map { it.id })
        onMoved()
    }
    // dov'è già non serve proporlo
    val now = (ask.folders.map { it.parent } + model.documents.orEmpty().filter { it.id in ask.documents }.map { it.folder }).toSet()
    fun offered(target: String?) = (now.size != 1 || target !in now) && ask.folders.all { tree.canMove(it.id, target) }
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(stringResource(R.string.common_move_to), Modifier.padding(horizontal = 24.dp, vertical = 10.dp), style = MaterialTheme.typography.titleLarge)
            SheetRow(Icons.NewFolder, stringResource(R.string.library_move_new_folder), parent?.let { tree.path(it).replace("/", " › ") }) { creating = true }
            if (offered(null)) SheetRow(Icons.Document, stringResource(R.string.common_documents), stringResource(R.string.library_outside_folders)) { move(null) }
            val targets = tree.all.filter { offered(it.id) }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { tree.path(it.id) })
            for (f in targets) SheetRow(Icons.Folder, f.name, f.parent?.let { tree.path(it).replace("/", " › ") }) { move(f.id) }
        }
    }
}
