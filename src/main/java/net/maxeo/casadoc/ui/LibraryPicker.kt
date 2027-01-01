package net.maxeo.casadoc.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.FileEntry
import net.maxeo.casadoc.library.Search
import net.maxeo.casadoc.ui.files.FileRow

/** I file di Documenti fra cui scegliere, cartella per cartella o cercando nel nome; i casadoc non ci sono. Con [single] si prende quello che si tocca; [accepts] guarda il nome. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryPicker(model: AppViewModel, onDismiss: () -> Unit, single: Boolean = false, accepts: (String) -> Boolean = { true }, onPick: (List<String>) -> Unit) {
    val tree = model.folders
    val files = model.documents.orEmpty().filter { d -> d.file?.let { accepts(it.name) } == true }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
    var at by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var picked by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val here = tree[at]
    val searching = query.isNotBlank()
    val shown = if (searching) files.filter { Search.matches(it.title, query) } else files.filter { it.folder == here?.id }
    // le cartelle senza file dentro qui non servono
    val useful = files.flatMap { f -> tree.way(f.folder).map { it.id } }.toSet()
    val folders = if (searching) emptyList() else tree.inside(here?.id).filter { it.id in useful }
    val chosen = files.filter { it.id in picked }.map { it.id }

    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        if (here != null) BackHandler { at = here.parent }
        Column(Modifier.fillMaxHeight(0.92f)) {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.library_from_documents), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                if (files.isNotEmpty() && !single) Button({
                    onDismiss()
                    onPick(chosen)
                }, enabled = chosen.isNotEmpty()) { Text(if (chosen.size > 1) stringResource(R.string.library_add_count, chosen.size) else stringResource(R.string.common_add)) }
            }
            if (files.isEmpty()) return@Column Note(stringResource(R.string.library_only_casadocs))
            SearchField(query, { query = it }, stringResource(R.string.files_search_name), Modifier.padding(horizontal = 16.dp))
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp, 8.dp, 12.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (here != null && !searching) item("up") { InnerFolderTop(tree.path(here.id), Modifier.fillMaxWidth()) { at = here.parent } }
                items(folders, { "folder:${it.id}" }) { f ->
                    val count = files.count { d -> tree.way(d.folder).any { it.id == f.id } }
                    InnerFolderRow(f.name, pluralStringResource(R.plurals.files_plain_count, count, count), Modifier.fillMaxWidth()) { at = f.id }
                }
                items(shown, { it.id }) { d ->
                    FileRow(FileEntry(d.file!!, false, d.size, d.changed), d.id in picked, tree.path(d.folder).takeIf { searching }, Modifier, {}) {
                        if (single) {
                            onDismiss()
                            onPick(listOf(d.id))
                        } else picked = if (d.id in picked) picked - d.id else picked + d.id
                    }
                }
                if (shown.isEmpty() && folders.isEmpty()) item("none") { Text(stringResource(if (searching) R.string.files_search_none else R.string.archive_nothing_here), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge) }
            }
        }
    }
}
