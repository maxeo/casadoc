package net.maxeo.casadoc.ui.files

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.PdfPlace
import net.maxeo.casadoc.R
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.files.Category
import net.maxeo.casadoc.files.FileEntry
import net.maxeo.casadoc.files.Trash
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.l10n.trCount
import net.maxeo.casadoc.ui.apps.AppSort
import net.maxeo.casadoc.ui.apps.AppsViewModel
import net.maxeo.casadoc.files.TrashItem
import net.maxeo.casadoc.ui.BarButton
import net.maxeo.casadoc.ui.ConfirmDialog
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LocalRaised
import net.maxeo.casadoc.ui.LocalReserved
import net.maxeo.casadoc.ui.MenuAction
import net.maxeo.casadoc.ui.NameDialog
import net.maxeo.casadoc.ui.OverflowMenu
import net.maxeo.casadoc.ui.SelectionBar
import net.maxeo.casadoc.ui.cloud.RemoteFormScreen
import net.maxeo.casadoc.ui.cloud.RemoteScreen
import net.maxeo.casadoc.ui.cloud.RemoteSelectionBar
import net.maxeo.casadoc.ui.cloud.RemoteSelectionMenu
import net.maxeo.casadoc.ui.collage.collageActions
import net.maxeo.casadoc.ui.ready.readyVideoActions
import net.maxeo.casadoc.ui.pdf.pdfMergeActions
import java.io.File

/** Le finestre aperte dalle azioni sui file scelti. */
private sealed interface Ask {
    class Rename(val file: File) : Ask
    class Compress(val files: List<File>) : Ask
    class Info(val files: List<File>) : Ask
    class Forever(val items: List<TrashItem>) : Ask
    data object Empty : Ask
}

