package net.maxeo.casadoc.ui.files

import net.maxeo.casadoc.ui.hyphenated
import net.maxeo.casadoc.files.FileEntry
import androidx.compose.ui.platform.LocalDensity
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.Category
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.ui.IconTile
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.Loading
import net.maxeo.casadoc.ui.LocalReserved
import net.maxeo.casadoc.ui.MenuAction
import net.maxeo.casadoc.ui.Panel
import net.maxeo.casadoc.ui.Refreshable
import net.maxeo.casadoc.ui.SectionTitle
import net.maxeo.casadoc.ui.SettingsButton
import net.maxeo.casadoc.ui.cloud.remoteCards
import net.maxeo.casadoc.ui.sizeText

/** La prima pagina di «Telefono»: ricerca, memorie, recenti, categorie, cartelle, preferiti, pulizie e collegamenti. */
@Composable
fun PhoneHomeScreen(model: AppViewModel, files: FilesViewModel, menu: (FileEntry) -> List<MenuAction>) {
    val home = files.home ?: return Loading()
    Refreshable(files.refreshing, files::reload, Modifier.statusBarsPadding()) { HomeGrid(model, files, home, menu) }
}

@Composable
private fun HomeGrid(model: AppViewModel, files: FilesViewModel, home: PhoneHome, menu: (FileEntry) -> List<MenuAction>) {
    // null finché non si sa se ce ne sono: mostrandoli prima salterebbero da un capo all'altro
    val remotes = files.remote?.list?.collectAsState()?.value
    // da un browser i collegamenti non si vedono, e non se ne aggiungono
    val reserved = LocalReserved.current
    // coi caratteri grandi le tessere sono meno e più larghe: le parole ci stanno
    val tile = 100.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.6f)
    LazyVerticalGrid(GridCells.Adaptive(tile), Modifier.fillMaxSize(), rememberPlaceState(files, Place.Home), PaddingValues(16.dp, 0.dp, 16.dp, 24.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        wide {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.common_phone), Modifier.weight(1f).padding(start = 4.dp).semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
                SettingsButton(model)
            }
        }
        wide { SearchButton(stringResource(R.string.files_search_phone)) { files.go(Place.Search(null)) } }
        items(home.volumes, { "volume ${it.root}" }, { GridItemSpan(maxLineSpan) }) { v -> VolumeCard(v) { files.go(Place.Folder(v.root)) } }
        // chi ha già dei collegamenti li usa come le memorie
        if (reserved != null && !remotes.isNullOrEmpty()) remoteCards(reserved, files)
        if (home.recent.isNotEmpty()) {
            wide {
                Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle(stringResource(R.string.files_recent), Modifier.weight(1f).padding(start = 4.dp))
                    TextButton({ files.go(Place.Recent) }) { Text(stringResource(R.string.files_see_all)) }
                }
            }
            wide {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(home.recent, { it.path }) { e -> FileTile(e, null, null, Modifier.width(112.dp), { open(model, files, e, home.recent) }, menu = { menu(e) }, onSelect = null) }
                }
            }
        }
        title(tr(R.string.files_categories))
        items(Category.entries, { "category $it" }) { c -> Tile(iconOf(c), stringResource(c.all), colorsOf(c)) { files.go(Place.Kind(c)) } }
        title(tr(R.string.files_folders))
        items(home.shortcuts, { "folder ${it.folder}" }) { s -> Tile(s.icon, stringResource(s.label), colorsOf(null, true)) { files.go(Place.Folder(s.folder)) } }
        // i libri sono sparsi fra le cartelle: lo scaffale li raccoglie
        item("books") { Tile(net.maxeo.casadoc.ui.books.BookIcons.Book, stringResource(R.string.books_title), colorsOf(null, true)) { model.sound.books.openShelf() } }
        if (home.favorites.isNotEmpty()) {
            title(tr(R.string.files_favorites))
            items(home.favorites, { "favorite ${it.path}" }, { GridItemSpan(maxLineSpan) }) { e ->
                FileRow(e, null, files.pathText(e), Modifier, { open(model, files, e, home.favorites) }, menu = { menu(e) }, onSelect = null)
            }
        }
        title(tr(R.string.files_space))
        wide { Line(Icons.Weight, stringResource(R.string.files_cleanup), stringResource(R.string.files_cleanup_detail)) { files.go(Place.Cleanup) } }
        wide {
            Line(Icons.Trash, stringResource(R.string.common_trash), if (home.trashed == 0) stringResource(R.string.files_trash_empty_short) else elements(home.trashed)) { files.go(Place.Bin) }
        }
        if (reserved != null && remotes?.isEmpty() == true) remoteCards(reserved, files)
    }
}

