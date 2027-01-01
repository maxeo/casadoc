package net.maxeo.casadoc.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.flow.first
import net.maxeo.casadoc.AppSettings
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.ReadyMaking
import net.maxeo.casadoc.DocumentSort
import net.maxeo.casadoc.PdfPlace
import net.maxeo.casadoc.R
import net.maxeo.casadoc.collage.Collage
import net.maxeo.casadoc.ShareOptions
import net.maxeo.casadoc.edit.NewFile
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.files.FileEntry
import net.maxeo.casadoc.files.byDate
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.clock
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.library.DocumentSummary
import net.maxeo.casadoc.library.LibraryFolder
import net.maxeo.casadoc.lock.LockScope
import net.maxeo.casadoc.ui.backup.BackupCard
import net.maxeo.casadoc.ui.collage.collageActions
import net.maxeo.casadoc.ui.ready.readyVideoActions
import net.maxeo.casadoc.ui.lock.unlockAction
import net.maxeo.casadoc.ui.edit.NewFileSheet
import net.maxeo.casadoc.ui.edit.baseName
import net.maxeo.casadoc.ui.edit.editActions
import net.maxeo.casadoc.ui.files.Thumbnail
import net.maxeo.casadoc.ui.files.rememberFilePicker
import net.maxeo.casadoc.ui.pdf.pdfMergeActions
import net.maxeo.casadoc.ui.files.convertActions

@Composable
fun LibraryScreen(model: AppViewModel, onTrash: () -> Unit, onSearchPhone: (String) -> Unit) {
    val openFile = rememberFilePicker(PickKind.FILES, multiple = false, onPicked = model::openPicked)
    val addFiles = rememberFilePicker(PickKind.FILES) { model.import(it, model.folder) }
    var creating by rememberSaveable { mutableStateOf(false) }
    val collage = rememberFilePicker(PickKind.PHOTOS, limit = Collage.MOST) { model.collage.start(it, NewPlace.Documents(model.folder)) }
    val video = rememberFilePicker(PickKind.MEDIA, limit = ReadyMaking.MOST) { model.ready.start(it) }
    var ask by remember { mutableStateOf<FolderAsk?>(null) }
    // il nome della registrazione, mentre Android chiede il microfono
    val microphone = rememberMicrophone(model) { model.create(NewFile.RECORDING, baseName(NewFile.RECORDING), reserved = it) }
    val raised = LocalRaised.current
    val documents = model.documents ?: return
    // un file può essere sparito, o un permesso scaduto, mentre si era altrove
    LifecycleResumeEffect(Unit) {
        model.refreshRecents()
        onPauseOrDispose { }
    }
    if (model.recentsOpen && !model.widgets.searching) return RecentScreen(model) { model.recentsOpen = false }
    val empty = documents.isEmpty() && model.folders.all.isEmpty()
    LaunchedEffect(empty) {
        raised.value = if (empty) 0.dp else 76.dp
        // senza documenti non c'è niente da cercare
        if (empty) model.widgets.searching = false
    }

    // le prime voci dei tre puntini: solo quello che non ha già un pulsante
    val starting = listOfNotNull(
        MenuAction(Icons.Open, stringResource(R.string.common_open_file), run = openFile),
        MenuAction(Icons.Document, stringResource(R.string.files_add_to_documents), run = addFiles),
        if (model.app.vault.state == null && model.folder == null) MenuAction(Icons.Safe, stringResource(R.string.vault_create), run = model.vault::start) else null,
    )

    if (empty) Box(Modifier.fillMaxSize()) {
        EmptyLibrary(model, openFile, { model.recentsOpen = true }) { creating = true }
        Row(Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 8.dp, end = 16.dp)) {
            IconAction(Icons.Templates, stringResource(R.string.library_templates)) { model.templates.start(NewPlace.Documents(null)) }
            SettingsButton(model)
            OverflowMenu(stringResource(R.string.common_more), starting.drop(1) + MenuAction(Icons.NewFolder, stringResource(R.string.common_new_folder)) { ask = FolderAsk.Create } +
                MenuAction(Icons.Trash, stringResource(R.string.common_trash), run = onTrash))
        }
    }
    else DocumentGrid(model, documents, starting, onTrash, onSearchPhone, { model.recentsOpen = true }, { ask = FolderAsk.Create }) { creating = true }

    if (ask != null) FolderDialogs(model, FolderAsk.Create, { ask = it }) { }

    if (creating) NewFileSheet(stringResource(R.string.library_new_document), NewFile.entries, { creating = false }, onCollage = collage, onReady = video) { kind, name ->
        if (kind == NewFile.RECORDING) microphone() else model.create(kind, name)
    }
}