/** «Telefono»: il gestore di file. */
@Composable
fun FilesScreen(model: AppViewModel, files: FilesViewModel, apps: AppsViewModel, onUnused: () -> Unit, onSearchDocuments: (String) -> Unit, onApps: (AppSort) -> Unit) {
    LifecycleResumeEffect(Unit) {
        files.resumed()
        onPauseOrDispose { }
    }
    DisposableEffect(Unit) {
        files.onScreen = true
        onDispose { files.onScreen = false }
    }
    val raised = LocalRaised.current
    val selecting = files.selected.isNotEmpty()
    val clipboard = files.clipboard
    val creating = canCreate(files)
    LaunchedEffect(selecting, clipboard != null, creating) { raised.value = if (selecting || clipboard != null) 68.dp else if (creating) 76.dp else 0.dp }
    // il cestino si apre comunque: i documenti eliminati non chiedono l'accesso
    if (!files.granted && files.place != Place.Bin) return AccessScreen(stringResource(R.string.files_access_title), stringResource(R.string.files_access_text), model::say)
    BackHandler(files.place != Place.Home || selecting) { files.back() }

    var ask by remember { mutableStateOf<Ask?>(null) }
    val menu = { e: FileEntry -> fileActions(model, files, listOf(e), barred = false) { ask = it } }
    val reserved = LocalReserved.current
    val bars = WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
    Column(Modifier.fillMaxSize().imePadding()) {
        val below = selecting || clipboard != null
        Box(Modifier.weight(1f).then(if (below) Modifier else Modifier.windowInsetsPadding(bars))) {
            Column(Modifier.fillMaxSize()) {
                val here = files.entries.orEmpty() + files.groups.orEmpty().flatMap { it.files }
                if (selecting) {
                    val bin = files.trashShown
                    if (bin != null) SelectionBar(files.selected.size, bin.size, files::back, { files.select(bin.map { it.id }) }) { }
                    else if (files.place is Place.Remote) SelectionBar(files.selected.size, if (files.partial) 0 else here.size, files::back, { files.select(here.map { it.path }) }) { reserved?.RemoteSelectionMenu(files) }
                    else SelectionBar(files.selected.size, if (files.partial || files.place == Place.Similar) 0 else here.size, files::back, { files.select(here.map { it.path }) }) {
                        val chosen = here.filter { it.path in files.selected }
                        // andando alla cartella di un file, quello è scelto prima che l'elenco arrivi
                        if (chosen.isNotEmpty()) OverflowMenu(stringResource(R.string.common_more), fileActions(model, files, chosen, barred = true) { ask = it })
                    }
                }
                Box(Modifier.weight(1f).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                    when (val p = files.place) {
                        Place.Home -> PhoneHomeScreen(model, files, menu)
                        is Place.Folder -> FolderScreen(model, files, p.file, selecting, menu) { ask = Ask.Info(listOf(p.file)) }
                        is Place.Search -> SearchScreen(files, p.root, selecting, menu = menu, onElsewhere = onSearchDocuments) { open(model, files, it, files.entries.orEmpty()) }
                        Place.Bin -> TrashScreen(files, selecting, if (files.granted) null else rememberAccessRequest(model::say)) { ask = Ask.Empty }
                        Place.Cleanup -> CleanupScreen(files, apps, onUnused, onApps)
                        Place.Similar -> SimilarScreen(model, files, selecting)
                        Place.Same -> DuplicatesScreen(model, files, selecting, menu)
                        is Place.Remote -> reserved?.RemoteScreen(model, files, p, selecting)
                        is Place.Connect -> files.remote?.form?.let { reserved?.RemoteFormScreen(files, it) }
                        else -> ListScreen(model, files, p, selecting, menu)
                    }
                }
            }
        }
        if (selecting) Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            val bin = files.trashShown
            Row(Modifier.fillMaxWidth().windowInsetsPadding(bars)) {
                if (bin != null) {
                    val chosen = bin.filter { it.id in files.selected }
                    BarButton(Icons.Restore, stringResource(R.string.files_restore)) { files.restore(chosen) }
                    BarButton(Icons.Trash, stringResource(R.string.files_delete_forever), color = MaterialTheme.colorScheme.error) { ask = Ask.Forever(chosen) }
                } else if (files.place is Place.Remote) reserved?.RemoteSelectionBar(this, files)
                else {
                    val chosen = files.chosen()
                    BarButton(Icons.Copy, stringResource(R.string.common_copy)) { files.pick(chosen.map { it.file }, PasteMode.COPY) }
                    BarButton(Icons.Move, stringResource(R.string.files_move)) { files.move(chosen.map { it.file }) }
                    BarButton(Icons.Archive, model.app.settings.quickFormat.extension.replaceFirstChar(Char::uppercase)) { files.compress(chosen.map { it.file }, model.app.settings.quickFormat) }
                    BarButton(Icons.Share, stringResource(R.string.common_share), chosen.none { it.folder }) { model.shareFiles(chosen.map { it.file }) }
                    BarButton(Icons.Trash, stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error) { files.remove(chosen.map { it.file }) }
                }
            }
        } else if (clipboard != null) PasteBar(files, clipboard, Modifier.windowInsetsPadding(bars))
    }

    val close = { ask = null }
    when (val a = ask) {
        is Ask.Rename -> NameDialog(stringResource(R.string.common_rename), stringResource(R.string.common_name), a.file.name, stringResource(R.string.common_rename), close, chosen = net.maxeo.casadoc.files.FileNames.split(a.file.name, a.file.isDirectory).first.length) { files.rename(a.file, it) }
        is Ask.Compress -> CompressDialog(files.archiveName(a.files), close) { name, format, level, password -> files.compress(a.files, name, format, level, password) }
        is Ask.Info -> InfoSheet(a.files, model::say, onDismiss = close)
        is Ask.Forever -> ConfirmDialog(if (a.items.size == 1) stringResource(R.string.files_forever_one_title) else pluralStringResource(R.plurals.files_forever_many_title, a.items.size, a.items.size),
            (if (a.items.size == 1) stringResource(R.string.files_forever_one_text, a.items[0].origin.name) else stringResource(R.string.files_forever_many_text)), stringResource(R.string.files_delete_forever), danger = true, close) { files.deleteForever(a.items) }
        Ask.Empty -> EmptyTrashDialog(files.trashed.orEmpty(), files.trashPart, close, files::deleteForever)
        null -> {}
    }
}

