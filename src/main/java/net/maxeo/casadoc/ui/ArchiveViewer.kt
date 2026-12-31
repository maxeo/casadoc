package net.maxeo.casadoc.ui

import android.widget.Toast
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import net.maxeo.casadoc.ui.window.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.leavesTraces
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.ui.files.SaveAction
import net.maxeo.casadoc.ui.files.SavePlace
import net.maxeo.casadoc.ui.files.rememberSavePlace
import net.maxeo.casadoc.ShareOptions
import net.maxeo.casadoc.archive.Archive
import net.maxeo.casadoc.archive.ArchiveEntry
import net.maxeo.casadoc.archive.Archives
import net.maxeo.casadoc.archive.DamagedException
import net.maxeo.casadoc.archive.PasswordException
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.ManifestItem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import java.io.File
import java.util.concurrent.CancellationException
import net.maxeo.casadoc.library.MAX_ARRIVALS
import net.maxeo.casadoc.library.adopt

/** L'archivio chiede una password: con quella giusta si rifà [retry] sull'archivio riaperto. */
private class Asking(val wrong: Boolean, val retry: (Archive) -> Unit)

/** I file da estrarre: quelli di [entries], o tutti; [library] se vanno in Documenti. */
private class Extracting(val entries: List<ArchiveEntry>?, val library: Boolean = false)

