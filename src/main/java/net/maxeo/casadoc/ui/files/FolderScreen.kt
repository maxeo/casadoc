package net.maxeo.casadoc.ui.files

import net.maxeo.casadoc.ui.NothingFound
import net.maxeo.casadoc.ui.SearchElsewhere
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import net.maxeo.casadoc.CasadocApp
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.ReadyMaking
import net.maxeo.casadoc.R
import net.maxeo.casadoc.collage.Collage
import net.maxeo.casadoc.edit.NewFile
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.files.Category
import net.maxeo.casadoc.files.FileEntry
import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.files.SortBy
import net.maxeo.casadoc.files.TrashPart
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.Loading
import net.maxeo.casadoc.ui.MenuAction
import net.maxeo.casadoc.ui.NameDialog
import net.maxeo.casadoc.ui.Note
import net.maxeo.casadoc.ui.OverflowMenu
import net.maxeo.casadoc.ui.SearchField
import net.maxeo.casadoc.ui.SectionTitle
import net.maxeo.casadoc.ui.SortChoice
import net.maxeo.casadoc.ui.SortMenu
import net.maxeo.casadoc.ui.SortSwitch
import net.maxeo.casadoc.ui.edit.NewFileSheet
import net.maxeo.casadoc.ui.relativeDay
import net.maxeo.casadoc.ui.settingsAction
import net.maxeo.casadoc.ui.sizeText
import java.io.File