@Composable
private fun VaultCard(model: AppViewModel, modifier: Modifier, enabled: Boolean) =
    SpecialFolderCard(Icons.Safe, stringResource(R.string.vault_title), stringResource(if (model.app.vault.open != null) R.string.vault_state_open else R.string.vault_state_closed), modifier, enabled, onOpen = model.vault::enter)

/** Riconta i modelli ogni volta che si torna qui, anche dalla loro schermata. */
@Composable
private fun CountTemplates(model: AppViewModel) {
    val opening = model.templates.place != null
    LifecycleResumeEffect(opening) {
        if (!opening) model.templates.recount()
        onPauseOrDispose { }
    }
}

@Composable
private fun EmptyLibrary(model: AppViewModel, openFile: () -> Unit, onRecents: () -> Unit, create: () -> Unit) {
    Column(
        // scorrendo non passa sotto le icone in alto
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 56.dp).verticalScroll(rememberScrollState()).padding(start = 28.dp, end = 28.dp, bottom = 28.dp),
        if (model.recents.isEmpty()) Arrangement.Center else Arrangement.Top, Alignment.CenterHorizontally,
    ) {
        if (model.recents.isNotEmpty()) RecentStrip(model, Modifier.padding(bottom = 28.dp), onRecents)
        // senza documenti fuori può averne dentro
        if (model.app.vault.state != null) VaultCard(model, Modifier.widthIn(max = 420.dp).padding(bottom = 20.dp), true)
        // sotto i recenti è più piccola, così i pulsanti si vedono senza scorrere
        Image(painterResource(R.drawable.empty_library), null, Modifier.size(if (model.recents.isEmpty()) 190.dp else 84.dp))
        Spacer(Modifier.height(20.dp))
        Text(stringResource(R.string.library_welcome), Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(10.dp))
        Text(stringResource(R.string.library_welcome_text),
            Modifier.widthIn(max = 420.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(30.dp))
        Column(Modifier.widthIn(max = 340.dp).fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
            Button(openFile, Modifier.fillMaxWidth().heightIn(min = 54.dp)) { ButtonContent(Icons.Open, stringResource(R.string.common_open_file)) }
            OutlinedButton(create, Modifier.fillMaxWidth().heightIn(min = 54.dp)) { ButtonContent(Icons.Add, stringResource(R.string.library_new_document)) }
        }
    }
}