/** Un archivio da sfogliare: i file si aprono nei visori, e se ne possono estrarre o condividere quanti se ne vuole. */
@Composable
fun ArchiveViewer(model: AppViewModel, item: ManifestItem, file: Content, actions: List<MenuAction>, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var archive by remember { mutableStateOf<Archive?>(null) }
    var problem by remember { mutableStateOf<UiText?>(null) }
    var asking by remember { mutableStateOf<Asking?>(null) }
    var extracting by remember { mutableStateOf<Extracting?>(null) }
    var picking by remember { mutableStateOf<Extracting?>(null) }
    var path by rememberSaveable { mutableStateOf("") }
    var picked by remember(path) { mutableStateOf<Set<String>>(emptySet()) }

    // riapre con la password: quella resta solo nell'archivio aperto, in memoria
    fun load(password: String?, then: (Archive) -> Unit = {}) = scope.launch {
        try {
            val fresh = withContext(Dispatchers.IO) { Archives.open(file, password) }
            archive?.close()
            archive = fresh
            then(fresh)
        } catch (e: PasswordException) {
            asking = Asking(e.wrong) {}
        } catch (e: CasadocException) {
            if (archive == null) problem = e.text else model.say(e.text)
        }
    }
    LaunchedEffect(file) { load(null) }
    DisposableEffect(file) { onDispose { archive?.close() } }

    fun <T> guarded(retry: (Archive) -> Unit, block: () -> T): T = try {
        block()
    } catch (e: PasswordException) {
        asking = Asking(e.wrong, retry)
        throw CancellationException("Serve la password")
    }

    // un file dell'archivio si apre da una copia sua; di un contenuto senza file la fa chi lo mostra, e niente si estrae in chiaro
    val inner = LocalOpenInner.current
    val extracts = file.leavesTraces
    val opens = extracts || inner != null
    fun view(a: Archive, e: ArchiveEntry) {
        val write = { target: File -> guarded({ view(it, e) }) { a.extract(e, target) } }
        // un progetto video chiuso in un archivio troverebbe i suoi file solo aprendo l'archivio intero
        if (inner != null) inner(e.name, write) else model.openInner(e.name, offer = false, from = file.file, write = write)
    }

    // un archivio di Documenti si può estrarre lì, accanto a lui
    val own = remember(file) { file.file?.let(model.app.library::idOf) }

    /** [place] null: in una cartella di Download. */
    fun unpack(a: Archive, what: Extracting, place: SavePlace?) {
        model.runWork(if (what.entries == null) UiText(R.string.archive_extracting_all) else UiText(R.string.archive_extracting_files)) { progress ->
            if (what.library && (what.entries?.sumOf { it.count } ?: a.files().size) > MAX_ARRIVALS)
                throw CasadocException(UiText(R.string.archive_too_many_for_documents, MAX_ARRIVALS))
            val folder = WorkFiles.fresh("extract")
            try {
                var damaged: DamagedException? = null
                var whole = true
                try {
                    whole = guarded({ unpack(it, what, place) }) { if (what.entries == null) a.extractAll("", folder, progress) else a.extract(what.entries, folder, progress) }
                } catch (e: DamagedException) {
                    if (folder.walk().none { it.isFile }) throw e
                    damaged = e
                }
                val place = if (what.library) model.app.library.run { folders().path(adopt(folder, folderName(item), own?.let(::folderOf))) }.also { model.app.changed() }
                else Unpacked(context, folder, folderName(item), progress).moveTo(place)
                damaged?.text ?: UiText(if (whole) R.string.archive_extracted_in else R.string.files_extracted_partly, place)
            } finally {
                folder.deleteRecursively()
            }
        }
        picked = emptySet()
    }

    fun share(a: Archive, entries: List<ArchiveEntry>) {
        model.runWork(UiText(R.string.archive_preparing_files)) { progress ->
            if (entries.sumOf { it.count } > MAX_SHARED) throw CasadocException(UiText(R.string.archive_too_many_to_share, MAX_SHARED))
            val folder = model.app.sharing(file.file?.let(model.app::documentOf))
            var whole = true
            try {
                whole = guarded({ share(it, entries) }) { a.extract(entries, folder, progress) }
            } catch (e: Throwable) {
                folder.deleteRecursively()
                throw e
            }
            val uris = folder.walk().filter { it.isFile }.map { ShareOptions.uri(context, it, it.name) }.toList()
            if (uris.isEmpty()) return@runWork UiText(R.string.archive_nothing_inside)
            withContext(Dispatchers.Main) {
                // un Toast si vede sopra il foglio di condivisione; un avviso in basso resterebbe dietro, e sparirebbe
                if (!whole) Toast.makeText(context, context.getString(R.string.archive_shared_partly), Toast.LENGTH_LONG).show()
                context.startActivity(if (uris.size == 1) ShareOptions.send(uris[0], FileTypes.mimeOf(entries[0].name) ?: "application/octet-stream", entries[0].name) else ShareOptions.sendAll(uris, "*/*"))
            }
            null
        }
        picked = emptySet()
    }

    val chooser = rememberSavePlace(SaveAction.EXTRACT) { place ->
        val (a, what) = archive to picking
        picking = null
        if (place != null && a != null && what != null) unpack(a, what, place)
    }

    val a = archive
    val thumbnails = remember(a) { a?.let { file.file.takeIf { extracts }?.let { f -> ArchiveThumbnails(context.applicationContext, it, f, scope) } } }
    val entries = remember(a, path) { a?.list(path).orEmpty() }
    // le righe possono essere centinaia di migliaia
    val chosen = if (picked.isEmpty()) emptyList() else entries.filter { key(it) in picked }
    val back = { if (chosen.isNotEmpty()) picked = emptySet() else if (path.isEmpty()) onClose() else path = path.substringBeforeLast('/', "") }
    BackHandler(onBack = back)
    PanelScreen(
        when {
            chosen.isNotEmpty() -> pluralStringResource(R.plurals.common_selected_count, chosen.size, chosen.size)
            path.isEmpty() -> item.title
            else -> path.substringAfterLast('/')
        }, back, if (chosen.isNotEmpty()) stringResource(R.string.common_clear_selection) else stringResource(R.string.common_back),
        {
            if (chosen.isNotEmpty() && a != null) Row {
                if (chosen.size < entries.size) IconAction(Icons.Todo, stringResource(R.string.common_select_all)) { picked = entries.map(::key).toSet() }
                IconAction(Icons.Save, stringResource(R.string.archive_extract)) { extracting = Extracting(chosen) }
                IconAction(Icons.Share, stringResource(R.string.common_share)) { share(a, chosen) }
            } else OverflowMenu(stringResource(R.string.common_more), listOfNotNull(MenuAction(Icons.Save, stringResource(R.string.archive_extract_all)) { extracting = Extracting(null) }.takeIf { extracts && a != null && a.files().isNotEmpty() }) + actions)
        },
    ) {
        when {
            problem != null -> Note(problem.toString())
            a == null -> Loading()
            else -> LazyColumn(Modifier.fillMaxSize()) {
                if (path.isEmpty() && FileTypes.extensionOf(item.file) in AppPackage.EXTENSIONS) file.file?.let { f -> item("app") { AppPanel(model, item, f, a) } }
                if (a.truncated) item("truncated") { Banner(Icons.Warning, stringResource(R.string.archive_truncated), Modifier.padding(16.dp)) }
                if (entries.isEmpty()) item("empty") { Text(stringResource(R.string.archive_nothing_here), Modifier.padding(24.dp), style = MaterialTheme.typography.bodyLarge) }
                items(entries, ::key) { e ->
                    val pick: (() -> Unit)? = if (!extracts) null else ({ picked = if (key(e) in picked) picked - key(e) else picked + key(e) })
                    EntryRow(e, thumbnails, entries, if (chosen.isEmpty()) null else key(e) in picked, pick) { if (e.folder) path = e.path else if (opens) view(a, e) else pick?.invoke() }
                }
            }
        }
    }

    asking?.let { q ->
        PasswordDialog(q.wrong, {
            asking = null
            if (archive == null) onClose()
        }) { password ->
            asking = null
            load(password, q.retry)
        }
    }
    extracting?.let { what ->
        AlertDialog({ extracting = null },
            title = { Text(if (what.entries == null) stringResource(R.string.archive_where_all) else stringResource(R.string.archive_where), style = MaterialTheme.typography.headlineSmall) },
            text = { Text(stringResource(R.string.archive_where_text, folderName(item)), style = MaterialTheme.typography.bodyLarge) },
            confirmButton = {
                TextButton({
                    extracting = null
                    a?.let { unpack(it, what, null) }
                }) { Text(stringResource(R.string.archive_in_downloads)) }
            },
            dismissButton = {
                if (own != null) TextButton({
                    extracting = null
                    a?.let { unpack(it, Extracting(what.entries, library = true), null) }
                }) { Text(stringResource(R.string.archive_in_documents)) }
                TextButton({
                    extracting = null
                    picking = what
                    chooser()
                }) { Text(stringResource(R.string.archive_choose_folder)) }
            },
        )
    }
}

