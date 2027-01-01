package net.maxeo.casadoc.ui.files

import net.maxeo.casadoc.Tool
import androidx.compose.ui.text.style.TextAlign
import android.os.Environment
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.LinearProgressIndicator
import android.widget.Toast
import net.maxeo.casadoc.cloud.RemoteStore
import net.maxeo.casadoc.ui.cloud.PathBar
import net.maxeo.casadoc.ui.NameDialog
import net.maxeo.casadoc.ui.Note
import net.maxeo.casadoc.ui.SpecialFolderCard
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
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
 * tenendo premuto, e con foto e video basta un tocco. Quelli scelti restano anche cambiando cartella. Per salvare si sceglie invece una
 * cartella, anche di un collegamento, col tasto in fondo ([onHere]).
 */
@Composable
fun PickerScreen(files: FilesViewModel, choice: Choosing, onClose: () -> Unit, onOthers: () -> Unit, onDone: (List<File>) -> Unit, onHere: () -> Unit = {}) {
    if (choice.places.isEmpty()) return Loading()
    val request = choice.request
    val kind = request.kind
    val place = files.place
    val selected = files.selected
    val selecting = selected.isNotEmpty()
    val inside = choice.trail.up(place) != null
    val clear = { files.select(emptyList()) }
    var creating by rememberSaveable { mutableStateOf(false) }
    BackHandler(inside || selecting) { if (inside) files.back() else clear() }
    val open: (FileEntry) -> Unit = { e ->
        when {
            e.folder && place is Place.Remote -> files.remote?.entriesOf(setOf(e.path))?.firstOrNull()?.let { files.go(place.copy(steps = place.steps + Step(it.id, it.name))) } ?: Unit
            e.folder -> files.go(Place.Folder(e.file))
            request.multiple && (kind.media || selecting || request.tool != null) -> files.toggle(e.path)
            else -> onDone(listOf(e.file))
        }
    }
    val search = { files.go(Place.Search((place as? Place.Folder)?.file ?: Environment.getExternalStorageDirectory())) }
    val save = request.save

    Column(Modifier.fillMaxSize().imePadding()) {
        if (selecting) {
            val here = files.entries.orEmpty().filter { !it.folder }.map { it.path }
            // si aggiungono a quelli scelti altrove
            SelectionBar(selected.size, if (files.partial || selected.containsAll(here)) 0 else Int.MAX_VALUE, clear, { files.select(selected + here) }) {
                if (place !is Place.Search) IconAction(Icons.Search, stringResource(R.string.files_search_here), onClick = search)
            }
        }
        Column(Modifier.weight(1f).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .then(if (selecting || save != null) Modifier else Modifier.windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)))) {
            if (place is Place.Search) SearchScreen(files, place.root, selecting, if (request.tool == null) kind.searches else emptyList(), onOpen = open)
            else {
                if (!selecting) FilesTop(if (save != null) saveTitle(save) else titleOf(request), { if (inside) files.back() else onClose() }) {
                    PickerActions(files, search, onOthers) { creating = true }
                }
                if (save != null && !files.granted) MoreAccess(files)
                QuickPlaces(choice.places, place, files::enter)
                when (place) {
                    is Place.Folder -> FolderContent(files, place.file, stringResource(if (save != null) R.string.files_no_folders_here else if (kind == PickKind.FILES) R.string.common_folder_empty else R.string.files_none_here), onOpen = open)
                    is Place.Remote -> RemoteContent(files, place, open)
                    Place.Downloads -> Note(stringResource(R.string.files_downloads_note))
                    else -> ListContent(files, onOpen = open)
                }
            }
        }
        if (save != null && place !is Place.Search) Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            val fits = SavePlace.of(place) != null
            Button(onHere, Modifier.fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .padding(12.dp).heightIn(min = 48.dp), enabled = fits && files.problem == null, colors = readableOff()) {
                // spento dice perché: l'elenco dei drive condivisi non è una cartella
                Text(stringResource(if (!fits) R.string.files_pick_enter_folder else when (save) { SaveAction.COPY -> R.string.files_copy_here; SaveAction.MOVE -> R.string.files_move_here; SaveAction.SAVE -> R.string.files_save_here; SaveAction.EXTRACT -> R.string.files_extract_here }))
            }
        }
        if (selecting) Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            Button({ onDone(selected.map(::File)) }, enabled = selected.size >= pickMinimum(request), modifier = Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .padding(horizontal = 16.dp, vertical = 10.dp).heightIn(min = 50.dp), colors = readableOff()) { Text(pickLabel(request, selected.size).toString(), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center) }
        }
    }
    if (creating) NameDialog(stringResource(R.string.common_new_folder), stringResource(R.string.common_name), stringResource(R.string.common_new_folder), stringResource(R.string.common_create), { creating = false }) { name ->
        when (place) {
            is Place.Remote -> files.remote?.newFolder(place, name)
            else -> files.newFolder(name)
        }
    }
}

@Composable
private fun saveTitle(save: SaveAction) = stringResource(when (save) {
    SaveAction.COPY -> R.string.common_copy
    SaveAction.MOVE -> R.string.files_move
    SaveAction.SAVE, SaveAction.EXTRACT -> R.string.viewer_choose_where
})