/** Una cartella: il percorso da toccare, i suoi file, come ordinarli e mostrarli. */
@Composable
fun FolderScreen(model: AppViewModel, files: FilesViewModel, folder: File, selecting: Boolean, menu: (FileEntry) -> List<MenuAction>, onInfo: () -> Unit) {
    var renaming by rememberSaveable { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val atTop = remember(folder) { mutableStateOf(true) }
    var creating by rememberSaveable { mutableStateOf(false) }
    val collage = rememberFilePicker(PickKind.PHOTOS, limit = Collage.MOST) { model.collage.start(it, NewPlace.Phone(folder, files.volumeOf(folder))) }
    val video = rememberFilePicker(PickKind.MEDIA, limit = ReadyMaking.MOST) { model.ready.start(it) }
    val sorting = remember { mutableStateOf(false) }
    val top = files.volumeOf(folder)
    Column(Modifier.fillMaxSize()) {
        if (!selecting) FilesTop(if (folder == top) files.volumeName(top) else folder.name, files::back) {
            IconAction(Icons.Search, stringResource(R.string.files_search_here)) { files.go(Place.Search(folder)) }
            FileSortMenu(files, sorting)
            OverflowMenu(stringResource(R.string.common_more), buildList {
                files.entries?.takeIf { it.isNotEmpty() && !files.partial }?.let { all -> add(MenuAction(Icons.Todo, stringResource(R.string.files_select_all)) { files.select(all.map { it.path }) }) }
                add(MenuAction(Icons.Sort, stringResource(R.string.common_sort)) { sorting.value = true })
                add(MenuAction(if (files.grid) Icons.List else Icons.Grid, if (files.grid) stringResource(R.string.files_show_list) else stringResource(R.string.settings_grid), run = files::toggleGrid))
                add(MenuAction(Icons.Eye, if (files.hiddenShown) stringResource(R.string.files_hide_hidden) else stringResource(R.string.settings_show_hidden), run = files::toggleHiddenHere))
                if (folder != top) add(MenuAction(Icons.Star, if (folder.path in files.favorites) stringResource(R.string.files_favorite_remove) else stringResource(R.string.files_favorite_add)) { files.toggleFavorites(listOf(folder)) })
                add(MenuAction(Icons.Copy, stringResource(R.string.common_copy_path)) { copyText(model.app, folder.path) })
                add(MenuAction(Icons.Info, stringResource(R.string.common_info), run = onInfo))
                if (folder != top) {
                    add(MenuAction(Icons.Edit, stringResource(R.string.library_rename_folder)) { renaming = true })
                    add(MenuAction(Icons.Trash, stringResource(R.string.library_delete_folder), danger = true) { files.remove(listOf(folder), files::back) })
                }
                add(settingsAction(model))
            })
        }
        if (!selecting) HeapCard(files, above = true, Modifier.padding(start = 12.dp, top = 4.dp, end = 12.dp, bottom = 8.dp))
        PastePlaces(files)
        Box(Modifier.weight(1f)) {
            val creates = canCreate(files)
            FolderContent(files, folder, stringResource(R.string.common_folder_empty), menu, if (creates) atTop else null) { open(model, files, it, files.entries.orEmpty()) }
            if (creates) ExtendedFloatingActionButton(onClick = { choosing = true }, modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp), expanded = atTop.value,
                icon = { Icon(Icons.Add, stringResource(R.string.library_new), Modifier.size(24.dp)) },
                text = { Text(stringResource(R.string.library_new), style = MaterialTheme.typography.titleMedium) },
                containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
        }
    }
    // si torna prima in quella di sopra: questa sta per cambiare nome
    if (renaming) NameDialog(stringResource(R.string.common_rename), stringResource(R.string.common_name), folder.name, stringResource(R.string.common_rename), { renaming = false }) {
        files.back()
        files.rename(folder, it)
    }
    if (creating) NameDialog(stringResource(R.string.common_new_folder), stringResource(R.string.common_name), stringResource(R.string.common_new_folder), stringResource(R.string.common_create), { creating = false }) { files.newFolder(it) }
    if (choosing) NewFileSheet(stringResource(R.string.library_new), NewFile.FILES, { choosing = false }, { FileNames.free(folder, it, false).name }, onFolder = { creating = true }, onCollage = collage, onReady = video) { kind, name -> model.create(kind, name, NewPlace.Phone(folder, top)) }
}

/** In una cartella del telefono si crea col pulsante «Nuovo», come in Documenti; non mentre si sceglie o si incolla. */
internal fun canCreate(files: FilesViewModel) = files.place is Place.Folder && files.selected.isEmpty() && files.clipboard == null && files.problem == null

/** Il percorso e i file di [folder]; [empty] è che cosa dire se non ce ne sono, [menu] le voci di ogni riga, [atTop] c'è se in basso sta un pulsante. */
@Composable
internal fun FolderContent(files: FilesViewModel, folder: File, empty: String, menu: ((FileEntry) -> List<MenuAction>)? = null, atTop: MutableState<Boolean>? = null, onOpen: (FileEntry) -> Unit) = Column(Modifier.fillMaxSize()) {
    PathBar(files, folder, files.volumeOf(folder))
    if (files.partial || files.weighing) LinearProgressIndicator(Modifier.fillMaxWidth())
    val entries = files.entries
    val problem = files.problem
    when {
        problem != null -> Note(problem.toString())
        entries == null -> Loading()
        entries.isEmpty() && files.covered > 0 -> OnlyHidden(files.covered, files::uncover)
        else -> FileCollection(files, entries, empty, where = false, menu = menu, atTop = atTop, onOpen = onOpen)
    }
}

@Composable
private fun OnlyHidden(count: Int, onShow: () -> Unit) =
    Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Text(pluralStringResource(R.plurals.files_only_hidden, count, count), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        TextButton(onShow) { Text(pluralStringResource(R.plurals.files_reveal_hidden, count)) }
    }

@Composable
private fun PathBar(files: FilesViewModel, folder: File, top: File) {
    val steps = generateSequence(folder) { it.parentFile }.takeWhile { it.startsWith(top) }.toList().reversed()
    val scroll = rememberScrollState()
    LaunchedEffect(folder, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Row(Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 8.dp).semantics { contentDescription = tr(R.string.common_path) }, verticalAlignment = Alignment.CenterVertically) {
        steps.forEachIndexed { i, step ->
            if (i > 0) Icon(Icons.Right, null, Modifier.size(16.dp), MaterialTheme.colorScheme.outline)
            val last = step == folder
            TextButton({ files.up(step) }, enabled = !last, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text(if (step == top) files.volumeName(top) else step.name, color = if (last) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary, maxLines = 1)
            }
        }
    }
}

@Composable
internal fun FileSortMenu(files: FilesViewModel, open: MutableState<Boolean> = remember { mutableStateOf(false) }) = SortMenu(SortBy.entries.map { SortChoice(it.label, it.up, it.down) { files.sort(it) } }, files.order.by.ordinal, files.order.descending, listOf(
    SortSwitch(stringResource(R.string.files_folders_first), files.order.foldersFirst) { files.arrange(files.order.copy(foldersFirst = !files.order.foldersFirst)) },
    SortSwitch(stringResource(R.string.files_grid), files.grid, files::toggleGrid),
    SortSwitch(stringResource(R.string.files_hidden), files.hiddenShown, files::toggleHiddenHere),
), open)

/** La ricerca in una cartella e in tutte quelle sotto, o ([root] null) in tutto il telefono; [categories] sono i tipi a cui si può restringere, [onElsewhere] cerca le stesse parole in Documenti. */
@Composable
fun SearchScreen(files: FilesViewModel, root: File?, selecting: Boolean, categories: List<Category> = Category.entries, menu: ((FileEntry) -> List<MenuAction>)? = null, onElsewhere: ((String) -> Unit)? = null, onOpen: (FileEntry) -> Unit) {
    val focus = remember { FocusRequester() }
    Column(Modifier.fillMaxSize()) {
        if (!selecting) FilesTop(if (root == null) stringResource(R.string.files_search_phone) else stringResource(R.string.files_search_in, if (root == files.volumeOf(root)) files.volumeName(root) else root.name), files::back) { FileSortMenu(files) }
        SearchField(files.query, { files.search(it) }, stringResource(R.string.files_search_name), Modifier.padding(horizontal = 16.dp).focusRequester(focus))
        LaunchedEffect(root) { if (files.query.isEmpty() && files.filter == null) focus.requestFocus() }
        if (categories.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp)) {
            for (c in categories) FilterChip(files.filter == c, { files.search(files.query, if (files.filter == c) null else c) }, { Text(stringResource(c.label)) }, leadingIcon = { Icon(iconOf(c), null, Modifier.size(18.dp)) })
        }
        files.inside?.let { InsideSwitch(it.indexer, files::insideChanged) }
        Looking(files)
        files.stoppedAt?.let {
            Text(stringResource(R.string.files_search_more, Formats.number(it.toLong())), Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        val entries = files.entries
        if (entries == null) Note(stringResource(R.string.files_search_hint))
        else {
            val elsewhere = onElsewhere?.takeIf { files.query.isNotBlank() && !selecting }
            val label = stringResource(R.string.files_search_documents_too)
            if (entries.isNotEmpty()) FileCollection(files, entries, "", where = true, menu = menu, end = elsewhere?.let { go -> { SearchElsewhere(label, files.query) { go(files.query) } } }, onOpen = onOpen)
            else if (files.looking == null) NothingFound(stringResource(R.string.files_search_none), label.takeIf { elsewhere != null }) { elsewhere?.invoke(files.query) }
        }
    }
}

/** L'avanzamento di un giro lungo sulla memoria. */
@Composable
internal fun Looking(files: FilesViewModel) {
    val looking = files.looking ?: return
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), Arrangement.spacedBy(6.dp)) {
        val fraction = looking.fraction
        if (fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ fraction }, Modifier.fillMaxWidth())
        Text(if (fraction != null) stringResource(R.string.files_comparing, looking.name) else if (looking.done > 0) pluralStringResource(R.plurals.files_looked_at, Formats.quantity(looking.done), looking.done) else stringResource(R.string.files_looking),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
    }
}