private fun FilesViewModel.chosen(): List<FileEntry> = (entries.orEmpty() + groups.orEmpty().flatMap { it.files }).filter { it.path in selected }

/** Le voci per i file scelti, senza quelle della barra in basso se c'è ([barred]); e tutte, dai tre puntini di una riga. */
private fun fileActions(model: AppViewModel, files: FilesViewModel, chosen: List<FileEntry>, barred: Boolean, ask: (Ask) -> Unit): List<MenuAction> {
    val all = chosen.map { it.file }
    val one = chosen.singleOrNull()
    return buildList {
        if (one != null) add(MenuAction(Icons.Edit, tr(R.string.common_rename)) { ask(Ask.Rename(one.file)) })
        if (one != null && files.place !is Place.Folder) add(MenuAction(Icons.Folder, tr(R.string.files_go_to_folder)) { files.reveal(one.file) })
        if (!barred) {
            if (chosen.none { it.folder }) add(MenuAction(Icons.Share, tr(R.string.common_share)) { model.shareFiles(all) })
            add(MenuAction(Icons.Copy, tr(R.string.common_copy)) { files.pick(all, PasteMode.COPY) })
            add(MenuAction(Icons.Move, tr(R.string.files_move_to)) { files.move(all) })
        }
        add(MenuAction(Icons.Cut, tr(R.string.files_cut)) { files.pick(all, PasteMode.MOVE) })
        addAll(pdfMergeActions(model, chosen.map { it.file.takeUnless { _ -> it.folder } }, PdfPlace.Folder(all.first().let { NewPlace.Phone(it.parentFile!!, files.volumeOf(it)) })) { files.select(emptyList()) })
        if (!barred) add(MenuAction(Icons.Archive, tr(R.string.files_compress_to, model.app.settings.quickFormat.extension)) { files.compress(all, model.app.settings.quickFormat) })
        add(MenuAction(Icons.Archive, tr(R.string.files_create_archive_menu)) { ask(Ask.Compress(all)) })
        addAll(convertActions(model, all) { files.select(emptyList()) })
        if (chosen.none { it.folder }) addAll(collageActions(model, all) { files.select(emptyList()) })
        if (chosen.none { it.folder }) addAll(readyVideoActions(model, all) { files.select(emptyList()) })
        if (one?.category == Category.ARCHIVES) {
            add(MenuAction(Icons.Open, tr(R.string.files_extract_here)) { files.extract(one.file, one.file.parentFile!!) })
            add(MenuAction(Icons.Open, tr(R.string.files_extract_elsewhere)) { files.pick(all, PasteMode.EXTRACT) })
        }
        if (chosen.none { it.folder }) add(MenuAction(Icons.Document, tr(R.string.files_add_to_documents)) {
            files.select(emptyList())
            model.addFiles(all)
        })
        add(MenuAction(Icons.Star, if (all.all { it.path in files.favorites }) tr(R.string.files_favorite_remove) else tr(R.string.files_favorite_add)) { files.toggleFavorites(all) })
        add(MenuAction(Icons.Copy, if (one != null) tr(R.string.common_copy_path) else tr(R.string.files_copy_paths)) {
            model.copy(all.joinToString("\n") { it.path })
            files.select(emptyList())
        })
        add(MenuAction(Icons.Info, tr(R.string.common_info)) { ask(Ask.Info(all)) })
        if (!barred) add(MenuAction(Icons.Trash, tr(R.string.common_delete), danger = true) { files.remove(all) })
    }
}

