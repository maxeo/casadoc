package net.maxeo.casadoc.ui.files

import android.os.Environment
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.FileEntry
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.Loading
import net.maxeo.casadoc.ui.MenuAction
import net.maxeo.casadoc.ui.OverflowMenu
import net.maxeo.casadoc.ui.SelectionBar
import java.io.File

/**
 * La scelta di uno o più file, coi pezzi di «Telefono». Uno solo si sceglie toccandolo; se se ne possono scegliere più d'uno si comincia
 * tenendo premuto, e con foto e video basta un tocco. Quelli scelti restano anche cambiando cartella.
 */
@Composable
fun PickerScreen(files: FilesViewModel, choice: Choosing, onClose: () -> Unit, onOthers: () -> Unit, onDone: (List<File>) -> Unit) {
    if (choice.places.isEmpty()) return Loading()
    val request = choice.request
    val kind = request.kind
    val place = files.place
    val selected = files.selected
    val selecting = selected.isNotEmpty()
    val inside = choice.trail.up(place) != null
    val clear = { files.select(emptyList()) }
    BackHandler(inside || selecting) { if (inside) files.back() else clear() }
    val open = { e: FileEntry ->
        when {
            e.folder -> files.go(Place.Folder(e.file))
            request.multiple && (kind.media || selecting || request.tool != null) -> files.toggle(e.path)
            else -> onDone(listOf(e.file))
        }
    }
    val search = { files.go(Place.Search((place as? Place.Folder)?.file ?: Environment.getExternalStorageDirectory())) }

    Column(Modifier.fillMaxSize().imePadding()) {
        if (selecting) {
            val here = files.entries.orEmpty().filter { !it.folder }.map { it.path }
            // si aggiungono a quelli scelti altrove
            SelectionBar(selected.size, if (files.partial || selected.containsAll(here)) 0 else Int.MAX_VALUE, clear, { files.select(selected + here) }) {
                if (place !is Place.Search) IconAction(Icons.Search, stringResource(R.string.files_search_here), onClick = search)
            }
        }
        Column(Modifier.weight(1f).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .then(if (selecting) Modifier else Modifier.windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)))) {
            if (place is Place.Search) SearchScreen(files, place.root, selecting, if (request.tool == null) kind.searches else emptyList(), open)
            else {
                if (!selecting) FilesTop(if (request.copy != null) stringResource(R.string.common_copy_to_phone) else titleOf(request), { if (inside) files.back() else onClose() }) { PickerActions(files, search, onOthers) }
                QuickPlaces(choice.places, place, files::enter)
                if (place is Place.Folder) FolderContent(files, place.file, stringResource(if (kind == PickKind.FILES) R.string.common_folder_empty else R.string.files_none_here), open)
                else ListContent(files, open)
            }
        }
        if (request.copy != null && place is Place.Folder) Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            Button({ onDone(listOf(place.file)) }, Modifier.fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .padding(12.dp).heightIn(min = 48.dp)) { Text(stringResource(R.string.files_paste_here)) }
        }
        if (selecting) Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            Button({ onDone(selected.map(::File)) }, enabled = request.tool != net.maxeo.casadoc.Tool.MERGE || selected.size >= 2, modifier = Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .padding(horizontal = 16.dp, vertical = 10.dp).heightIn(min = 50.dp)) { Text(stringResource(R.string.library_add_count, selected.size), style = MaterialTheme.typography.titleMedium) }
        }
    }
}

@Composable
private fun titleOf(r: PickRequest) = stringResource(r.tool?.label ?: when (r.kind) {
    PickKind.FILES -> if (r.multiple) R.string.files_pick_many else R.string.common_open_file
    PickKind.MEDIA -> R.string.files_pick_media
    PickKind.PHOTOS -> R.string.files_pick_photos
    PickKind.SUBTITLES -> R.string.media_subtitles
    PickKind.AUDIO -> R.string.books_choose_audio
})

@Composable
private fun PickerActions(files: FilesViewModel, search: () -> Unit, onOthers: () -> Unit) {
    val sorting = remember { mutableStateOf(false) }
    // i recenti sono già dal più nuovo
    val sorts = files.place != Place.Recent
    val gridLabel = stringResource(if (files.grid) R.string.files_show_list else R.string.settings_grid)
    val gridIcon = if (files.grid) Icons.List else Icons.Grid
    IconAction(Icons.Search, stringResource(R.string.files_search_here), onClick = search)
    if (sorts) FileSortMenu(files, sorting)
    // su uno schermo stretto toglierebbe il posto al titolo: resta nei tre puntini
    if (LocalConfiguration.current.screenWidthDp >= 400) IconAction(gridIcon, gridLabel, onClick = files::toggleGrid)
    OverflowMenu(stringResource(R.string.common_more), buildList {
        if (files.choice?.request?.run { copy == null && tool == null } == true) add(MenuAction(Icons.App, stringResource(R.string.files_pick_other_apps), run = onOthers))
        if (sorts) add(MenuAction(Icons.Sort, stringResource(R.string.common_sort)) { sorting.value = true })
        add(MenuAction(gridIcon, gridLabel, run = files::toggleGrid))
        if (files.place is Place.Folder) add(MenuAction(Icons.Eye, stringResource(if (files.hiddenShown) R.string.files_hide_hidden else R.string.settings_show_hidden), run = files::toggleHiddenHere))
    })
}

/** La fila degli accessi rapidi, con evidenziato quello in cui ci si trova. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QuickPlaces(places: List<QuickPlace>, place: Place, onOpen: (Place) -> Unit) {
    val current = PickTrail.current(places.map { it.place }, place)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp)) {
        for (q in places) {
            val on = q.place == current
            val view = remember { BringIntoViewRequester() }
            if (on) LaunchedEffect(Unit) { view.bringIntoView() }
            FilterChip(on, { onOpen(q.place) }, { Text(q.label.toString(), Modifier.widthIn(max = 200.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                Modifier.bringIntoViewRequester(view), leadingIcon = { Icon(q.icon, null, Modifier.size(18.dp)) })
        }
    }
}

/** La proposta dell'accesso ai file, fatta una volta sola: senza si sceglie con Android. */
@Composable
fun PickerAccess(say: (UiText) -> Unit, onLater: () -> Unit) =
    AccessScreen(stringResource(R.string.files_pick_access_title), stringResource(R.string.files_pick_access_text), say) {
        TextButton(onLater, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.files_pick_later)) }
    }
