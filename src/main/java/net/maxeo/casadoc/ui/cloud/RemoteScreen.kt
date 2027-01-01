package net.maxeo.casadoc.ui.cloud

import net.maxeo.casadoc.files.FileEntry
import net.maxeo.casadoc.ui.files.RemotePick
import net.maxeo.casadoc.ui.files.PickVerb
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import net.maxeo.casadoc.R
import net.maxeo.casadoc.cloud.RemoteEntry
import net.maxeo.casadoc.cloud.RemoteFeature
import net.maxeo.casadoc.cloud.RemoteKind
import net.maxeo.casadoc.cloud.RemoteStore
import net.maxeo.casadoc.cloud.RemoteStores
import net.maxeo.casadoc.cloud.RemoteTexts
import net.maxeo.casadoc.cloud.SavedRemote
import net.maxeo.casadoc.cloud.host
import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.files.SortBy
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.ui.BarButton
import net.maxeo.casadoc.ui.ConfirmDialog
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.IconTile
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.Loading
import net.maxeo.casadoc.ui.MenuAction
import net.maxeo.casadoc.ui.NameDialog
import net.maxeo.casadoc.ui.OverflowMenu
import net.maxeo.casadoc.ui.Panel
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.ui.SearchField
import net.maxeo.casadoc.ui.SortChoice
import net.maxeo.casadoc.ui.SortMenu
import net.maxeo.casadoc.ui.SortSwitch
import net.maxeo.casadoc.ui.SpecialFolderCard
import net.maxeo.casadoc.ui.files.FileCollection
import net.maxeo.casadoc.ui.files.FilesTop
import net.maxeo.casadoc.ui.files.FilesViewModel
import net.maxeo.casadoc.ui.files.Line
import net.maxeo.casadoc.ui.files.LocalThumbnailSource
import net.maxeo.casadoc.ui.files.PasteMode
import net.maxeo.casadoc.ui.files.PastePlaces
import net.maxeo.casadoc.ui.files.Place
import net.maxeo.casadoc.ui.files.Step
import net.maxeo.casadoc.ui.files.colorsOf
import net.maxeo.casadoc.ui.files.rememberFilePicker
import net.maxeo.casadoc.ui.files.wide
import net.maxeo.casadoc.ui.settingsAction
import net.maxeo.casadoc.ui.sizeText

// ---------------------------------------------------------------- nella prima pagina

/** I collegamenti e, se c'è almeno un servizio, «Aggiungi collegamento». */
internal fun LazyGridScope.remoteCards(reserved: Reserved, files: FilesViewModel) {
    wide { reserved.RemoteCards(files) }
}

@Composable
private fun Reserved.RemoteCards(files: FilesViewModel) {
    val list by files.cloud.list.collectAsState()
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    val add = RemoteStores.available.isNotEmpty()
    if (list.isNullOrEmpty() && !add) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (x in list.orEmpty()) RemoteCard(x, { if (x.locked) files.go(Place.Connect(x.account.id)) else files.go(files.cloud.top(x.account.id, x.account.name)) }, listOf(
            MenuAction(Icons.Settings, stringResource(R.string.cloud_edit)) { files.go(Place.Connect(x.account.id)) },
            MenuAction(Icons.Edit, stringResource(R.string.common_rename)) { renaming = x.account.id },
            MenuAction(Icons.Trash, stringResource(R.string.cloud_remove), danger = true) { removing = x.account.id }))
        if (add) Line(Icons.Add, stringResource(R.string.cloud_add), stringResource(R.string.cloud_add_detail)) { files.go(Place.Connect(null)) }
    }
    fun of(id: String?) = list?.firstOrNull { it.account.id == id }?.account
    of(renaming)?.let { a -> NameDialog(stringResource(R.string.common_rename), stringResource(R.string.common_name), a.name, stringResource(R.string.common_rename), { renaming = null }) { files.cloud.renameAccount(a.id, it) } }
    of(removing)?.let { a -> ConfirmDialog(stringResource(R.string.cloud_remove_title), stringResource(R.string.cloud_remove_text, a.name), stringResource(R.string.cloud_remove), danger = true, { removing = null }) { files.cloud.removeAccount(a.id) } }
}