/** Categorie, recenti e file più grandi: elenchi di file da tutto il telefono. */
@Composable
fun ListScreen(model: AppViewModel, files: FilesViewModel, place: Place, selecting: Boolean, menu: (FileEntry) -> List<MenuAction>) = Column(Modifier.fillMaxSize()) {
    val title = when (place) {
        is Place.Kind -> stringResource(place.category.all)
        is Place.Old -> stringResource(place.kind.label)
        Place.Recent -> stringResource(R.string.files_recent)
        else -> stringResource(R.string.files_largest)
    }
    if (!selecting) FilesTop(title, files::back) { if (files.place != Place.Largest) IconAction(if (files.grid) Icons.List else Icons.Grid, if (files.grid) stringResource(R.string.files_show_list) else stringResource(R.string.settings_grid), onClick = files::toggleGrid) }
    if (!selecting) HeapCard(files, above = true, Modifier.padding(start = 12.dp, top = 4.dp, end = 12.dp, bottom = 8.dp))
    ListContent(files, menu) { open(model, files, it, files.entries.orEmpty()) }
}

@Composable
internal fun ListContent(files: FilesViewModel, menu: ((FileEntry) -> List<MenuAction>)? = null, onOpen: (FileEntry) -> Unit) {
    Looking(files)
    val entries = files.entries
    if (entries == null) { if (files.looking == null) Loading() } else FileCollection(files, entries, stringResource(R.string.files_none_here), where = true, menu = menu, onOpen = onOpen)
}

