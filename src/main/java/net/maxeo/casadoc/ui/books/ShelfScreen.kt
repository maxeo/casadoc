package net.maxeo.casadoc.ui.books

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.books.Books
import net.maxeo.casadoc.books.BookKind
import net.maxeo.casadoc.books.Shelf
import net.maxeo.casadoc.books.ShelfBook
import net.maxeo.casadoc.books.ShelfFilter
import net.maxeo.casadoc.books.ShelfOrder
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.ui.AppMenu
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.Loading
import net.maxeo.casadoc.ui.SearchField
import net.maxeo.casadoc.ui.guides.HowToButton

/** Lo scaffale: «Continua», i filtri, la ricerca e i libri, con le copertine. [onAddAudio] fa scegliere un audiolibro da aggiungere. */
@Composable
fun ShelfScreen(model: AppViewModel, books: Books, onAddAudio: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("books", Context.MODE_PRIVATE) }
    var filter by rememberSaveable { mutableStateOf(ShelfFilter.entries.firstOrNull { it.name == prefs.getString(FILTER, null) } ?: ShelfFilter.ALL) }
    var order by rememberSaveable { mutableStateOf(ShelfOrder.entries.firstOrNull { it.name == prefs.getString(ORDER, null) } ?: ShelfOrder.RECENT) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    BackHandler {
        if (searching) {
            searching = false
            query = ""
        } else books.closeShelf()
    }
    // di un documento chiuso non si vede niente finché non si sblocca
    val all = books.shelf.books?.filter { it.document == null || !model.closed(it.folder) }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).windowInsetsPadding(WindowInsets.safeDrawing).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) { }) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(Icons.Back, stringResource(R.string.common_back)) {
                if (searching) {
                    searching = false
                    query = ""
                } else books.closeShelf()
            }
            if (searching) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { focus.requestFocus() }
                SearchField(query, { query = it }, stringResource(R.string.books_search), Modifier.weight(1f).padding(end = 8.dp).focusRequester(focus))
            } else {
                Text(stringResource(R.string.books_title), Modifier.weight(1f).padding(horizontal = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                IconAction(Icons.Search, stringResource(R.string.books_search)) { searching = true }
                HowToButton(model, "listen")
                ShelfMenu(order, {
                    order = it
                    prefs.edit().putString(ORDER, it.name).apply()
                }, onAddAudio)
            }
        }
        if (all == null) return@Column Loading()
        val shown = remember(all, filter, query, order) { Shelf.show(all, filter, query, order, Formats.locale) }
        val going = if (query.isBlank() && filter == ShelfFilter.ALL) Shelf.continuing(all) else null
        LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 24.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (going != null) {
                wide { Text(stringResource(R.string.books_continue), Modifier.padding(top = 4.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium) }
                wide { ContinueCard(going, { books.read(going.path, going.title, going.key) }) { books.read(going.path, going.title, going.key, listen = true) } }
            }
            wide {
                Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                    for (f in ShelfFilter.entries) FilterChip(f == filter, {
                        filter = f
                        prefs.edit().putString(FILTER, f.name).apply()
                    }, { Text(stringResource(f.label)) }, Modifier.heightIn(min = 48.dp))
                }
            }
            if (shown.isEmpty()) wide { Empty(books, all.isEmpty()) }
            items(shown, { it.key }) { book -> BookTile(book, { books.read(book.path, book.title, book.key, narrator = true) }) { books.read(book.path, book.title, book.key) } }
            if (books.shelf.scanning && shown.isNotEmpty()) wide {
                Text(stringResource(R.string.books_looking), Modifier.fillMaxWidth().padding(8.dp), MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

private val ShelfFilter.label get() = when (this) {
    ShelfFilter.ALL -> R.string.books_filter_all
    ShelfFilter.READ -> R.string.books_filter_read
    ShelfFilter.LISTEN -> R.string.books_filter_listen
    ShelfFilter.BOTH -> R.string.books_filter_both
}

private val ShelfOrder.label get() = when (this) {
    ShelfOrder.RECENT -> R.string.books_order_recent
    ShelfOrder.TITLE -> R.string.books_order_title
    ShelfOrder.AUTHOR -> R.string.books_order_author
    ShelfOrder.PROGRESS -> R.string.books_order_progress
}

@Composable
private fun ShelfMenu(order: ShelfOrder, onOrder: (ShelfOrder) -> Unit, onAddAudio: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconAction(Icons.More, stringResource(R.string.common_more)) { open = true }
        AppMenu(open, { open = false }) {
            Text(stringResource(R.string.books_order), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
            for (o in ShelfOrder.entries) DropdownMenuItem({ Text(stringResource(o.label), fontWeight = if (o == order) FontWeight.Bold else null) }, {
                open = false
                onOrder(o)
            }, trailingIcon = { if (o == order) Icon(Icons.Done, stringResource(R.string.common_chosen), Modifier.size(20.dp), MaterialTheme.colorScheme.primary) })
            DropdownMenuItem({ Text(stringResource(R.string.books_add_audio)) }, {
                open = false
                onAddAudio()
            }, leadingIcon = { Icon(BookIcons.Ear, null) })
        }
    }
}

private fun androidx.compose.foundation.lazy.grid.LazyGridScope.wide(content: @Composable () -> Unit) = item(span = { GridItemSpan(maxLineSpan) }) { content() }

/** «Capitolo 3 · 12%», o «Nuovo», «Finito». */
@Composable
private fun state(book: ShelfBook): String = when {
    book.finished -> stringResource(R.string.books_finished)
    book.new -> stringResource(R.string.books_new)
    else -> bookPercent(book.progress)
}

@Composable
private fun ContinueCard(book: ShelfBook, onRead: () -> Unit, onListen: () -> Unit) = Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
    Row(Modifier.padding(12.dp), Arrangement.spacedBy(14.dp)) {
        BookCover(book.title, book.author, book.cover, Modifier.width(92.dp))
        Column(Modifier.weight(1f)) {
            Text(book.title, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (book.author.isNotBlank()) Text(book.author, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            // il titolo del capitolo si accorcia, la percentuale resta intera
            Row(Modifier.padding(top = 6.dp)) {
                val style = MaterialTheme.typography.bodyMedium
                val color = MaterialTheme.colorScheme.onSurfaceVariant
                if (book.chapter.isNotBlank()) Text(book.chapter, Modifier.weight(1f, fill = false), color, maxLines = 1, overflow = TextOverflow.Ellipsis, style = style)
                Text(if (book.chapter.isNotBlank()) " · " + bookPercent(book.progress) else bookPercent(book.progress), color = color, maxLines = 1, style = style)
            }
            LinearProgressIndicator({ book.progress.toFloat() }, Modifier.fillMaxWidth().padding(vertical = 8.dp).clearAndSetSemantics { }, drawStopIndicator = {})
            Spacer(Modifier.weight(1f))
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                if (book.canRead) Button(onRead, Modifier.weight(1f).heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Icon(BookIcons.Book, null, Modifier.size(18.dp))
                    Text(stringResource(R.string.books_read), Modifier.padding(start = 5.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(onListen, Modifier.weight(1f).heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Icon(BookIcons.Ear, null, Modifier.size(18.dp))
                    Text(stringResource(R.string.books_listen), Modifier.padding(start = 5.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun BookTile(book: ShelfBook, onLink: () -> Unit, onOpen: () -> Unit) {
    val status = state(book)
    val kind = stringResource(when (book.kind) {
        BookKind.READ -> R.string.books_filter_read
        BookKind.LISTEN -> R.string.books_filter_listen
        BookKind.BOTH -> R.string.books_filter_both
    })
    // tenendo premuto: collegare o cambiare l'audiolibro di un libro da leggere, senza far partire la voce
    var menu by remember { mutableStateOf(false) }
    val linkLabel = stringResource(if (book.kind == BookKind.BOTH) R.string.books_change_audio else R.string.books_link_audio)
    val canLink = book.kind != BookKind.LISTEN
    Box {
    Column(Modifier.clip(RoundedCornerShape(8.dp)).combinedClickable(role = Role.Button, onLongClickLabel = linkLabel.takeIf { canLink }, onLongClick = { if (canLink) menu = true }, onClick = onOpen)
        .semantics(mergeDescendants = true) { contentDescription = listOf(book.title, book.author, kind, status).filter { it.isNotBlank() }.joinToString(", ") }) {
        BookCover(book.title, book.author, book.cover, Modifier.fillMaxWidth(), badges = (book.kind != BookKind.LISTEN) to (book.kind != BookKind.READ))
        LinearProgressIndicator({ book.progress.toFloat() }, Modifier.fillMaxWidth().padding(top = 6.dp).clearAndSetSemantics { }, drawStopIndicator = {})
        Text(book.title, Modifier.padding(top = 6.dp).clearAndSetSemantics { }, style = MaterialTheme.typography.labelLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
        Text(status, Modifier.clearAndSetSemantics { }, MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
    AppMenu(menu, { menu = false }) {
        DropdownMenuItem({ Text(linkLabel) }, {
            menu = false
            onLink()
        }, leadingIcon = { Icon(BookIcons.Ear, null) })
    }
    }
}

@Composable
private fun Empty(books: Books, nothing: Boolean) = Text(
    stringResource(if (books.shelf.scanning) R.string.books_looking else if (nothing) R.string.books_none else R.string.books_none_here),
    Modifier.fillMaxWidth().padding(24.dp), MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge,
)

private const val FILTER = "filter"
private const val ORDER = "order"