@Composable
private fun ButtonContent(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) = Row(verticalAlignment = Alignment.CenterVertically) {
    Icon(icon, null, Modifier.size(22.dp))
    Spacer(Modifier.size(10.dp))
    Text(text, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun DocumentGrid(model: AppViewModel, documents: List<DocumentSummary>, starting: List<MenuAction>, onTrash: () -> Unit, onSearchPhone: (String) -> Unit, onRecents: () -> Unit, createFolder: () -> Unit, create: () -> Unit) {
    val found = model.found
    val tree = model.folders
    val here = tree[model.folder]
    // cercando si guarda in tutte le cartelle
    val shown = (if (found != null) documents.filter { it.id in found } else documents.filter { it.folder == here?.id })
        .let {
            val byTitle = compareBy<DocumentSummary, String>(String.CASE_INSENSITIVE_ORDER) { d -> d.title }
            // quelli di cui non si sa quando sono nati vanno in fondo, in tutti e due i versi
            if (model.sort == DocumentSort.CREATED) return@let it.sortedWith(byDate(model.descending, { d -> d.created }, byTitle))
            val by: Comparator<DocumentSummary> = when (model.sort) {
                DocumentSort.NAME -> byTitle
                DocumentSort.CHANGED, DocumentSort.CREATED -> compareBy { d -> d.changed }
                DocumentSort.DATE -> compareBy { d -> d.date.orEmpty() }
                DocumentSort.SIZE -> compareBy { d -> d.size }
                DocumentSort.LENGTH -> compareBy { d -> d.audioSeconds }
                DocumentSort.KIND -> compareBy(::typeName)
            }
            it.sortedWith(if (model.descending) by.reversed() else by)
        }
    val inside = if (found == null) tree.inside(here?.id) else emptyList()
    // la cartella «Modelli», prima delle altre; non conta fra le cartelle e non si sceglie
    val templates = templatesShown(here?.id, found != null, model.closed(null))
    if (templates) CountTemplates(model)
    // la Cassaforte sta prima di tutto; cercando non c'è, perché la ricerca non ci guarda dentro
    val vault = model.app.vault.state != null && here == null && found == null
    val recents = here == null && found == null && model.recents.isNotEmpty()
    // le voci prima dei documenti e delle cartelle, di qualunque tipo
    val above = 1 + (if (here == null && found == null && model.backups.card != null) 1 else 0) + if (recents) 1 else 0
    val special = (if (vault) 1 else 0) + if (templates) 1 else 0
    val grid = model.grid
    val top by remember(grid) { derivedStateOf { grid.firstVisibleItemIndex == 0 && grid.firstVisibleItemScrollOffset < 40 } }
    var sharing by remember { mutableStateOf<ShareRequest?>(null) }
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    // tenendo premuto un documento o una cartella si comincia a scegliere; tolto l'ultimo si smette
    var picked by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val chosen = shown.map { it.id }.filter { it in picked }.toSet()
    val chosenFolders = inside.filter { it.id in picked && !model.holdsClosed(it.id) }
    val count = chosen.size + chosenFolders.size
    val selecting = count > 0
    // una cartella con dentro qualcosa di bloccato non si sceglie: quello che la tocca intera toccherebbe anche quello
    val pickAll = { picked = inside.map { it.id }.filterNot(model::holdsClosed) + shown.map { it.id } }
    val toggle = { id: String -> picked = if (id in picked) picked - id else picked + id }
    var deletingChosen by rememberSaveable { mutableStateOf(false) }
    model.sharingHidden?.let { ids ->
        ConfirmDialog(stringResource(R.string.zones_share_title), stringResource(R.string.zones_document), stringResource(R.string.zones_share_anyway), danger = false, { model.sharingHidden = null }) { model.shareAll(ids, sure = true) }
    }
    var ask by remember { mutableStateOf<FolderAsk?>(null) }
    var informing by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var bundling by remember { mutableStateOf<BundleAsk?>(null) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val window = LocalWindowInfo.current
    // dal widget «Cerca»: la tastiera si apre solo quando la finestra è davanti
    if (model.widgets.searching) LaunchedEffect(Unit) {
        grid.scrollToItem(0)
        snapshotFlow { window.isWindowFocused }.first { it }
        withFrameNanos { }
        focus.requestFocus()
        keyboard?.show()
        model.widgets.searching = false
    }
    val save = LocalSave.current
    // un file si manda com'è: non c'è niente da scegliere
    fun share(d: DocumentSummary) {
        if (d.file != null) model.shareFiles(listOf(d.file)) else sharing = ShareRequest(d.id, save = false)
    }
    val hasVault = model.app.vault.state != null
    // [barred]: quelle che stanno già nella barra di scelta non si ripetono
    fun actionsOf(d: DocumentSummary, barred: Boolean = false) = buildList {
        if (d.canRename) add(MenuAction(Icons.Edit, tr(R.string.common_rename)) { renaming = d.id })
        if (d.file != null) addAll(editActions(model, model.editing.targetOf(d.id, d.file, FileTypes.of(d.file.name)?.kind ?: FileKind.OTHER), d.title))
        if (d.kind.isNotEmpty()) {
            if (!barred) add(MenuAction(Icons.Share, tr(R.string.common_share)) { share(d) })
            add(MenuAction(Icons.Save, tr(R.string.common_copy_to)) { if (d.file != null) save(d.id, ShareOptions.inner(d.file)) else sharing = ShareRequest(d.id, save = true) })
        }
        if (d.montage) add(MenuAction(Icons.Film, tr(R.string.photoedit_save_as)) { model.videoEditor.saveAs(d.id) })
        if (d.file != null) addAll(convertActions(model, listOf(d.file)) { picked = emptyList() })
        if (!barred) add(MenuAction(Icons.Move, tr(R.string.library_move_to_folder)) { ask = FolderAsk.Move(listOf(d.id)) })
        if (d.kind.isNotEmpty()) addAll(bundleActions(model, listOf(d.id), emptyList(), { picked = emptyList() }) { bundling = it })
        if (d.attachmentCount > 0) add(MenuAction(Icons.Open, tr(R.string.library_unpack)) { model.bundles.unpack(d.id) })
        add(MenuAction(Icons.Copy, tr(R.string.common_copy_path)) { copyPath(model, "${tree.path(d.folder)}/${d.title}") })
        add(MenuAction(Icons.Info, tr(R.string.common_info)) { informing = listOf(d.id) })
        if (hasVault) add(MenuAction(Icons.Lock, tr(R.string.vault_items_move_in)) { model.vaultItems.transfers.askMoveIn(setOf(d.id), emptyList()) })
        if (!barred) add(MenuAction(Icons.Trash, tr(R.string.common_delete), danger = true) { deleting = d.id })
    }
    fun actionsOf(f: LibraryFolder, barred: Boolean = false) = if (model.holdsClosed(f.id)) listOf(unlockAction(model)) else buildList {
        val own = folderActions(f) { ask = it }
        addAll(if (barred) own.take(1) else own)
        addAll(if (barred) size else size - 1, bundleActions(model, emptyList(), listOf(f.id), { picked = emptyList() }) { bundling = it } +
            listOfNotNull(MenuAction(Icons.Lock, tr(R.string.vault_items_move_in)) { model.vaultItems.transfers.askMoveIn(emptySet(), listOf(f.id)) }.takeIf { hasVault }) +
            MenuAction(Icons.Copy, tr(R.string.common_copy_path)) { copyPath(model, tree.path(f.id)) })
    }
    if (here != null) BackHandler { model.enter(here.parent) }
    LaunchedEffect(here?.id) { if (found == null) picked = picked.filter { id -> documents.any { it.id == id && it.folder == here?.id } || inside.any { it.id == id } } }
    if (model.query.isNotEmpty()) BackHandler { model.search("") }
    if (selecting) BackHandler { picked = emptyList() }
    // un documento appena cambiato va in cima: ci si torna a guardarlo
    LaunchedEffect(documents.firstOrNull()?.id) {
        val newest = documents.firstOrNull()?.id
        if (model.newest != null && model.newest != newest && model.query.isEmpty()) grid.scrollToItem(0)
        model.newest = newest
    }
    // arrivando da «Mostra nella cartella»: dopo quello sopra, che riporterebbe in cima
    val target = shown.indexOfFirst { it.id == model.revealing }
    LaunchedEffect(model.revealing, target >= 0) {
        val id = model.revealing
        if (target < 0 || id == null) return@LaunchedEffect
        model.newest = documents.firstOrNull()?.id
        val before = above + special + inside.size
        grid.scrollToItem(before + target, -grid.layoutInfo.viewportSize.height / 3)
        picked = listOf(id)
        model.revealing = null
    }

    Box(Modifier.fillMaxSize()) {
        Refreshable(model.refreshing, model::reload) { LazyVerticalGrid(
            GridCells.Adaptive(330.dp), Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).imePadding(), grid,
            PaddingValues(16.dp, 0.dp, 16.dp, WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 96.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.statusBarsPadding().padding(top = 8.dp, bottom = 4.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        if (here != null) IconAction(Icons.Back, stringResource(R.string.common_back)) { model.enter(here.parent) }
                        Text(here?.name ?: "CasaDoc", Modifier.weight(1f).padding(start = 4.dp).semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = if (here == null) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.headlineMedium)
                        IconAction(Icons.NewFolder, stringResource(R.string.common_new_folder), tint = MaterialTheme.colorScheme.primary, onClick = createFolder)
                        SortMenu(DocumentSort.entries.map { SortChoice(it.label, it.up, it.down) { model.sort(it) } }, model.sort.ordinal, model.descending)
                        if (here == null) SettingsButton(model)
                        OverflowMenu(stringResource(R.string.common_more), buildList {
                            addAll(starting)
                            if (shown.isNotEmpty() || inside.isNotEmpty()) add(MenuAction(Icons.Todo, stringResource(R.string.common_select_all), run = pickAll))
                            add(MenuAction(Icons.Copy, stringResource(R.string.common_copy_path)) { copyPath(model, tree.path(here?.id)) })
                            if (here != null) if (model.holdsClosed(here.id)) add(unlockAction(model)) else addAll(folderActions(here) { ask = it })
                            add(MenuAction(Icons.Trash, stringResource(R.string.common_trash), run = onTrash))
                            // dentro una cartella il pulsante non c'è
                            if (here != null) add(settingsAction(model))
                        })
                    }
                    if (here != null) Text(tree.path(here.id).replace("/", " › "), Modifier.padding(start = 4.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(8.dp))
                    SearchField(model.query, model::search, stringResource(R.string.library_search), Modifier.focusRequester(focus))
                    Spacer(Modifier.height(6.dp))
                }
            }
            if (here == null && found == null && model.backups.card != null) item("backup", { GridItemSpan(maxLineSpan) }) { LocalReserved.current?.BackupCard(model) }
            if (recents) item("recents", { GridItemSpan(maxLineSpan) }) {
                Column {
                    RecentStrip(model, Modifier, onRecents)
                    SectionTitle(stringResource(R.string.library_yours), Modifier.padding(start = 4.dp, top = 14.dp))
                }
            }
            if (vault) item("vault") { VaultCard(model, Modifier.animateItem(), !selecting) }
            if (templates) item("templates") {
                TemplatesCard(model.templates.count, Modifier.animateItem(), !selecting) { model.templates.start(NewPlace.Documents(null)) }
            }
            items(inside, { "folder:${it.id}" }) { f ->
                FolderCard(f, documents.count { it.folder == f.id }, tree.inside(f.id).size, Modifier.animateItem(), if (selecting) f.id in picked else null, { model.enter(f.id) }, { if (!model.holdsClosed(f.id)) toggle(f.id) }, actionsOf(f),
                    model.lock.scope == LockScope.FOLDERS && f.id in model.lock.folders, model.closed(f.id))
            }
            items(shown, { it.id }) { d ->
                DocumentCard(d, tree.path(d.folder).takeIf { found != null && d.folder != null }, model.sort == DocumentSort.CREATED, Modifier.animateItem(), if (selecting) d.id in chosen else null, { if (d.file == null) model.show(d.id) else model.openEntry(d.id, shown) }, { toggle(d.id) }, actionsOf(d))
            }
            if (shown.isEmpty() && found == null && inside.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                Text(if (here != null) stringResource(R.string.common_folder_empty) else stringResource(R.string.library_no_documents), Modifier.fillMaxWidth().padding(vertical = 60.dp), MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            }
            if (shown.isEmpty() && found != null) item(span = { GridItemSpan(maxLineSpan) }) {
                NothingFound(stringResource(R.string.library_no_results, model.query.trim()), stringResource(R.string.files_search_phone_too)) { onSearchPhone(model.query) }
            }
            if (shown.isNotEmpty() && found != null && !selecting) item("elsewhere", { GridItemSpan(maxLineSpan) }) {
                SearchElsewhere(stringResource(R.string.files_search_phone_too), model.query) { onSearchPhone(model.query) }
            }
        } }
        val marks = remember(shown, model.sort) { ScrollMarks() }
        val folders = stringResource(R.string.files_folders)
        FastScroller(grid, Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 8.dp, bottom = 88.dp), above) { i ->
            val before = inside.size + special
            if (i < before) ScrollMark(folders, null) else shown.getOrNull(i - before)?.let { d ->
                when (model.sort) {
                    DocumentSort.NAME -> marks.name(d.title)
                    DocumentSort.CHANGED -> marks.date(d.changed)
                    DocumentSort.CREATED -> marks.date(d.created ?: 0)
                    DocumentSort.DATE -> marks.date(d.date)
                    DocumentSort.SIZE -> marks.size(d.size)
                    DocumentSort.LENGTH -> ScrollMark(Formats.duration(d.audioSeconds.toLong()), null)
                    DocumentSort.KIND -> marks.plain(typeName(d))
                }
            }
        }
        if (selecting) SelectionBar(count, shown.size + inside.size, { picked = emptyList() }, pickAll) {
            // di una cartella si condividono i documenti che ha
            val shared = chosen + model.documentsIn(chosenFolders.map { it.id }.toSet())
            val share: () -> Unit = { documents.singleOrNull { shared.size == 1 && it.id in shared }?.let(::share) ?: model.shareAll(shared) }
            val move = { ask = FolderAsk.Move(chosen.toList(), chosenFolders) }
            if (shared.isNotEmpty()) IconAction(Icons.Share, stringResource(R.string.common_share), onClick = share)
            IconAction(Icons.Move, stringResource(R.string.library_move_to_folder), onClick = move)
            IconAction(Icons.Trash, stringResource(R.string.common_delete), tint = MaterialTheme.colorScheme.error) { deletingChosen = true }
            OverflowMenu(stringResource(R.string.common_more), when {
                count == 1 && chosen.isNotEmpty() -> actionsOf(documents.first { it.id in chosen }, barred = true)
                count == 1 -> actionsOf(chosenFolders.first(), barred = true)
                else -> listOfNotNull(
                    *pdfMergeActions(model, shown.filter { it.id in chosen }.map { it.file } + chosenFolders.map { null }, PdfPlace.Folder(NewPlace.Documents(model.folder))) { picked = emptyList() }.toTypedArray(),
                    *convertActions(model, chosen.map { id -> documents.first { it.id == id }.file }.takeIf { chosenFolders.isEmpty() && null !in it }.orEmpty().filterNotNull()) { picked = emptyList() }.toTypedArray(),
                    *collageActions(model, chosen.map { id -> documents.first { it.id == id }.file }.takeIf { chosenFolders.isEmpty() && null !in it }.orEmpty().filterNotNull()) { picked = emptyList() }.toTypedArray(),
                    *readyVideoActions(model, chosen.map { id -> documents.first { it.id == id }.file }.takeIf { chosenFolders.isEmpty() && null !in it }.orEmpty().filterNotNull()) { picked = emptyList() }.toTypedArray(),
                    *bundleActions(model, chosen.toList(), chosenFolders.map { it.id }, { picked = emptyList() }) { bundling = it }.toTypedArray(),
                    MenuAction(Icons.Lock, stringResource(R.string.vault_items_move_in)) {
                        model.vaultItems.transfers.askMoveIn(chosen, chosenFolders.map { it.id })
                        picked = emptyList()
                    }.takeIf { hasVault },
                    if (chosenFolders.isEmpty()) MenuAction(Icons.Info, stringResource(R.string.common_info)) { informing = chosen.toList() } else null,
                )
            })
        } else ExtendedFloatingActionButton(
            onClick = create, modifier = Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp), expanded = top,
            icon = { Icon(Icons.Add, stringResource(R.string.library_new_document), Modifier.size(24.dp)) },
            text = { Text(stringResource(R.string.library_new), style = MaterialTheme.typography.titleMedium) },
            containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
        )
    }

    documents.filter { it.id in informing }.takeIf { it.isNotEmpty() }?.let { DocumentInfoSheet(model, it) { informing = emptyList() } }
    // richiuso il blocco con una finestra aperta, quella di un documento protetto non resta
    fun visible(ids: List<String>, inside: List<String> = emptyList()) = ids.all { id -> documents.any { it.id == id } } && inside.none(model::holdsClosed)
    ask?.takeIf { it !is FolderAsk.Move || visible(it.documents, it.folders.map { f -> f.id }) }?.let { FolderDialogs(model, it, { a -> ask = a }) { picked = emptyList() } }
    sharing?.takeIf { visible(listOf(it.document)) }?.let { ShareSheet(model, it) { sharing = null } }
    documents.firstOrNull { it.id == renaming }?.let { d -> RenameDocumentDialog(model, d) { renaming = null } }
    bundling?.takeIf { visible(it.documents, it.folders) }?.let { BundleDialog(model, it, { bundling = null }) { picked = emptyList() } }
    if (deletingChosen && selecting) {
        val dismiss = { deletingChosen = false }
        val confirm = {
            model.deleteAll(chosen, chosenFolders)
            picked = emptyList()
        }
        if (chosenFolders.isEmpty()) TrashDocumentsDialog(model, chosen.size, documents.first { it.id in chosen }.title, dismiss, confirm)
        else TrashFoldersDialog(model, chosenFolders, chosen, dismiss, confirm)
    }
    documents.firstOrNull { it.id == deleting }?.let { d -> TrashDocumentsDialog(model, 1, d.title, { deleting = null }) { model.delete(d.id, d.title) } }
}

/** La conferma prima di mandare qualcosa nel cestino; chi nelle impostazioni l'ha tolta non la vede. */
@Composable
fun TrashDialog(settings: AppSettings, title: String, text: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    if (!settings.confirmTrash) return LaunchedEffect(Unit) {
        onDismiss()
        onConfirm()
    }
    ConfirmDialog(title, text, stringResource(R.string.common_delete), danger = true, onDismiss, onConfirm)
}

@Composable
fun TrashDocumentsDialog(model: AppViewModel, count: Int, title: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val settings = model.app.settings
    TrashDialog(settings, pluralStringResource(R.plurals.library_delete_title, count, count),
        if (count == 1) pluralStringResource(R.plurals.library_delete_one, settings.keepTrash, settings.keepTrash, title)
        else pluralStringResource(R.plurals.library_delete_many, settings.keepTrash, settings.keepTrash), onDismiss, onConfirm)
}

@Composable
fun SearchField(query: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier) {
    val focus = LocalFocusManager.current
    TextField(
        query, onChange, modifier.fillMaxWidth(), singleLine = true, shape = CircleShape,
        placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(Icons.Search, null, Modifier.size(22.dp)) },
        trailingIcon = { if (query.isNotEmpty()) IconAction(Icons.Close, stringResource(R.string.common_clear_search)) { onChange("") } },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = androidx.compose.foundation.text.KeyboardActions { focus.clearFocus() },
        colors = TextFieldDefaults.colors(
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
    )
}

@Composable
private fun DocumentCard(d: DocumentSummary, where: String?, byCreation: Boolean, modifier: Modifier, selected: Boolean?, onOpen: () -> Unit, onSelect: () -> Unit, actions: List<MenuAction>) {
    val (container, content) = kindColors(d.kind)
    SelectablePanel(modifier.fillMaxWidth(), selected, onOpen, onSelect) {
        Row(Modifier.padding(start = 14.dp, top = 14.dp, bottom = 14.dp, end = 2.dp)) {
            if (selected == true) IconTile(Icons.Check, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary)
            else if (d.file != null) Thumbnail(FileEntry(d.file, false, d.size, d.changed), Modifier.size(44.dp), 24.dp)
            else {
                val picture = d.cover?.let { rememberPicture(it, 160).value?.bitmap }
                if (picture != null) Image(picture, null, Modifier.size(44.dp).clip(MaterialTheme.shapes.small), contentScale = ContentScale.Crop)
                else IconTile(kindIcon(d.kind), container, content)
            }
            Column(Modifier.weight(1f).padding(start = 14.dp), Arrangement.spacedBy(3.dp)) {
                Text(d.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(typeName(d), d.date?.let(::shortDate), d.size.takeIf { it > 0 || d.file != null }?.let(::sizeText)).joinToString(" · "), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (where != null) Text(where, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (d.preview.isNotEmpty()) Text(d.preview, Modifier.padding(top = 3.dp), MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                FlowRow(Modifier.padding(top = 5.dp), Arrangement.spacedBy(14.dp), Arrangement.spacedBy(4.dp)) {
                    if (d.audioCount > 0) Small(Icons.Mic, if (d.audioSeconds > 0) clock(d.audioSeconds) else "${d.audioCount}",
                        pluralStringResource(R.plurals.common_recordings_count, d.audioCount, d.audioCount) + if (d.audioSeconds > 0) ", ${clock(d.audioSeconds)}" else "")
                    if (d.attachmentCount > 0) Small(Icons.Clip, "${d.attachmentCount}", pluralStringResource(R.plurals.common_attachments_count, d.attachmentCount, d.attachmentCount))
                    // la data dell'ordine scelto; una creazione che non si sa non si sostituisce con la modifica
                    val moment = if (byCreation) d.created?.let { stringResource(R.string.library_created_when, relativeDay(it)) }
                        else stringResource(if (d.touched) R.string.library_edited_when else R.string.library_added_when, relativeDay(d.changed))
                    if (moment != null) Text(moment, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (selected == null) OverflowMenu(stringResource(R.string.common_more_for, d.title), actions) else Spacer(Modifier.size(12.dp))
        }
    }
}

@Composable
fun Small(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, description: String) =
    Row(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        Icon(icon, description, Modifier.size(15.dp), MaterialTheme.colorScheme.primary)
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
