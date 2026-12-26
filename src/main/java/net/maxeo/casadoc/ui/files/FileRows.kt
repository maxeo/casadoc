package net.maxeo.casadoc.ui.files

import net.maxeo.casadoc.ui.RowMenu
import net.maxeo.casadoc.ui.MenuAction
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.MutableState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.Category
import net.maxeo.casadoc.files.FileEntry
import net.maxeo.casadoc.files.SortBy
import net.maxeo.casadoc.files.index.Snippet
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.ui.FastScroller
import net.maxeo.casadoc.ui.IconTile
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.Note
import net.maxeo.casadoc.ui.Refreshable
import net.maxeo.casadoc.ui.ScrollMark
import net.maxeo.casadoc.ui.ScrollMarks
import net.maxeo.casadoc.ui.SectionTitle
import net.maxeo.casadoc.ui.SelectablePanel
import net.maxeo.casadoc.ui.relativeDay
import net.maxeo.casadoc.ui.sizeText

/** Tocco su una riga: una cartella si apre qui, un file nel suo visore, le foto, i video e gli audio con gli altri dell'elenco accanto. */
fun open(model: AppViewModel, files: FilesViewModel, e: FileEntry, around: List<FileEntry>) {
    if (e.folder) return files.go(Place.Folder(e.file))
    val group = listOf(setOf(Category.PHOTOS, Category.VIDEOS), setOf(Category.AUDIO)).firstOrNull { e.category in it }.orEmpty()
    model.openFile(e.file, around.filter { it.category in group }.map { it.file }, files.inside?.wordFor(e))
}

/**
 * Un elenco di file da aprire o da scegliere, a righe o a griglia; [where] scrive anche in che cartella sono, [menu] ha le voci dei tre
 * puntini di ogni riga. [atTop] c'è se in basso sta un pulsante: gli si lascia il posto, e gli si dice se si è in cima.
 */
