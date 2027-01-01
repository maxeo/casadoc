package net.maxeo.casadoc.ui.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.ui.window.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import net.maxeo.casadoc.ui.window.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.edit.NewFile
import net.maxeo.casadoc.R
import net.maxeo.casadoc.VaultAsk
import net.maxeo.casadoc.VaultItems
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.ConfirmDialog
import net.maxeo.casadoc.ui.FolderAsk
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.NameDialog
import net.maxeo.casadoc.ui.SheetRow
import net.maxeo.casadoc.ui.edit.baseName
import net.maxeo.casadoc.ui.pdf.PasswordDialog

/** Le domande della cassaforte. Stanno in fondo all'app perché spostare dentro si chiede da Documenti. */
@Composable
fun Reserved.VaultItemsDialogs(model: AppViewModel) {
    val items = model.vaultItems
    val ask = items.ask ?: return
    val close = { if (items.ask === ask) items.ask = null }
    when (ask) {
        is VaultAsk.MoveIn -> maxOf(1, ask.documents.size).let { n ->
            Question(pluralStringResource(R.plurals.vault_items_move_in_title, n, n),
                listOfNotNull(stringResource(R.string.vault_items_pages_lost).takeIf { ask.pages }, stringResource(R.string.vault_items_collage_lost).takeIf { ask.collage }, stringResource(R.string.vault_items_traces)).joinToString("\n\n"),
                stringResource(R.string.vault_items_move_action), close) { items.transfers.moveIn(ask) }
        }
        is VaultAsk.TakeOut -> items.under(ask.documents, ask.folders).size.coerceAtLeast(1).let { n ->
            Question(pluralStringResource(R.plurals.vault_items_take_out_title, n, n), pluralStringResource(R.plurals.vault_items_take_out_text, n), stringResource(R.string.vault_items_take_out_action), close) { items.transfers.takeOut(ask) }
        }
        is VaultAsk.Copy -> Question(stringResource(R.string.vault_items_copy_title), stringResource(R.string.vault_items_copy_text), stringResource(R.string.common_open), close, ask.then)
        is VaultAsk.Share -> Question(stringResource(R.string.vault_items_share_title),
            listOfNotNull(stringResource(R.string.vault_items_share_text).takeIf { ask.warn }, stringResource(R.string.vault_items_share_whole).takeIf { ask.whole }).joinToString("\n\n"), stringResource(R.string.common_share), close, ask.then)
        is VaultAsk.Outside -> Question(stringResource(R.string.common_edit), stringResource(R.string.vault_items_edit_outside), stringResource(R.string.vault_items_take_out), close) { items.ask = VaultAsk.TakeOut(listOf(ask.document)) }
        is VaultAsk.Password -> key(ask) {
            var password by remember { mutableStateOf("") }
            var wrong by remember { mutableStateOf(ask.wrong) }
            Discreet {
                PasswordDialog(ask.name, password, {
                    password = it
                    wrong = false
                }, if (wrong) UiText(R.string.pdftools_password_wrong) else null, false, close) {
                    close()
                    ask.then(password)
                }
            }
        }
    }
}

// prima si chiude la domanda e poi si fa: quello che si fa può chiederne un'altra
@Composable
private fun Reserved.Question(title: String, text: String, action: String, onDismiss: () -> Unit, onConfirm: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title, style = MaterialTheme.typography.headlineSmall) },
    text = { Text(text, Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodyLarge) },
    confirmButton = {
        TextButton({
            onDismiss()
            onConfirm()
        }) { Text(action) }
    },
    dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.common_cancel)) } },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Reserved.ItemDialogs(model: AppViewModel, ask: ItemAsk, onGone: () -> Unit, onAdd: () -> Unit, onDismiss: () -> Unit) {
    val items = model.vaultItems
    when (ask) {
        ItemAsk.New -> {
            var kind by remember { mutableStateOf<NewFile?>(null) }
            when (val k = kind) {
                null -> ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
                        Text(stringResource(R.string.library_new_document), Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                        SheetRow(Icons.Document, stringResource(R.string.vault_items_new_note)) { kind = NewFile.NOTES }
                        SheetRow(Icons.Letter, stringResource(R.string.vault_items_new_text)) { kind = NewFile.TEXT }
                        SheetRow(Icons.Add, stringResource(R.string.vault_items_add), stringResource(R.string.vault_items_add_detail)) {
                            onDismiss()
                            onAdd()
                        }
                    }
                }
                NewFile.NOTES -> NameDialog(stringResource(R.string.vault_items_new_note), stringResource(R.string.common_title), remember { baseName(k) }, stringResource(R.string.common_create), onDismiss) { items.createNote(it) }
                else -> remember { baseName(k) }.let { base ->
                    NameDialog(stringResource(R.string.vault_items_new_text), stringResource(R.string.common_name), "$base.${k.extension}", stringResource(R.string.common_create), onDismiss, base.length) { items.createText(it) }
                }
            }
        }
        is ItemAsk.Rename -> ask.item.title.let { title ->
            val chosen = if (ask.item.path == null) title.length else title.lastIndexOf('.').takeIf { it > 0 } ?: title.length
            NameDialog(stringResource(R.string.common_rename), stringResource(R.string.common_name), title, stringResource(R.string.common_rename), onDismiss, chosen) { name -> items.change { it.rename(ask.item.id, name) } }
        }
        is ItemAsk.Trash -> (ask.items.size + ask.folders.size).let { n ->
            ConfirmDialog(if (ask.folders.isEmpty()) pluralStringResource(R.plurals.library_delete_title, n, n) else pluralStringResource(if (ask.items.isEmpty()) R.plurals.library_delete_folders_title else R.plurals.files_delete_many_title, n, n),
                stringResource(if (ask.folders.isEmpty()) R.string.vault_items_delete_detail else R.string.vault_items_delete_folder_text), stringResource(R.string.common_delete), danger = true, onDismiss) {
                items.change { d ->
                    ask.items.forEach(d::trash)
                    ask.folders.forEach(d::deleteFolder)
                }
                onGone()
            }
        }
        is ItemAsk.Delete -> ConfirmDialog(stringResource(R.string.files_forever_one_title), stringResource(R.string.files_forever_one_text, ask.item.title), stringResource(R.string.files_delete_forever), danger = true, onDismiss) {
            items.change { it.delete(ask.item.id) }
        }
    }
}