private const val MAX_SHARED = 100

private fun key(e: ArchiveEntry) = "${e.folder} ${e.path}"

private fun folderName(item: ManifestItem) = item.title.removeSuffix(".tar").trim().trim('.').ifEmpty { tr(R.string.archive_default_name) }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EntryRow(e: ArchiveEntry, thumbnails: ArchiveThumbnails?, around: List<ArchiveEntry>, selected: Boolean?, onSelect: (() -> Unit)?, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(if (selected == true) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .combinedClickable(onLongClickLabel = if (onSelect != null) stringResource(R.string.common_select) else null, onLongClick = onSelect, onClick = if (selected == null || onSelect == null) onOpen else onSelect)
            .then(if (selected == null) Modifier else Modifier.semantics { this.selected = selected })
            .heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp), Alignment.Center) {
            val image by produceState<Bitmap?>(null, e.path, thumbnails) { value = thumbnails?.of(e, around) }
            val shown = image?.takeIf { selected != true }
            if (shown != null) Image(shown.asImageBitmap(), null, Modifier.fillMaxSize().clip(MaterialTheme.shapes.small), contentScale = ContentScale.Crop)
            else Icon(if (selected == true) Icons.Check else icon(e), null, Modifier.size(24.dp), MaterialTheme.colorScheme.primary)
        }
        Column(Modifier.weight(1f)) {
            Text(e.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val detail = listOfNotNull(
                if (e.folder) pluralStringResource(R.plurals.files_plain_count, e.count, e.count) else null,
                sizeText(e.size).takeIf { e.size > 0 },
                relativeDay(e.modified).takeIf { e.modified > 0 },
            )
            if (detail.isNotEmpty()) Text(detail.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun icon(e: ArchiveEntry) = if (e.folder) Icons.Open else when (FileTypes.of(e.name)?.kind) {
    FileKind.PHOTO -> Icons.Gallery
    FileKind.VIDEO -> Icons.Play
    FileKind.AUDIO -> Icons.Wave
    FileKind.PDF, FileKind.PAGE -> Icons.Document
    else -> Icons.File
}

@Composable
private fun PasswordDialog(wrong: Boolean, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    // non rememberSaveable: la password non deve finire nello stato salvato da Android
    var value by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    AlertDialog(onDismiss,
        title = { Text(stringResource(R.string.archive_password_title), style = MaterialTheme.typography.headlineSmall) },
        text = {
            SecretField(value, stringResource(R.string.archive_password), if (wrong && value.isEmpty()) stringResource(R.string.archive_password_was_wrong) else null, Modifier.focusRequester(focus), { if (value.isNotEmpty()) onConfirm(value) }) { value = it }
            LaunchedEffect(Unit) { focus.requestFocus() }
        },
        confirmButton = { TextButton({ onConfirm(value) }, enabled = value.isNotEmpty()) { Text(stringResource(R.string.common_open)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}
