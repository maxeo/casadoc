package net.maxeo.casadoc.ui

import net.maxeo.casadoc.audio.sound
import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import net.maxeo.casadoc.ui.window.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.DocumentSession
import net.maxeo.casadoc.OpenDocument
import net.maxeo.casadoc.PdfPlace
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ShareOption
import net.maxeo.casadoc.ShareOptions
import net.maxeo.casadoc.audio.AudioPlayer
import net.maxeo.casadoc.audio.PlayerState
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.ManifestItem
import net.maxeo.casadoc.format.Markdown.Block
import net.maxeo.casadoc.format.clock
import net.maxeo.casadoc.format.longDay
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.library.Document
import net.maxeo.casadoc.library.trashItem
import net.maxeo.casadoc.library.Library.Collection
import net.maxeo.casadoc.edit.PagesGoal
import net.maxeo.casadoc.edit.TextMode
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.ui.edit.CodeSwitch
import net.maxeo.casadoc.ui.edit.TextBar
import net.maxeo.casadoc.ui.edit.TextEditor
import net.maxeo.casadoc.ui.edit.addPagesAction
import net.maxeo.casadoc.ui.edit.editActions
import net.maxeo.casadoc.ui.retouch.retouchActions
import net.maxeo.casadoc.ui.files.rememberFilePicker
import net.maxeo.casadoc.ui.pdf.pdfToolActions
import net.maxeo.casadoc.ui.guides.howTo
import net.maxeo.casadoc.ui.studio.VideoDocumentScreen

@Composable
fun DocumentScreen(model: AppViewModel, session: DocumentSession) {
    val open = session.open
    if (open == null) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(24.dp), Alignment.Center) {
            val problem = session.problem
            if (problem != null) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Icon(Icons.Warning, null, Modifier.size(48.dp), MaterialTheme.colorScheme.tertiary)
                Text(problem.toString(), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                Button(model::closeDocument) { Text(stringResource(R.string.document_back)) }
            }
        }
        return
    }
    if (open.document.visit != null) VisitScreen(model, session, open.document)
    else if (open.document.video != null) VideoDocumentScreen(model, open.document, open.document.video)
    else NotesScreen(model, session, open)
}

/** La testata: indietro, titolo quando quello grande non si vede, azioni. */
@Composable
fun TopBar(title: String, showTitle: Boolean, onBack: () -> Unit, modifier: Modifier = Modifier, actions: @Composable () -> Unit) {
    Row(modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)).heightIn(min = 60.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconAction(Icons.Back, stringResource(R.string.document_back), onClick = onBack)
        Box(Modifier.weight(1f).padding(horizontal = 4.dp)) {
            androidx.compose.animation.AnimatedVisibility(showTitle, enter = fadeIn(), exit = fadeOut()) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        actions()
    }
}