@Composable
internal fun Reserved.VaultFolderDialogs(items: VaultItems, ask: FolderAsk, onAsk: (FolderAsk?) -> Unit, onGone: () -> Unit) {
    val close = { onAsk(null) }
    when (ask) {
        FolderAsk.Create -> NameDialog(stringResource(R.string.common_new_folder), stringResource(R.string.common_name), stringResource(R.string.common_new_folder), stringResource(R.string.common_create), close) { name ->
            val parent = items.folder
            items.change { it.createFolder(name, parent) }
        }
        is FolderAsk.Rename -> NameDialog(stringResource(R.string.common_rename), stringResource(R.string.common_name), ask.folder.name, stringResource(R.string.common_rename), close) { name -> items.change { it.renameFolder(ask.folder.id, name) } }
        is FolderAsk.Delete -> ConfirmDialog(pluralStringResource(R.plurals.library_delete_folders_title, 1, 1), stringResource(R.string.vault_items_delete_folder_text), stringResource(R.string.common_delete), danger = true, close) {
            items.change { it.deleteFolder(ask.folder.id) }
            onGone()
        }
        is FolderAsk.Move -> MoveSheet(items, ask, close, onGone)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Reserved.MoveSheet(items: VaultItems, ask: FolderAsk.Move, onDismiss: () -> Unit, onMoved: () -> Unit) {
    val tree = items.folders
    val chosen = ask.folders.map { it.id }
    var creating by remember { mutableStateOf(false) }
    // nasce dove si è; spostando proprio la cartella in cui si è, accanto a lei
    val parent = if (chosen.all { tree.canMove(it, items.folder) }) items.folder else ask.folders.first().parent
    if (creating) return NameDialog(stringResource(R.string.common_new_folder), stringResource(R.string.common_name), stringResource(R.string.common_new_folder), stringResource(R.string.common_create), onDismiss) { name ->
        items.change { it.move(it.createFolder(name, parent), ask.documents, chosen) }
        onMoved()
    }
    fun move(target: String?) {
        onDismiss()
        items.change { it.move(target, ask.documents, chosen) }
        onMoved()
    }
    // dov'è già non serve proporlo
    val now = (ask.folders.map { it.parent } + items.documents.orEmpty().filter { it.id in ask.documents }.map { it.folder }).toSet()
    fun offered(target: String?) = (now.size != 1 || target !in now) && chosen.all { tree.canMove(it, target) }
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp), Arrangement.Top) {
            Text(stringResource(R.string.common_move_to), Modifier.padding(horizontal = 24.dp, vertical = 10.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            SheetRow(Icons.NewFolder, stringResource(R.string.library_move_new_folder), parent?.let { tree.path(it).replace("/", " › ") }) { creating = true }
            if (offered(null)) SheetRow(Icons.Lock, stringResource(R.string.vault_items_title), stringResource(R.string.library_outside_folders)) { move(null) }
            for (f in tree.all.filter { offered(it.id) }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { tree.path(it.id) }))
                SheetRow(Icons.Folder, f.name, f.parent?.let { tree.path(it).replace("/", " › ") }) { move(f.id) }
        }
    }
}