/** Quanti file servono almeno. */
internal fun pickMinimum(r: PickRequest) = if (r.tool == Tool.MERGE) 2 else 1

/** Il tasto in fondo dice che cosa succede a quelli scelti; se non bastano, quanti ne servono. */
internal fun pickLabel(r: PickRequest, count: Int): UiText = when {
    count < pickMinimum(r) -> UiText(R.string.files_pick_two)
    r.tool == Tool.MERGE -> UiText.plural(R.plurals.files_pick_merge, count, count)
    r.verb == PickVerb.CONVERT || r.tool == Tool.CONVERT -> UiText.plural(R.plurals.files_pick_convert, count, count)
    r.verb == PickVerb.UPLOAD -> UiText.plural(R.plurals.files_pick_upload, count, count)
    else -> UiText(R.string.library_add_count, count)
}

/** Senza l'accesso ai file si salva in Download e nei collegamenti; con l'accesso si vedono tutte le cartelle. */
@Composable
private fun MoreAccess(files: FilesViewModel) {
    val context = LocalContext.current
    val request = rememberAccessRequest { Toast.makeText(context, it.toString(), Toast.LENGTH_LONG).show() }
    Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), MaterialTheme.shapes.medium, MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer) {
        Column(Modifier.padding(start = 14.dp, top = 12.dp, end = 8.dp, bottom = 4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Folder, null, Modifier.size(22.dp))
                Text(stringResource(R.string.files_pick_more_access), style = MaterialTheme.typography.bodyMedium)
            }
            TextButton(request, Modifier.align(Alignment.End).heightIn(min = 48.dp)) { Text(stringResource(R.string.common_give_access)) }
        }
    }
}

/** Le cartelle di un collegamento in cui si può salvare. I posti condivisi si raggiungono dal riquadro in cima, ma lì dentro non si salva. */
@Composable
private fun RemoteContent(files: FilesViewModel, place: Place.Remote, open: (FileEntry) -> Unit) {
    val entries = files.entries
    val problem = files.problem
    PathBar(files, place)
    if (files.partial) LinearProgressIndicator(Modifier.fillMaxWidth())
    when {
        problem != null -> Note(problem.toString())
        entries == null -> Loading()
        else -> {
            val names = files.remote?.shared.orEmpty()
            val title = stringResource(R.string.cloud_shared_drives)
            val top: (@Composable () -> Unit)? = if (names.isEmpty()) null else ({ SpecialFolderCard(Icons.People, title, names.joinToString(), Modifier, true) { files.go(place.copy(steps = place.steps + Step(RemoteStore.SHARED, title))) } })
            FileCollection(files, entries, stringResource(R.string.files_no_folders_here), where = false, top = top, onOpen = open)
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
    PickKind.PDF -> R.string.pages_pdf_pick
    PickKind.VIDEO_PROJECTS -> R.string.projectimport_choose
})

@Composable
private fun PickerActions(files: FilesViewModel, search: () -> Unit, onOthers: () -> Unit, onNewFolder: () -> Unit) {
    val sorting = remember { mutableStateOf(false) }
    // i recenti sono già dal più nuovo
    val sorts = files.place != Place.Recent && files.place != Place.Downloads
    val gridLabel = stringResource(if (files.grid) R.string.files_show_list else R.string.settings_grid)
    val gridIcon = if (files.grid) Icons.List else Icons.Grid
    val place = files.place
    val saving = files.choice?.request?.save != null
    if (place is Place.Folder || !saving) IconAction(Icons.Search, stringResource(R.string.files_search_here), onClick = search)
    if (sorts) FileSortMenu(files, sorting)
    // su uno schermo stretto toglierebbe il posto al titolo: resta nei tre puntini
    if (LocalConfiguration.current.screenWidthDp >= 400) IconAction(gridIcon, gridLabel, onClick = files::toggleGrid)
    OverflowMenu(stringResource(R.string.common_more), buildList {
        if (files.choice?.request?.run { save == null && tool == null } == true) add(MenuAction(Icons.App, stringResource(R.string.files_pick_other_apps), run = onOthers))
        if (saving && (place is Place.Folder || place is Place.Remote && !place.isShared)) add(MenuAction(Icons.NewFolder, stringResource(R.string.common_new_folder), run = onNewFolder))
        if (sorts) add(MenuAction(Icons.Sort, stringResource(R.string.common_sort)) { sorting.value = true })
        add(MenuAction(gridIcon, gridLabel, run = files::toggleGrid))
        if (files.place is Place.Folder) add(MenuAction(Icons.Eye, stringResource(if (files.hiddenShown) R.string.files_hide_hidden else R.string.settings_show_hidden), run = files::toggleHiddenHere))
    })
}

/** La richiesta dell'accesso ai file, per scegliere un file: chi non lo vuole dare sceglie con «Altre app». */
@Composable
fun PickerAccess(say: (UiText) -> Unit, onOthers: () -> Unit) =
    AccessScreen(stringResource(R.string.files_pick_access_title), stringResource(R.string.files_pick_access_text), say) {
        TextButton(onOthers, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.files_pick_other_apps)) }
    }

/** Il pulsante spento dice che cosa manca: si deve leggere. */
@Composable
private fun readableOff() = ButtonDefaults.buttonColors(disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant)