/** Le voci del menu di ogni documento aperto, con le loro finestre. */
@Composable
fun DocumentActions(model: AppViewModel, d: Document) {
    var sharing by remember { mutableStateOf<ShareRequest?>(null) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    var informing by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    IconAction(Icons.Share, stringResource(R.string.common_share)) { sharing = ShareRequest(d.id, save = false) }
    OverflowMenu(stringResource(R.string.common_more), buildList {
        add(MenuAction(Icons.Save, stringResource(R.string.common_copy_to)) { sharing = ShareRequest(d.id, save = true) })
        if (d.video?.clips?.isNotEmpty() == true) add(MenuAction(Icons.Film, stringResource(R.string.photoedit_save_as)) { model.videoEditor.saveAs(d.id) })
        if (d.canRename) add(MenuAction(Icons.Edit, stringResource(R.string.common_rename)) { renaming = true })
        if (d.manifest.attachments.isNotEmpty()) add(MenuAction(Icons.Open, stringResource(R.string.library_unpack)) { model.bundles.unpack(d.id) })
        add(MenuAction(Icons.Info, stringResource(R.string.common_info)) { informing = true })
        howTo(model, "note")?.let(::add)
        add(MenuAction(Icons.Trash, stringResource(R.string.common_delete), danger = true) { deleting = true })
    })
    sharing?.let { ShareSheet(model, it) { sharing = null } }
    if (informing) model.documents?.firstOrNull { it.id == d.id }?.let { DocumentInfoSheet(model, listOf(it)) { informing = false } }
    if (renaming) NameDialog(stringResource(R.string.common_rename), stringResource(R.string.common_title), d.manifest.title, stringResource(R.string.common_rename), { renaming = false }) { model.rename(d.id, it) }
    if (deleting) TrashDocumentsDialog(model, 1, d.manifest.title, { deleting = false }) { model.delete(d.id, d.manifest.title) }
}

private val CONTENT_WIDTH = 760.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NotesScreen(model: AppViewModel, session: DocumentSession, open: OpenDocument) {
    val d = open.document
    val editor = session.editor
    val recordings = model.app.recordings
    val recording by recordings.state.collectAsState()
    val list = rememberLazyListState()
    val scrolled by remember { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 90 } }
    var viewing by rememberSaveable { mutableStateOf<String?>(null) }
    // la cartella degli allegati che si guarda
    var inside by rememberSaveable { mutableStateOf("") }
    val raised = LocalRaised.current
    val density = LocalDensity.current
    // di traverso, con la tastiera aperta, resta posto solo per quello che si scrive
    val tight = editor != null && LocalConfiguration.current.screenHeightDp < 480 && WindowInsets.isImeVisible
    DisposableEffect(Unit) { onDispose { raised.value = 0.dp } }
    // da un foglio nuovo rimasto bianco si esce e basta: non c'è un documento da vedere
    val leave = { if (session.blank) model.closeDocument() else session.finishEditing() }
    if (editor != null) BackHandler { if (editor.state.searching) editor.page?.run("search") else leave() }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).imePadding()) {
            if (editor == null) TopBar(d.manifest.title, scrolled, model::closeDocument) { DocumentActions(model, d) }
            else if (tight) Spacer(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)))
            else TopBar(d.manifest.title, session.title == null, leave) {
                // coi caratteri grandi su uno schermo stretto si accorcia la scritta, non il pulsante
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(when (session.saving) {
                        DocumentSession.Saving.SAVED -> stringResource(R.string.document_saved)
                        DocumentSession.Saving.PENDING -> stringResource(R.string.document_saving)
                        DocumentSession.Saving.FAILED -> stringResource(R.string.document_not_saved)
                    }, Modifier.weight(1f, fill = false).padding(horizontal = 8.dp), if (session.saving == DocumentSession.Saving.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (editor.canLive) CodeSwitch(editor.mode == TextMode.CODE) { editor.show(if (editor.mode == TextMode.CODE) TextMode.LIVE else TextMode.CODE) }
                    Button(session::finishEditing, Modifier.padding(end = 8.dp).heightIn(min = 48.dp)) { Text(stringResource(R.string.common_done)) }
                }
            }
            session.title?.takeIf { editor != null && !tight }?.let { TitleField(it, session::title) }
            Box(Modifier.weight(1f)) {
                if (editor != null) TextEditor(editor, stringResource(R.string.document_text_field), model.app.settings.wrapCode, focus = true, images = d.file("images")) else NotesContent(model, session, open, list, inside, { inside = it }) { viewing = it }
            }
            val here = recording?.takeIf { it.document == d.id }
            if (d.canEdit || here != null) Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Column(Modifier.widthIn(max = CONTENT_WIDTH).onSizeChanged { raised.value = with(density) { it.height.toDp() } }) {
                        if (here != null) RecorderBar(recordings, here, Modifier.padding(10.dp))
                        if (editor != null) { if (!tight) TextBar(editor, model.app.settings) } else if (d.canEdit) NotesBar(model, session, d, recording != null)
                    }
                    Spacer(Modifier.navigationBarsPadding())
                }
            }
        }
        val shown = viewing
        // si sfogliano quelli della stessa cartella
        val around = d.manifest.attachments.firstOrNull { it.id == shown }?.folder
        val media = d.manifest.attachments.filter { open.attachments[it.id]?.media == true && it.folder == around }
        val pdf = d.manifest.attachments.firstOrNull { it.id == shown && open.attachments[it.id] == FileKind.PDF }
        val other = d.manifest.attachments.firstOrNull { it.id == shown && (open.attachments[it.id] ?: FileKind.OTHER) !in setOf(FileKind.PDF, FileKind.OTHER) && it !in media }
        val save = LocalSave.current
        // non quello arrivato da un'altra app: sta sopra il documento, e deve restarci anche se la schermata si ricrea
        LaunchedEffect(shown) { if (shown == null) model.inner.removeAll { !it.fromOutside } }
        LaunchedEffect(model.pendingView, d) {
            val wanted = model.pendingView
            if (d.manifest.attachments.any { it.id == wanted }) {
                viewing = wanted
                model.pendingView = null
            }
        }
        if (pdf != null) key(pdf.id) {
            val option = ShareOptions.attachment(d, pdf)
            PdfViewer(model.locks, pdf, d.file(pdf.file).content(), fileActions(model, session, d, pdf, option, LocalSave.current), { model.share(option) }, model::say, d.canEdit,
                model.pdfEdit?.takeIf { it.item == pdf.id }, { model.pdfEdit = it }, { model.saveEdit(d, pdf, d.file(pdf.file), it) },
                model.pdfFill?.takeIf { it.item == pdf.id }, { model.pdfFill = it }, { model.saveFill(d, pdf, d.file(pdf.file), it) }, { viewing = null }, model.copiedSignature)
        } else if (other != null) key(other.id) {
            val option = ShareOptions.attachment(d, other)
            FileViewer(model, other, d.file(other.file), open.attachments.getValue(other.id), fileActions(model, session, d, other, option, LocalSave.current), { model.share(option) }) { viewing = null }
        } else if (shown != null) {
            if (media.none { it.id == shown }) viewing = null
            // la copia ritoccata si apre al posto dell'originale
            else key(shown) { MediaViewer(media, open.attachments, shown, { d.file(it.file).content() }, { attachmentActions(model, session, d, it, save) }, model::say) { viewing = null } }
        }
        for (x in model.inner) key(x.option.id) {
            FileViewer(model, x.item, x.file, x.kind, buildList {
                if (d.canEdit && session.editor == null) add(MenuAction(Icons.Clip, stringResource(R.string.document_add_to_attachments)) { model.attachInner(d.id, x) })
                add(MenuAction(Icons.Save, stringResource(R.string.common_copy_to)) { save(d.id, x.option) })
                if (ShareOptions.canOpen(x.item)) add(MenuAction(Icons.Open, stringResource(R.string.common_open_with_other_app)) { model.openWithOtherApp(x.option) })
            }, { model.share(x.option) }) { model.closeViewer(x) }
        }
        ItemDialogs(session)
    }
}

