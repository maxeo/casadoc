package net.maxeo.casadoc.widget

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.FileEntry
import net.maxeo.casadoc.files.FileList
import net.maxeo.casadoc.files.SortOrder
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.l10n.trCount
import net.maxeo.casadoc.library.DocumentSummary
import net.maxeo.casadoc.library.FolderTree
import net.maxeo.casadoc.library.Search
import net.maxeo.casadoc.ui.Banner
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.Loading
import net.maxeo.casadoc.ui.SearchField
import net.maxeo.casadoc.ui.SectionTitle
import net.maxeo.casadoc.ui.SheetRow
import net.maxeo.casadoc.ui.files.FilesTop
import net.maxeo.casadoc.ui.files.PhoneStorage
import net.maxeo.casadoc.ui.files.Volume
import net.maxeo.casadoc.ui.files.rememberAccessRequest
import net.maxeo.casadoc.ui.kindIcon
import net.maxeo.casadoc.ui.typeName
import java.io.File

/** Un documento fra cui scegliere; [detail] è che cos'è, o quante caselle ha. */
private class Offered(val document: DocumentSummary, val detail: String, val tasks: Int)

/** Che cosa mostra un widget di tipo [kind]; [chosen] è quello che mostra già. */
@Composable
fun WidgetSetup(app: CasadocApp, kind: WidgetKind, chosen: WidgetChoice?, say: (UiText) -> Unit, onClose: () -> Unit, onChoose: (WidgetChoice) -> Unit) {
    // la cartella del telefono che si guarda; null finché si è all'inizio
    var at by rememberSaveable { mutableStateOf<String?>((chosen as? WidgetChoice.Phone)?.folder?.takeIf { it.isDirectory }?.path) }
    val here = at?.let(::File)
    val roots by produceState(emptyList<Volume>()) { value = withContext(Dispatchers.IO) { PhoneStorage(app).volumes() } }
    val up = { at = here?.takeIf { h -> roots.none { it.root == h } }?.parentFile?.path }
    if (here != null) BackHandler(onBack = up)
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).imePadding()) {
        FilesTop(if (here != null) roots.firstOrNull { it.root == here }?.name?.toString() ?: here.name else stringResource(when (kind) {
            WidgetKind.FOLDER -> R.string.widget_choose_folder
            WidgetKind.RECENT -> R.string.widget_choose_documents
            else -> R.string.widget_choose_document
        }), if (here != null) up else onClose)
        when {
            here != null -> PhoneFolder(here, { at = it.path }) { onChoose(WidgetChoice.Phone(here)) }
            kind == WidgetKind.NOTE || kind == WidgetKind.TODO -> Documents(app, kind, onChoose)
            else -> Folders(app, kind, roots, say, { at = it.path }, onChoose)
        }
    }
}