@Composable
fun FileCollection(files: FilesViewModel, entries: List<FileEntry>, empty: String, where: Boolean, top: (@Composable () -> Unit)? = null, menu: ((FileEntry) -> List<MenuAction>)? = null, end: (@Composable () -> Unit)? = null, atTop: MutableState<Boolean>? = null, onOpen: (FileEntry) -> Unit) {
    if (entries.isEmpty()) {
        if (top != null) Box(Modifier.padding(12.dp, 4.dp)) { top() }
        return Note(empty)
    }
    val place = files.place
    // fra i più grandi conta la misura, e di quelli trovati dentro il testo: la griglia non li scrive
    val found = files.inside.takeIf { place is Place.Search }
    val grid = files.grid && place != Place.Largest && entries.none { found?.snippet(it) != null }
    val state = remember(place) {
        val before = files.scrolls[place]
        // arrivando qui con «Vai alla cartella» si parte dal file cercato
        val looked = if (before == null) files.selected.singleOrNull()?.let { path -> entries.indexOfFirst { it.path == path } } else null
        LazyGridState(before?.first ?: looked?.coerceAtLeast(0) ?: 0, before?.second ?: 0)
    }
    DisposableEffect(place) { onDispose { files.scrolls[place] = state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset } }
    var sorted by remember { mutableStateOf(files.order) }
    LaunchedEffect(files.order) {
        if (sorted != files.order) {
            sorted = files.order
            state.scrollToItem(0)
        }
    }
    // chi è in cima ci resta: quello che si aggiunge davanti, come una cartella appena creata, se no resterebbe nascosto sopra
    var shown by remember(place) { mutableStateOf(entries) }
    if (shown !== entries) SideEffect {
        if (place !is Place.Search && files.selected.isEmpty() && state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0) state.requestScrollToItem(0)
        shown = entries
    }
    if (atTop != null) LaunchedEffect(state, atTop) {
        try {
            snapshotFlow { state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset < 40 }.collect { atTop.value = it }
        } finally {
            atTop.value = true
        }
    }
    val below = if (atTop != null) 88.dp else 24.dp
    val selecting = files.selected.isNotEmpty()
    val list = @Composable {
        LazyVerticalGrid(if (grid) GridCells.Adaptive(108.dp) else GridCells.Adaptive(330.dp), Modifier.fillMaxSize(), state, PaddingValues(12.dp, 4.dp, 12.dp, below),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(if (grid) 8.dp else 4.dp)) {
            if (top != null) item(TOP, { GridItemSpan(maxLineSpan) }) { Box(Modifier.padding(bottom = 4.dp)) { top() } }
            // prima quelli trovati per nome, poi quelli per quello che contengono
            val named = if (found == null) entries.size else entries.indexOfFirst(found::isOnlyInside).let { if (it < 0) entries.size else it }
            val row: @Composable (FileEntry) -> Unit = { e ->
                val selected = if (selecting && files.selectable(e)) e.path in files.selected else null
                val select = if (files.selectable(e)) ({ files.toggle(e.path) }) else null
                if (grid) FileTile(e, selected, if (where) files.pathText(e) else null, Modifier, { onOpen(e) }, onSelect = select)
                else FileRow(e, selected, if (where) files.pathText(e) else null, Modifier, { onOpen(e) }, snippet = found?.snippet(e), menu = menu?.let { { it(e) } }, onSelect = select)
            }
            items(entries.subList(0, named), { it.path }, contentType = { grid }) { row(it) }
            if (named < entries.size) {
                item(INSIDE, { GridItemSpan(maxLineSpan) }) { SectionTitle(stringResource(R.string.search_found_inside), Modifier.padding(start = 4.dp, top = 14.dp, bottom = 4.dp)) }
                items(entries.subList(named, entries.size), { it.path }, contentType = { grid }) { row(it) }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                val folders = entries.count { it.folder }
                val plain = entries.size - folders
                Text(if (files.partial) stringResource(R.string.files_more_coming) else listOfNotNull(
                    if (folders > 0) pluralStringResource(R.plurals.library_folders_count, folders, folders) else null,
                    if (plain > 0) totalSize(entries)?.let { stringResource(R.string.files_count_and_size, pluralStringResource(R.plurals.files_plain_count, plain, plain), sizeText(it)) } ?: pluralStringResource(R.plurals.files_plain_count, plain, plain) else null).joinToString(" · "),
                    Modifier.fillMaxWidth().padding(12.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            }
            if (end != null) item(END, { GridItemSpan(maxLineSpan) }) { end() }
        }
    }
    val mark = marks(files, entries)
    Box {
        if (files.canReload) Refreshable(files.refreshing, files::reload) { list() } else list()
        FastScroller(state, Modifier.padding(top = 4.dp, bottom = below), if (top == null) 0 else 1, mark)
    }
}

/** Che cosa scrive [FastScroller] in ogni punto: segue l'ordine in cui sono i file, che non in tutti i posti è quello scelto. */
@Composable
private fun marks(files: FilesViewModel, entries: List<FileEntry>): (Int) -> ScrollMark? {
    val folders = stringResource(R.string.files_folders)
    val by = when (files.place) {
        is Place.Kind -> if (files.choice != null) files.order.by else SortBy.DATE
        Place.Recent -> SortBy.DATE
        Place.Largest, is Place.Old -> SortBy.SIZE
        else -> files.order.by
    }
    return remember(entries, by, folders) {
        val marks = ScrollMarks()
        // le cartelle in cima ricomincerebbero anni e lettere: si dice solo che sono cartelle
        val apart = entries.any { it.folder } && entries.any { !it.folder };
        { i: Int ->
            entries.getOrNull(i)?.let { e ->
                if (apart && e.folder) ScrollMark(folders, null) else when (by) {
                    SortBy.NAME -> marks.name(e.name)
                    SortBy.DATE -> marks.date(e.modified)
                    SortBy.CREATED -> marks.date(e.created)
                    SortBy.ADDED -> marks.date(if (e.added > 0) e.added else e.modified)
                    SortBy.SIZE -> e.size.takeIf { it >= 0 }?.let(marks::size)
                    SortBy.TYPE -> FileTypes.extensionOf(e.name).takeIf { it.isNotEmpty() }?.let(marks::plain)
                }
            }
        }
    }
}

// un percorso comincia con «/»
private const val INSIDE = "inside"
private const val TOP = "top"
private const val END = "end"

@Composable
fun FileRow(e: FileEntry, selected: Boolean?, where: String?, modifier: Modifier, onOpen: () -> Unit, name: String = e.name, documents: Int? = null, tag: String? = null, snippet: Snippet? = null, menu: (() -> List<MenuAction>)? = null, onSelect: (() -> Unit)?) =
    SelectablePanel(modifier.fillMaxWidth(), selected, onOpen, onSelect) {
        val more = menu?.takeIf { selected == null }
        Row(Modifier.heightIn(min = 64.dp).padding(start = 12.dp, end = if (more != null) 2.dp else 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selected == true) IconTile(Icons.Check, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary, 46.dp)
            else Thumbnail(e, Modifier.size(46.dp), 25.dp)
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(name, Modifier.weight(1f).alignByBaseline(), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (tag != null) Text(tag, Modifier.alignByBaseline(), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                }
                Text(listOfNotNull(if (e.folder) stringResource(R.string.common_folder) else null, documents?.let { pluralStringResource(R.plurals.library_documents_count, it, it) }, shownSize(e)?.let(::sizeText), dateText(e)).joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (snippet != null) SnippetText(snippet)
                if (where != null) Text(where, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.StartEllipsis)
            }
            if (more != null) RowMenu(stringResource(R.string.common_more_for, name), actions = more)
        }
    }

// la data dell'ordine scelto: arrivo e creazione ci sono solo nel loro; una creazione che non si sa non si sostituisce con la modifica
@Composable
private fun dateText(e: FileEntry) = when {
    e.added > 0 -> stringResource(R.string.files_arrived_when, relativeDay(e.added))
    e.created > 0 -> stringResource(R.string.files_created_when, relativeDay(e.created))
    e.created == FileEntry.UNKNOWN || e.modified <= 0 -> null
    else -> relativeDay(e.modified)
}

@Composable
fun FileTile(e: FileEntry, selected: Boolean?, where: String?, modifier: Modifier, onOpen: () -> Unit, menu: (() -> List<MenuAction>)? = null, onSelect: (() -> Unit)?) =
    SelectablePanel(modifier.fillMaxWidth(), selected, onOpen, onSelect) {
        Column(Modifier.padding(6.dp), Arrangement.spacedBy(6.dp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
                Thumbnail(e, Modifier.fillMaxSize(), 40.dp)
                if (selected == true) Icon(Icons.Check, null, Modifier.align(Alignment.TopEnd).padding(6.dp).background(MaterialTheme.colorScheme.primary, CircleShape).padding(5.dp).size(18.dp), MaterialTheme.colorScheme.onPrimary)
                else if (menu != null) RowMenu(stringResource(R.string.common_more_for, e.name), Modifier.align(Alignment.TopEnd), over = true, actions = menu)
            }
            Text(e.name, Modifier.fillMaxWidth().padding(horizontal = 2.dp), style = MaterialTheme.typography.labelLarge, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            if (where != null) Text(where, Modifier.fillMaxWidth().padding(horizontal = 2.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.StartEllipsis, textAlign = TextAlign.Center)
        }
    }

/** La misura da scrivere nella riga: un file vuoto dice «0 byte», una che il servizio non dice ([FileEntry.UNKNOWN]) non si scrive. */
internal fun shownSize(e: FileEntry): Long? = if (e.size > 0 || !e.folder && e.size == 0L) e.size else null

/** Quanto occupano i file di [entries]; null se di qualcuno non si sa: non conta come zero. */
internal fun totalSize(entries: List<FileEntry>): Long? = entries.filter { !it.folder }.let { files -> if (files.any { it.size < 0 }) null else files.sumOf { it.size } }