/** Il titolo di una nota nuova, in cima al foglio; lasciato vuoto vale quello con la data. */
@Composable
private fun TitleField(title: String, onChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    TextField(title, { onChange(it.replace('\n', ' ').take(CasadocFormat.MAX_TITLE)) }, Modifier.fillMaxWidth(), singleLine = true, textStyle = MaterialTheme.typography.titleLarge,
        placeholder = { Text(stringResource(R.string.edit_title_optional), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions { focus.clearFocus() },
        colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent, unfocusedIndicatorColor = MaterialTheme.colorScheme.outlineVariant))
}

// ---------------------------------------------------------------- barra delle azioni

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NotesBar(model: AppViewModel, session: DocumentSession, d: Document, recording: Boolean) {
    var adding by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val files = rememberFilePicker(PickKind.FILES) { model.attach(d.id, it, photos = false) }
    val photos = rememberFilePicker(PickKind.MEDIA, limit = 30) { model.attach(d.id, it, photos = true) }
    val record = rememberMicrophone(model) { model.record(it, d.id) }
    fun attempt(block: () -> Unit) = try {
        block()
    } catch (e: ActivityNotFoundException) {
        model.say(UiText(R.string.document_no_app))
    }

    Row(Modifier.fillMaxWidth()) {
        BarButton(Icons.Mic, stringResource(R.string.document_record), !recording, onClick = record)
        BarButton(Icons.Clip, stringResource(R.string.common_add)) { adding = true }
        BarButton(Icons.Edit, stringResource(R.string.common_edit)) { session.edit() }
    }
    if (picking) LibraryPicker(model, { picking = false }) { model.bundles.attach(d.id, it) }
    if (adding) ModalBottomSheet({ adding = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text(stringResource(R.string.document_add_title), Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            SheetRow(Icons.Scan, stringResource(R.string.pages_new), stringResource(R.string.pages_new_detail)) {
                adding = false
                model.photoPdf.start(PagesGoal.Attach(d.id))
            }
            SheetRow(Icons.Photo, stringResource(R.string.document_take_photo), stringResource(R.string.document_take_photo_detail)) {
                adding = false
                model.camera.attach(d.id)
            }
            SheetRow(Icons.Gallery, stringResource(R.string.document_photos_videos), stringResource(R.string.document_photos_videos_detail)) {
                adding = false
                attempt(photos)
            }
            SheetRow(Icons.Document, stringResource(R.string.library_from_documents), stringResource(R.string.document_from_documents_detail)) {
                adding = false
                picking = true
            }
            SheetRow(Icons.File, stringResource(R.string.common_file), stringResource(R.string.document_file_detail)) {
                adding = false
                attempt(files)
            }
        }
    }
}

// ---------------------------------------------------------------- contenuto

@Composable
private fun NotesContent(model: AppViewModel, session: DocumentSession, open: OpenDocument, list: androidx.compose.foundation.lazy.LazyListState,
                         inside: String, onEnter: (String) -> Unit, onView: (String) -> Unit) {
    val d = open.document
    val m = d.manifest
    val blocks = remember(d.text) {
        val all = displayBlocks(d.text.orEmpty())
        // un titolo uguale a quello del documento sarebbe scritto due volte
        if ((all.firstOrNull() as? Block.Heading)?.text == m.title) all.drop(1) else all
    }
    val scope = rememberCoroutineScope()
    val folders = remember(m, inside) { foldersIn(m.attachments, inside) }
    val here = m.attachments.filter { it.folder.orEmpty() == inside }
    val media = here.filter { open.attachments[it.id]?.media == true }
    val files = here - media.toSet()
    val up = { onEnter(inside.substringBeforeLast('/', "")) }
    if (inside.isNotEmpty()) BackHandler(onBack = up)
    // tolto l'ultimo allegato la cartella non c'è più
    LaunchedEffect(m, inside) { if (inside.isNotEmpty() && here.isEmpty() && folders.isEmpty()) up() }
    // quello che si aggiunge arriva in cima, fuori dalle cartelle: lo si va a vedere
    val known = remember(d.id) { m.attachments.mapTo(HashSet()) { it.id } }
    LaunchedEffect(m) { if (m.attachments.count { known.add(it.id) && it.folder == null } > 0) onEnter("") }
    val player by model.sound.player.state.collectAsState()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = (minOf(maxWidth, CONTENT_WIDTH) / 116.dp).toInt().coerceIn(2, 6)
        val rows = media.chunked(columns)
        val row = Modifier.widthIn(max = CONTENT_WIDTH).fillMaxWidth().padding(horizontal = 20.dp)
        // 1 testata, avviso, testo (o il suo segnaposto), poi le sezioni
        val banner = readOnlyReason(d)
        val textRows = if (blocks.isEmpty()) 1 else blocks.size
        val audioAt = 1 + (if (banner != null) 1 else 0) + textRows
        val filesAt = audioAt + if (m.audio.isEmpty()) 0 else 1 + m.audio.size
        LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(bottom = if (d.canEdit) 36.dp else 72.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            item {
                Column(row.padding(bottom = 16.dp), Arrangement.spacedBy(6.dp)) {
                    Text(m.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
                    Text(listOfNotNull(kindName(m.kind), m.date?.let(::longDay), m.modified?.let(::shortInstant)?.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.document_modified_when, it) }).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (m.audio.isNotEmpty() || m.attachments.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (m.audio.isNotEmpty()) SectionChip(Icons.Mic, pluralStringResource(R.plurals.common_recordings_count, m.audio.size, m.audio.size)) { scope.launch { list.animateScrollToItem(audioAt) } }
                        if (m.attachments.isNotEmpty()) SectionChip(Icons.Clip, pluralStringResource(R.plurals.common_attachments_count, m.attachments.size, m.attachments.size)) { scope.launch { list.animateScrollToItem(filesAt) } }
                    }
                }
            }
            if (banner != null) item { Banner(Icons.Lock, banner, row.padding(bottom = 16.dp)) }
            if (blocks.isEmpty()) item { EmptyText(d, open, row) { session.edit() } }
            else markdown(d, blocks, row, if (d.canEdit) { b, done -> session.setCheckbox(b.index, b.text, done) } else null)

            if (m.audio.isNotEmpty()) {
                item { SectionTitle(stringResource(R.string.common_recordings), row.padding(top = 32.dp, bottom = 10.dp), "${m.audio.size}") }
                items(m.audio, { "audio-${it.id}" }) { a -> RecordingCard(model, d, a, player, Modifier.then(row).padding(bottom = 10.dp).animateItem()) }
            }
            if (m.attachments.isNotEmpty()) item { SectionTitle(stringResource(R.string.common_attachments), row.padding(top = 32.dp, bottom = 10.dp), "${m.attachments.size}") }
            if (inside.isNotEmpty()) item("inside") { InnerFolderTop(inside, row.padding(bottom = 8.dp), up) }
            items(folders, { "folder-${it.path}" }) { f ->
                InnerFolderRow(f.name, pluralStringResource(R.plurals.common_attachments_count, f.count, f.count) + " · " + sizeText(f.size), row.padding(bottom = 8.dp)) { onEnter(f.path) }
            }
            items(rows, { r -> "media-${r.first().id}" }) { r ->
                Row(row.padding(bottom = 8.dp), Arrangement.spacedBy(8.dp)) {
                    for (a in r) MediaTile(d, a, open.attachments[a.id] == FileKind.VIDEO, Modifier.weight(1f)) { onView(a.id) }
                    repeat(columns - r.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            items(files, { "file-${it.id}" }) { a -> FileRow(model, session, d, a, Modifier.then(row).padding(bottom = 8.dp).animateItem(), if ((open.attachments[a.id] ?: FileKind.OTHER) != FileKind.OTHER) ({ onView(a.id) }) else null) }
        }
    }
}

private fun readOnlyReason(d: Document): String? = when {
    d.manifest.unknownFeatures.isNotEmpty() -> tr(R.string.document_unknown_features, d.manifest.unknownFeatures.joinToString())
    d.manifest.kind == CasadocFormat.KIND_VIDEO -> tr(R.string.videodoc_broken)
    d.manifest.kind != CasadocFormat.KIND_NOTES ->
        tr(if (d.text != null) R.string.document_unknown_kind_text else R.string.document_unknown_kind_files, d.manifest.kind)
    else -> null
}

@Composable
private fun SectionChip(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, onClick: () -> Unit) =
    AssistChip(onClick, { Text(text) }, Modifier.heightIn(min = 48.dp), leadingIcon = { Icon(icon, null, Modifier.size(18.dp), MaterialTheme.colorScheme.primary) }, shape = CircleShape)

@Composable
private fun EmptyText(d: Document, open: OpenDocument, modifier: Modifier, onEdit: () -> Unit) {
    if (open.files.isNotEmpty()) Column(modifier) {
        SectionTitle(stringResource(R.string.common_files), Modifier.padding(bottom = 8.dp), "${open.files.size}")
        for ((name, size) in open.files.take(500)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Icon(Icons.File, null, Modifier.size(20.dp), MaterialTheme.colorScheme.primary)
                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Text(sizeText(size), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    } else Panel(modifier, if (d.canEdit) onEdit else null) {
        Row(Modifier.padding(18.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Icon(Icons.Edit, null, Modifier.size(24.dp), MaterialTheme.colorScheme.primary)
            Text(if (d.canEdit) stringResource(R.string.document_no_text_yet) else stringResource(R.string.document_no_text), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---------------------------------------------------------------- registrazioni e allegati

/** Quale voce si sta rinominando o eliminando. */
private class ItemDialog(val list: Collection, val item: ManifestItem, val rename: Boolean)

private val itemDialog = mutableStateOf<ItemDialog?>(null)

@Composable
private fun ItemDialogs(session: DocumentSession) {
    val x = itemDialog.value ?: return
    val app = LocalContext.current.applicationContext as net.maxeo.casadoc.CasadocApp
    val player = LocalContext.current.sound().player
    DisposableEffect(session) { onDispose { itemDialog.value = null } }
    if (x.rename) NameDialog(stringResource(R.string.common_rename), stringResource(R.string.common_name), x.item.title, stringResource(R.string.common_rename), { itemDialog.value = null }) { name ->
        session.change { app.library.renameItem(session.id, x.list, x.item.id, name) }
    } else TrashDialog(app.settings, if (x.list == Collection.AUDIO) stringResource(R.string.document_delete_recording) else stringResource(R.string.document_delete_attachment),
        pluralStringResource(R.plurals.library_delete_one, app.settings.keepTrash, app.settings.keepTrash, x.item.title), { itemDialog.value = null }) {
        if (player.state.value.key == audioKey(session.id, x.item)) player.stop()
        session.change(UiText(R.string.library_named_in_trash, x.item.title.take(40))) { app.library.trashItem(session.id, x.list, x.item.id) }
    }
}

private fun audioKey(document: String, a: ManifestItem) = "$document/${a.file}"

private fun itemActions(model: AppViewModel, d: Document, list: Collection, a: ManifestItem, option: ShareOption, save: (String, ShareOption) -> Unit) = buildList {
    add(MenuAction(Icons.Share, tr(R.string.common_share)) { model.share(option) })
    add(MenuAction(Icons.Save, tr(R.string.common_copy_to)) { save(d.id, option) })
    if (list == Collection.ATTACHMENTS) add(MenuAction(Icons.Document, tr(R.string.library_copy_out)) { model.bundles.copyOut(d.id, a.id) })
    if (d.canEdit) {
        if (list == Collection.AUDIO) addAll(retouchActions(model, d.file(a.file), a, FileKind.AUDIO, d))
        add(MenuAction(Icons.Edit, tr(R.string.common_rename)) { itemDialog.value = ItemDialog(list, a, rename = true) })
        add(MenuAction(Icons.Trash, tr(R.string.common_delete), danger = true) { itemDialog.value = ItemDialog(list, a, rename = false) })
    }
}

@Composable
private fun RecordingCard(model: AppViewModel, d: Document, a: ManifestItem, state: PlayerState, modifier: Modifier) {
    val player: AudioPlayer = model.sound.player
    val key = audioKey(d.id, a)
    val active = state.key == key
    val save = LocalSave.current
    Panel(modifier) {
        Column(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (active) IconTile(Icons.Wave, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer, 48.dp)
                else PlayButton(false, 48.dp) {
                    player.load(key, d.file(a.file), a.title, d.manifest.title, a.duration)
                    player.play()
                }
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Text(a.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(clock(if (active && state.duration > 0) state.duration else a.duration).takeIf { a.duration > 0 || active }, shortInstant(a.start).takeIf { it.isNotEmpty() }).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OverflowMenu(stringResource(R.string.common_more_for, a.title), itemActions(model, d, Collection.AUDIO, a, ShareOptions.audio(d, a), save))
            }
            AnimatedVisibility(active) {
                val position by rememberPosition(player, state.key)
                Box(Modifier.padding(end = 12.dp, top = 4.dp)) { PlayerControls(player, state, position) }
            }
        }
    }
}

@Composable
private fun MediaTile(d: Document, a: ManifestItem, video: Boolean, modifier: Modifier, onOpen: () -> Unit) {
    val picture by rememberPicture(d.file(a.file), 420, video)
    val p = picture
    Box(modifier.aspectRatio(1f).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceContainerHigh)
        .clickable(onClickLabel = stringResource(R.string.common_open_full_screen), role = Role.Button, onClick = onOpen), Alignment.Center) {
        if (p?.bitmap != null) Image(p.bitmap, a.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else if (p != null) Icon(if (video) Icons.Play else Icons.Gallery, a.title, Modifier.size(30.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        if (video && p?.bitmap != null) Box(Modifier.size(40.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape), Alignment.Center) { Icon(Icons.Play, stringResource(R.string.common_video), Modifier.size(20.dp), Color.White) }
    }
}

private fun attachmentActions(model: AppViewModel, session: DocumentSession, d: Document, a: ManifestItem, save: (String, ShareOption) -> Unit): List<MenuAction> {
    val option = ShareOptions.attachment(d, a)
    return buildList {
        add(MenuAction(Icons.Share, tr(R.string.common_share)) { model.share(option) })
        add(MenuAction(Icons.Save, tr(R.string.common_copy_to)) { save(d.id, option) })
        add(MenuAction(Icons.Document, tr(R.string.library_copy_out)) { model.bundles.copyOut(d.id, a.id) })
        if (ShareOptions.canOpen(a)) add(MenuAction(Icons.Open, tr(R.string.common_open_with_other_app)) { model.openWithOtherApp(option) })
        if (d.canEdit && session.editor == null) {
            addAll(retouchActions(model, d.file(a.file), a, session.open?.attachments?.get(a.id), d))
            add(MenuAction(Icons.Edit, tr(R.string.common_rename)) { itemDialog.value = ItemDialog(Collection.ATTACHMENTS, a, rename = true) })
            add(MenuAction(Icons.Trash, tr(R.string.common_delete), danger = true) { itemDialog.value = ItemDialog(Collection.ATTACHMENTS, a, rename = false) })
        }
    }
}

private fun fileActions(model: AppViewModel, session: DocumentSession, d: Document, a: ManifestItem, option: ShareOption, save: (String, ShareOption) -> Unit) = menuGroups(buildList {
    if (session.editor == null) addAll(editActions(model, model.editing.targetOf(d, a, session.open?.attachments?.get(a.id)), option.name, a.type))
    if (d.canEdit && session.editor == null) addAll(pdfToolActions(model, d.file(a.file), PdfPlace.Attachments(d.id, a.folder), option.name, addPagesAction(model, d.file(a.file), d.id, a.id)))
}, buildList {
    add(MenuAction(Icons.Save, tr(R.string.common_copy_to)) { save(d.id, option) })
    add(MenuAction(Icons.Document, tr(R.string.library_copy_out)) { model.bundles.copyOut(d.id, a.id) })
    if (ShareOptions.canOpen(a)) add(MenuAction(Icons.Open, tr(R.string.common_open_with_other_app)) { model.openWithOtherApp(option) })
    if (d.canEdit && session.editor == null) {
        add(MenuAction(Icons.Edit, tr(R.string.common_rename)) { itemDialog.value = ItemDialog(Collection.ATTACHMENTS, a, rename = true) })
        add(MenuAction(Icons.Trash, tr(R.string.common_delete), danger = true) { itemDialog.value = ItemDialog(Collection.ATTACHMENTS, a, rename = false) })
    }
})

@Composable
private fun FileRow(model: AppViewModel, session: DocumentSession, d: Document, a: ManifestItem, modifier: Modifier, onView: (() -> Unit)?) {
    val save = LocalSave.current
    val option = ShareOptions.attachment(d, a)
    val canOpen = ShareOptions.canOpen(a)
    Panel(modifier, {
        if (onView != null) onView()
        else if (canOpen) model.openWithOtherApp(option)
        else model.say(UiText(R.string.document_unsafe_file))
    }) {
        Row(Modifier.padding(start = 14.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconTile(if (onView != null) Icons.Document else Icons.File, MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.primary, 42.dp)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(a.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val type = a.file.substringAfter('/').substringAfterLast('.', "").uppercase()
                Text(listOf(type, sizeText(a.size)).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val edit = if (session.editor == null) editActions(model, model.editing.targetOf(d, a, session.open?.attachments?.get(a.id)), option.name, a.type) else emptyList()
            OverflowMenu(stringResource(R.string.common_more_for, a.title), edit + itemActions(model, d, Collection.ATTACHMENTS, a, option, save))
        }
    }
}

/** Una rotella al centro mentre si carica. */
@Composable
fun Loading() = Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