@Composable
fun DuplicatesScreen(model: AppViewModel, files: FilesViewModel, selecting: Boolean, menu: (FileEntry) -> List<MenuAction>) = Column(Modifier.fillMaxSize()) {
    val groups = files.groups
    if (!selecting) FilesTop(stringResource(R.string.files_duplicates), files::back) {
        // il più vecchio di ogni gruppo resta
        if (!groups.isNullOrEmpty()) TextButton({ files.select(groups.flatMap { g -> g.files.drop(1).map { it.path } }) }) { Text(stringResource(R.string.files_choose_copies)) }
    }
    if (!selecting) HeapCard(files, above = true, Modifier.padding(start = 12.dp, top = 4.dp, end = 12.dp, bottom = 8.dp))
    Looking(files)
    when {
        groups == null -> if (files.looking == null) Loading()
        groups.isEmpty() -> Note(stringResource(R.string.files_no_duplicates))
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp, 4.dp, 12.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item { Text(stringResource(R.string.files_duplicates_total, sizeText(groups.sumOf { it.waste })), Modifier.padding(horizontal = 4.dp, vertical = 6.dp), style = MaterialTheme.typography.bodyLarge) }
            for (g in groups) {
                item(g.sha256) { SectionTitle(pluralStringResource(R.plurals.files_same_count, g.files.size, g.files.size), Modifier.padding(start = 4.dp, top = 14.dp, bottom = 4.dp), stringResource(R.string.files_size_each, sizeText(g.files.first().size))) }
                items(g.files, { it.path }) { e -> FileRow(e, if (selecting) e.path in files.selected else null, files.pathText(e), Modifier, { open(model, files, e, emptyList()) }, menu = { menu(e) }) { files.toggle(e.path) } }
            }
        }
    }
}

/**
 * I due cestini in un elenco solo: in alto quanto occupano, e toccando una parte si vede solo quella. [onAccess] c'è se manca
 * l'accesso ai file, e allora ci sono solo i documenti.
 */
@Composable
fun TrashScreen(files: FilesViewModel, selecting: Boolean, onAccess: (() -> Unit)?, onEmpty: () -> Unit) = Column(Modifier.fillMaxSize()) {
    val all = files.trashed
    if (!selecting) FilesTop(stringResource(R.string.common_trash), files::back) { if (!all.isNullOrEmpty()) TextButton(onEmpty) { Text(stringResource(R.string.files_empty_trash), color = MaterialTheme.colorScheme.error) } }
    if (files.weighing) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (onAccess != null) Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.files_trash_access), Modifier.weight(1f), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        TextButton(onAccess) { Text(stringResource(R.string.common_give_access)) }
    }
    if (files.trashLocked) Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        val app = LocalContext.current.applicationContext as CasadocApp
        Text(stringResource(R.string.lock_trash_hidden), Modifier.weight(1f), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        TextButton({ app.scope.launch { app.lock.ask() } }) { Text(stringResource(R.string.lock_open)) }
    }
    val note = trashNote(files.trashDays, onAccess == null)
    when {
        all == null -> Loading()
        all.isEmpty() -> Note(stringResource(R.string.files_trash_empty, note))
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp, 4.dp, 12.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item { TrashPanel(all, files.trashPart, files::showTrash) }
            item { Text(note, Modifier.padding(horizontal = 4.dp, vertical = 6.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
            items(files.trashShown.orEmpty(), { it.id }) { t ->
                val e = t.entry
                val from = if (t.document != null) t.origin.parent.orEmpty() else files.pathText(FileEntry(t.origin, e.folder, 0, 0))
                FileRow(e, if (selecting) t.id in files.selected else null, stringResource(R.string.files_deleted_when, relativeDay(t.deleted), from), Modifier, { files.toggle(t.id) }, t.origin.name, t.documents,
                    if (TrashPart.ANDROID.holds(t)) "Android" else "CasaDoc") { files.toggle(t.id) }
            }
        }
    }
}