/** Sembra il campo per cercare, e porta dove si cerca davvero. */
@Composable
private fun SearchButton(label: String, onClick: () -> Unit) =
    Surface(onClick, Modifier.fillMaxWidth().padding(vertical = 4.dp).semantics { role = Role.Button }, shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            val color = MaterialTheme.colorScheme.onSurfaceVariant
            Icon(Icons.Search, null, Modifier.size(22.dp), color)
            Text(label, color = color, style = MaterialTheme.typography.bodyLarge)
        }
    }

/** Dove si era arrivati a scorrere in [place]: tornandoci ci si ritrova lì. */
@Composable
internal fun rememberPlaceState(files: FilesViewModel, place: Place): LazyGridState {
    val state = remember(place) { files.scrolls[place].let { LazyGridState(it?.first ?: 0, it?.second ?: 0) } }
    DisposableEffect(place) { onDispose { files.scrolls[place] = state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset } }
    return state
}

internal fun LazyGridScope.wide(content: @Composable () -> Unit) = item(span = { GridItemSpan(maxLineSpan) }) { content() }

internal fun LazyGridScope.title(text: String) = wide { SectionTitle(text, Modifier.padding(start = 4.dp, top = 18.dp, bottom = 4.dp)) }

@Composable
private fun VolumeCard(v: Volume, onClick: () -> Unit) = Panel(Modifier.fillMaxWidth(), onClick) {
    Row(Modifier.padding(16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        val (container, content) = colorsOf(null, true)
        IconTile(if (v.removable) Icons.Card else Icons.Phone, container, content)
        Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
            Text(v.name.toString(), style = MaterialTheme.typography.titleMedium)
            val used = v.total - v.free
            val full = if (v.total > 0) used.toFloat() / v.total else 0f
            LinearProgressIndicator({ full }, Modifier.fillMaxWidth().clearAndSetSemantics { }, if (full > 0.9f) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, drawStopIndicator = {})
            Text(stringResource(R.string.files_space_used, sizeText(used), sizeText(v.total)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Come si chiama l'elenco di tutti i file di un tipo, per non confonderlo con la cartella «Foto» o «Documenti». */
@get:StringRes
internal val Category.all: Int get() = when (this) {
    Category.PHOTOS -> R.string.files_all_photos
    Category.VIDEOS -> R.string.files_all_videos
    Category.AUDIO -> R.string.files_all_audio
    Category.DOCUMENTS -> R.string.files_all_documents
    Category.ARCHIVES -> R.string.files_all_archives
    Category.APPS -> R.string.files_installers
}

@Composable
private fun Tile(icon: ImageVector, label: String, colors: Pair<Color, Color>, onClick: () -> Unit) = Panel(Modifier.fillMaxWidth(), onClick) {
    Column(Modifier.fillMaxWidth().heightIn(min = 92.dp).padding(horizontal = 6.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        IconTile(icon, colors.first, colors.second, 40.dp)
        BoxWithConstraints {
            // il trattino solo a una parola che da sola non sta in una riga
            val style = MaterialTheme.typography.labelLarge
            val measurer = rememberTextMeasurer()
            val fits = remember(label, style, measurer, constraints.maxWidth) { label.split(' ').all { measurer.measure(it, style).size.width <= constraints.maxWidth } }
            Text(label, style = if (fits) style else style.hyphenated(), maxLines = 3, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
    }
}

@Composable
internal fun Line(icon: ImageVector, title: String, detail: String, onClick: () -> Unit) = Panel(Modifier.fillMaxWidth(), onClick) {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(24.dp), MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.Right, null, Modifier.size(20.dp), MaterialTheme.colorScheme.outline)
        Spacer(Modifier)
    }
}