// chi sceglie deve sapere chi lo leggerà
private fun LazyListScope.privacy() = item("privacy") { Banner(Icons.Eye, stringResource(R.string.widget_choose_privacy), Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }

@Composable
private fun bottom() = PaddingValues(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 16.dp)

@Composable
private fun Documents(app: CasadocApp, kind: WidgetKind, onChoose: (WidgetChoice) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val all = produceState<List<Offered>?>(null) { value = withContext(Dispatchers.IO) { offered(app, kind) } }.value ?: return Loading()
    val shown = all.filter { query.isBlank() || Search.matches(it.document.title, query) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = bottom()) {
        privacy()
        if (all.isEmpty()) item("none") { Text(stringResource(if (app.lock.on) R.string.widget_protected else R.string.widget_choose_none), Modifier.padding(24.dp), style = MaterialTheme.typography.bodyLarge) }
        else item("search") { SearchField(query, { query = it }, stringResource(R.string.common_search), Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
        items(shown, { it.document.id }) { o ->
            SheetRow(if (o.document.file != null) Icons.File else kindIcon(o.document.kind), o.document.title, o.detail) { onChoose(WidgetChoice.One(o.document.id)) }
        }
        if (shown.isEmpty() && all.isNotEmpty()) item("nothing") { Text(stringResource(R.string.library_no_results, query.trim()), Modifier.padding(24.dp), style = MaterialTheme.typography.bodyLarge) }
    }
}

// per le cose da fare prima i documenti che ne hanno; bloccante
private fun offered(app: CasadocApp, kind: WidgetKind): List<Offered> {
    val reader = app.widgets.reader
    val all = reader.visible()
    if (kind == WidgetKind.NOTE) return all.filter(reader::hasText).map { Offered(it, "${typeName(it)} · ${WidgetReader.day(it.changed)}", 0) }
    return all.filter { it.file == null }.mapNotNull { d ->
        val (count, left) = reader.tasksOf(d.id) ?: return@mapNotNull null
        Offered(d, when {
            count == 0 -> tr(R.string.widget_empty_todo)
            left == 0 -> tr(R.string.widget_todo_none_left)
            else -> trCount(R.plurals.widget_todo_left, left, left)
        }, count)
    }.sortedBy { it.tasks == 0 }
}

@Composable
private fun Folders(app: CasadocApp, kind: WidgetKind, roots: List<Volume>, say: (UiText) -> Unit, onOpen: (File) -> Unit, onChoose: (WidgetChoice) -> Unit) {
    val tree = produceState<FolderTree?>(null) { value = withContext(Dispatchers.IO) { app.library.folders() } }.value ?: return Loading()
    val storage = remember { PhoneStorage(app) }
    // il permesso si dà in un'altra schermata: tornando si riguarda
    var turn by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        turn++
        onPauseOrDispose { }
    }
    val granted = remember(turn) { storage.granted() }
    val shortcuts = remember(turn) { if (granted) storage.shortcuts() else emptyList() }
    val access = rememberAccessRequest(say)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = bottom()) {
        privacy()
        if (kind == WidgetKind.FOLDER) item("documents") { SectionTitle(stringResource(R.string.common_documents), Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) }
        item("top") {
            SheetRow(Icons.Document, if (kind == WidgetKind.FOLDER) "CasaDoc" else stringResource(R.string.widget_choose_all)) { onChoose(WidgetChoice.Documents(null)) }
        }
        // ognuna sotto la sua, col percorso
        items(tree.all.filterNot { app.widgets.reader.protects(tree, it.id) }.sortedBy { tree.path(it.id).lowercase() }, { it.id }) { f ->
            SheetRow(Icons.Folder, f.name, tree.path(f.parent).takeIf { f.parent != null }?.replace("/", " › ")) { onChoose(WidgetChoice.Documents(f.id)) }
        }
        if (kind != WidgetKind.FOLDER) return@LazyColumn
        item("phone") { SectionTitle(stringResource(R.string.common_phone), Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 8.dp)) }
        if (!granted) item("access") {
            Column(Modifier.padding(horizontal = 24.dp)) {
                Text(stringResource(R.string.files_access_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(access, Modifier.padding(top = 8.dp).heightIn(min = 48.dp)) { Text(stringResource(R.string.common_give_access)) }
            }
        } else {
            items(shortcuts, { "shortcut ${it.folder}" }) { s -> SheetRow(s.icon, stringResource(s.label)) { onOpen(s.folder) } }
            items(roots, { "root ${it.root}" }) { v -> SheetRow(if (v.removable) Icons.Card else Icons.Phone, v.name.toString()) { onOpen(v.root) } }
        }
    }
}

@Composable
private fun PhoneFolder(folder: File, onOpen: (File) -> Unit, onUse: () -> Unit) {
    val inside by produceState<List<FileEntry>?>(null, folder) {
        value = null
        value = withContext(Dispatchers.IO) { FileList.list(folder, SortOrder(), hidden = false).orEmpty().filter { it.folder } }
    }
    Button(onUse, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).heightIn(min = 54.dp)) { Text(stringResource(R.string.widget_choose_this_folder), style = MaterialTheme.typography.titleMedium) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = bottom()) {
        privacy()
        items(inside.orEmpty(), { it.path }) { e -> SheetRow(Icons.Folder, e.name) { onOpen(e.file) } }
    }
}