/** La barra per scegliere dove copiare, spostare o estrarre. */
@Composable
private fun PasteBar(files: FilesViewModel, c: Clipboard, modifier: Modifier) {
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { files.paste() }
    val context = LocalContext.current
    val here = files.canPaste
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 18.dp, end = 10.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                val one = c.files.singleOrNull()

                if (one != null) {
                    val template = stringResource(when (c.mode) { PasteMode.COPY -> R.string.files_copying_named; PasteMode.MOVE -> R.string.files_moving_named; PasteMode.EXTRACT -> R.string.files_extracting_named })
                    // un nome lungo si accorcia nel mezzo, e la virgoletta di chiusura resta
                    FittedName(one.name, { template.replace("%1\$s", it) }, MaterialTheme.typography.titleSmall)
                } else Text(pluralStringResource(if (c.mode == PasteMode.MOVE) R.plurals.files_moving_many else R.plurals.files_copying_many, c.files.size, c.files.size),
                    style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!here) Text(stringResource(R.string.files_open_destination), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(files::forgetClipboard) { Text(stringResource(R.string.common_cancel)) }
            Button({
                // la notifica con l'avanzamento serve qui: è il momento di chiederla, e senza si copia lo stesso
                if (askNotifications(context)) notifications.launch(Manifest.permission.POST_NOTIFICATIONS) else files.paste()
            }, enabled = here) { Text(if (c.mode == PasteMode.EXTRACT) stringResource(R.string.files_extract_here) else stringResource(R.string.files_paste_here)) }
        }
    }
}

/** Vero se per le notifiche serve ancora il permesso. */
internal fun askNotifications(context: Context) = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED

/** Quello che fa «Dai l'accesso»: apre la richiesta dell'accesso a tutti i file. */
@Composable
fun rememberAccessRequest(say: (UiText) -> Unit): () -> Unit {
    val context = LocalContext.current
    // su Android 10 è un permesso normale; se è stato negato per sempre resta la pagina dell'app nelle impostazioni
    val old = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (it.values.any { ok -> !ok }) context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
    }
    return {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) old.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
        else try {
            context.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.fromParts("package", context.packageName, null)))
        } catch (e: ActivityNotFoundException) {
            try {
                context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            } catch (e: ActivityNotFoundException) {
                say(UiText(R.string.files_access_missing))
            }
        }
    }
}

/** Spiega a che serve l'accesso ai file e lo chiede; sotto il pulsante ce ne può stare un altro. */
@Composable
internal fun AccessScreen(title: String, text: String, say: (UiText) -> Unit, other: @Composable () -> Unit = {}) {
    val request = rememberAccessRequest(say)
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(28.dp), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Icon(Icons.Folder, null, Modifier.size(72.dp), MaterialTheme.colorScheme.primary)
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
        Text(text,
            Modifier.widthIn(max = 420.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        Button(request, Modifier.heightIn(min = 54.dp)) { Text(stringResource(R.string.common_give_access), style = MaterialTheme.typography.titleMedium) }
        other()
    }
}

/** La testata di ogni posto: indietro, titolo, azioni. Un titolo che non è un nome di file può andare su più [lines]. */
@Composable
fun FilesTop(title: String, onBack: () -> Unit, lines: Int = 1, actions: @Composable () -> Unit = {}) =
    Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)).heightIn(min = 60.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconAction(Icons.Back, stringResource(R.string.common_back), onClick = onBack)
        Text(title, Modifier.weight(1f).padding(horizontal = 4.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge, maxLines = lines, overflow = if (lines == 1) TextOverflow.MiddleEllipsis else TextOverflow.Ellipsis)
        actions()
    }

fun trashNote(days: Int, android: Boolean = true) = if (days == Trash.KEEP_DAYS || !android) trCount(R.plurals.files_trash_note_same, days, days)
else trCount(R.plurals.files_trash_note_own, days, days, Trash.KEEP_DAYS)