/** Ogni servizio si riconosce dalla sua icona, sempre a tratto come le altre. */
internal fun iconOf(kind: RemoteKind) = when (kind) {
    RemoteKind.WEBDAV -> Icons.Globe
    RemoteKind.S3 -> Icons.Bucket
    RemoteKind.SFTP -> Icons.Terminal
    RemoteKind.SMB -> Icons.Server
    RemoteKind.GOOGLE_DRIVE -> Icons.Drive
    RemoteKind.DROPBOX -> Icons.Dropbox
    RemoteKind.ONEDRIVE -> Icons.Cloud
}

@Composable
private fun RemoteCard(x: SavedRemote, onOpen: () -> Unit, actions: List<MenuAction>) = Panel(Modifier.fillMaxWidth(), onOpen) {
    Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        val (container, content) = colorsOf(null, true)
        IconTile(iconOf(x.account.kind), container, content)
        Column(Modifier.weight(1f)) {
            Text(x.account.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (x.locked) Text(stringResource(R.string.cloud_password_again), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            else Text(listOf(RemoteTexts.name(x.account.kind), x.account.host).filter { it.isNotEmpty() && it != x.account.name }.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        }
        OverflowMenu(stringResource(R.string.common_more_for, x.account.name), actions)
    }
}

// ---------------------------------------------------------------- una cartella

/** Una cartella di un collegamento, come quelle del telefono. */
@Composable
fun Reserved.RemoteScreen(model: AppViewModel, files: FilesViewModel, place: Place.Remote, selecting: Boolean) {
    var creating by rememberSaveable { mutableStateOf(false) }
    val sorting = remember { mutableStateOf(false) }
    val remote = files.cloud
    val upload = rememberFilePicker(PickKind.FILES, verb = PickVerb.UPLOAD) { remote.upload(it, place) }
    var renaming by remember { mutableStateOf<RemoteEntry?>(null) }
    var deleting by remember { mutableStateOf<List<RemoteEntry>?>(null) }
    // nell'elenco dei posti condivisi non c'è niente da spostare o rinominare
    val menu: ((FileEntry) -> List<MenuAction>)? = if (place.isShared) null else { row ->
        remote.entryOf(row)?.let { e ->
            val pick = RemotePick(place.account, listOf(e))
            listOf(
                MenuAction(Icons.Edit, tr(R.string.common_rename)) { renaming = e },
                MenuAction(Icons.Copy, tr(R.string.common_copy)) { files.pick(pick, PasteMode.COPY) },
                MenuAction(Icons.Move, tr(R.string.files_move_to)) { files.move(pick) },
                MenuAction(Icons.Cut, tr(R.string.files_cut)) { files.pick(pick, PasteMode.MOVE) },
                MenuAction(Icons.Trash, tr(R.string.common_delete), danger = true) { deleting = listOf(e) })
        }.orEmpty()
    }
    val entries = files.entries
    val problem = files.problem
    Column(Modifier.fillMaxSize()) {
        if (!selecting) FilesTop(place.steps.last().name, files::back) {
            if (entries != null) IconAction(Icons.Search, stringResource(R.string.files_search_here)) { files.searchRemote("") }
            SortMenu(SORTS.map { SortChoice(it.label, it.up, it.down) { files.sort(it) } }, SORTS.indexOf(files.order.by), files.order.descending, listOf(
                SortSwitch(stringResource(R.string.files_folders_first), files.order.foldersFirst) { files.arrange(files.order.copy(foldersFirst = !files.order.foldersFirst)) },
                SortSwitch(stringResource(R.string.files_grid), files.grid, files::toggleGrid)), sorting)
            OverflowMenu(stringResource(R.string.common_more), buildList {
                if (entries != null) {
                    if (!place.isShared) {
                        add(MenuAction(Icons.Upload, stringResource(R.string.cloud_upload), run = upload))
                        add(MenuAction(Icons.NewFolder, stringResource(R.string.common_new_folder)) { creating = true })
                    }
                    if (entries.isNotEmpty() && !files.partial) add(MenuAction(Icons.Todo, stringResource(R.string.files_select_all)) { files.select(entries.map { it.path }) })
                }
                add(MenuAction(Icons.Sort, stringResource(R.string.common_sort)) { sorting.value = true })
                add(MenuAction(if (files.grid) Icons.List else Icons.Grid, stringResource(if (files.grid) R.string.files_show_list else R.string.settings_grid), run = files::toggleGrid))
                add(MenuAction(Icons.Restore, stringResource(R.string.cloud_refresh), run = files::reload))
                add(MenuAction(Icons.Settings, stringResource(R.string.cloud_edit)) { files.go(Place.Connect(place.account)) })
                add(settingsAction(model))
            })
        }
        PastePlaces(files)
        PathBar(files, place)
        remote.query?.let { text ->
            val focus = remember { FocusRequester() }
            SearchField(text, files::searchRemote, stringResource(R.string.files_search_name), Modifier.padding(horizontal = 16.dp, vertical = 4.dp).focusRequester(focus))
            LaunchedEffect(place) { if (text.isEmpty()) focus.requestFocus() }
        }
        val space = remote.space
        if (space != null && place.steps.size == 1 && problem == null) Text(space.total?.let { stringResource(R.string.files_space_used, sizeText(space.used), sizeText(it)) } ?: stringResource(R.string.cloud_space_used, sizeText(space.used)),
            Modifier.padding(horizontal = 16.dp, vertical = 4.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        if (files.partial) LinearProgressIndicator(Modifier.fillMaxWidth())
        when {
            problem != null -> Trouble(problem.toString(), files::retry, if (remote.refused) ({ files.go(Place.Connect(place.account)) }) else null)
            entries == null -> Loading()
            // una serie nuova per ogni cartella: uscendo, quello che si stava scaricando si ferma
            else -> CompositionLocalProvider(LocalThumbnailSource provides remember(place) { remote.previews(place) }) {
                FileCollection(files, entries, stringResource(if (remote.query.isNullOrBlank()) R.string.common_folder_empty else R.string.files_search_none), where = false, top = sharedCard(files, place, !selecting), menu = menu) { e ->
                    val id = if (e.folder) remote.entriesOf(setOf(e.path)).firstOrNull() else null
                    if (id != null) files.go(place.copy(steps = place.steps + Step(id.id, id.name))) else remote.open(model, place, e)
                }
            }
        }
    }
    if (creating) NameDialog(stringResource(R.string.common_new_folder), stringResource(R.string.common_name), stringResource(R.string.common_new_folder), stringResource(R.string.common_create), { creating = false }) { remote.newFolder(place, it) }
    renaming?.let { RenameDialog(files, it) { renaming = null } }
    deleting?.let { DeleteDialog(files, it) { deleting = null } }
}

/** «Drive condivisi», sopra quello che c'è nella radice; null se non ce ne sono. */
@Composable
private fun sharedCard(files: FilesViewModel, place: Place.Remote, enabled: Boolean): (@Composable () -> Unit)? {
    val names = files.cloud.shared
    if (names.isEmpty() || !files.cloud.query.isNullOrBlank()) return null
    val title = stringResource(R.string.cloud_shared_drives)
    return { SpecialFolderCard(Icons.People, title, names.joinToString(), Modifier, enabled) { files.go(place.copy(steps = place.steps + Step(RemoteStore.SHARED, title))) } }
}

/** L'ordine di arrivo sul telefono qui non c'è, e nemmeno la data di creazione. */
private val SORTS = SortBy.entries - SortBy.ADDED - SortBy.CREATED

/** La cartella non si apre: perché, e che cosa si può fare. */
@Composable
private fun Trouble(text: String, onRetry: () -> Unit, onEdit: (() -> Unit)?) =
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp), Arrangement.spacedBy(14.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Text(text, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        Button(onRetry) { Text(stringResource(R.string.common_retry)) }
        if (onEdit != null) TextButton(onEdit) { Text(stringResource(R.string.cloud_edit)) }
    }

/** Il percorso dentro un collegamento: ogni passo riporta lì. */
@Composable
internal fun PathBar(files: FilesViewModel, place: Place.Remote) {
    val scroll = rememberScrollState()
    LaunchedEffect(place, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Row(Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 8.dp).semantics { contentDescription = tr(R.string.common_path) }, verticalAlignment = Alignment.CenterVertically) {
        place.steps.forEachIndexed { i, step ->
            if (i > 0) Icon(Icons.Right, null, Modifier.size(16.dp), MaterialTheme.colorScheme.outline)
            val last = i == place.steps.lastIndex
            TextButton({ files.up(place.copy(steps = place.steps.take(i + 1))) }, enabled = !last, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text(step.name, color = if (last) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary, maxLines = 1)
            }
        }
    }
}

// ---------------------------------------------------------------- scelta

// le schermate di qui vogliono il lasciapassare, e dove c'è quello ci sono anche i collegamenti
private val FilesViewModel.cloud get() = checkNotNull(remote)

private fun FilesViewModel.remotePlace() = place as Place.Remote

@Composable
fun Reserved.RemoteSelectionBar(row: RowScope, files: FilesViewModel) = with(row) {
    var deleting by remember { mutableStateOf<List<RemoteEntry>?>(null) }
    BarButton(Icons.Copy, stringResource(R.string.common_copy)) { files.pick(files.cloud.pickOf(files.remotePlace(), files.selected), PasteMode.COPY) }
    BarButton(Icons.Move, stringResource(R.string.files_move)) { files.move(files.cloud.pickOf(files.remotePlace(), files.selected)) }
    BarButton(Icons.Trash, stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error) { deleting = files.cloud.entriesOf(files.selected) }
    deleting?.let { DeleteDialog(files, it) { deleting = null } }
}

@Composable
fun Reserved.RemoteSelectionMenu(files: FilesViewModel) {
    var renaming by remember { mutableStateOf<RemoteEntry?>(null) }
    val chosen = files.cloud.entriesOf(files.selected)
    OverflowMenu(stringResource(R.string.common_more), buildList {
        chosen.singleOrNull()?.let { one -> add(MenuAction(Icons.Edit, stringResource(R.string.common_rename)) { renaming = one }) }
        add(MenuAction(Icons.Cut, stringResource(R.string.files_cut)) { files.pick(files.cloud.pickOf(files.remotePlace(), files.selected), PasteMode.MOVE) })
    })
    renaming?.let { RenameDialog(files, it) { renaming = null } }
}

@Composable
private fun RenameDialog(files: FilesViewModel, e: RemoteEntry, onDismiss: () -> Unit) =
    NameDialog(stringResource(R.string.common_rename), stringResource(R.string.common_name), e.name, stringResource(R.string.common_rename), onDismiss, chosen = FileNames.split(e.name, e.folder).first.length) {
        files.select(emptyList())
        files.cloud.rename(files.remotePlace(), e, it)
    }

/** Qui si chiede sempre: dice che cosa va via, e se si può riavere. */
@Composable
private fun DeleteDialog(files: FilesViewModel, chosen: List<RemoteEntry>, onDismiss: () -> Unit) {
    val one = chosen.singleOrNull()
    val bin = RemoteFeature.TRASH in files.cloud.features
    val what = when {
        one == null -> pluralStringResource(R.plurals.cloud_delete_many_text, chosen.size, chosen.size)
        one.folder -> stringResource(R.string.cloud_delete_folder_text, one.name)
        else -> stringResource(R.string.cloud_delete_one_text, one.name)
    }
    ConfirmDialog(if (one == null) pluralStringResource(R.plurals.files_delete_many_title, chosen.size, chosen.size) else stringResource(if (one.folder) R.string.library_delete_folder_title else R.string.files_delete_one_title),
        what + "\n\n" + stringResource(if (bin) R.string.cloud_delete_to_trash else R.string.cloud_delete_forever), stringResource(if (bin) R.string.common_delete else R.string.files_delete_forever), danger = true, onDismiss) {
        val place = files.remotePlace()
        files.select(emptyList())
        files.cloud.delete(place, chosen)
    }
}
