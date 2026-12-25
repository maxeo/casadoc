package net.maxeo.casadoc.ui

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.InnerFile
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ShareOptions
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.ManifestItem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.library.Library
import java.io.File
import java.io.IOException
import java.util.UUID

/** Mentre il lettore lavora; dopo un secondo dice che cosa sta aprendo e si può lasciar perdere. */
@Composable
fun Opening(title: String, onCancel: () -> Unit) {
    var long by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(1000)
        long = true
    }
    if (!long) CircularProgressIndicator(color = Color.White)
    else Surface(Modifier.padding(32.dp).widthIn(max = 420.dp), MaterialTheme.shapes.large, MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(24.dp), Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally) {
            CircularProgressIndicator()
            Text(stringResource(R.string.viewer_opening, title), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
            TextButton(onCancel) { Text(stringResource(R.string.common_cancel)) }
        }
    }
}

/** I capitoli, le slide o i fogli in un foglio dal basso, aperto su quello che si guarda. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IndexSheet(title: String, entries: List<String>, current: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    ModalBottomSheet(onDismiss, sheetState = state, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Text(title, Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        LazyColumn(state = rememberLazyListState((current - 2).coerceIn(0, entries.lastIndex)), contentPadding = PaddingValues(bottom = 16.dp)) {
            itemsIndexed(entries) { i, entry ->
                val here = i == current
                Row(Modifier.fillMaxWidth().background(if (here) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                    .clickable { scope.launch { state.hide() }.invokeOnCompletion { onDismiss(); onPick(i) } }.semantics { selected = here }
                    .heightIn(min = 52.dp).padding(horizontal = 24.dp, vertical = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                    Text("${i + 1}", Modifier.widthIn(min = 28.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                    Text(entry, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Le schede dei fogli, con quella corrente sempre in vista; se sono tante anche l'elenco. */
@Composable
fun SheetTabs(sheets: List<String>, current: Int, onList: (() -> Unit)?, tint: Color = Color.White, onPick: (Int) -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    val list = rememberLazyListState(current)
    LaunchedEffect(current) {
        val shown = list.layoutInfo
        val tab = shown.visibleItemsInfo.firstOrNull { it.index == current }
        if (tab == null || tab.offset < 0 || tab.offset + tab.size > shown.viewportEndOffset) list.animateScrollToItem(current)
    }
    if (onList != null && sheets.size > 8) IconAction(Icons.List, stringResource(R.string.viewer_sheet_list), onClick = onList)
    LazyRow(Modifier.weight(1f), list, PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(sheets) { i, name ->
            FilterChip(i == current, { onPick(i) }, { Text(name) }, colors = FilterChipDefaults.filterChipColors(labelColor = tint))
        }
    }
}

/** «Salva come PDF»: dove metterlo se si è in un documento, l'attesa, e per un file fuori la scelta del posto. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SaveAsPdf(model: AppViewModel, page: ViewerPage, item: ManifestItem, onDone: () -> Unit) {
    val document = remember { model.session?.takeIf { it.editor == null }?.open?.document?.takeIf { it.canEdit } }
    var attach by rememberSaveable { mutableStateOf(if (document == null) false else null) }
    // il PDF pronto, mentre si sceglie dove salvarlo
    var ready by rememberSaveable { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { target ->
        ready?.let { copyPdf(model, File(it), target) }
        onDone()
    }
    val chosen = attach
    if (chosen == null) ModalBottomSheet(onDone, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Text(stringResource(R.string.viewer_save_pdf), Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        Column(Modifier.padding(bottom = 16.dp)) {
            SheetRow(Icons.Clip, stringResource(R.string.document_add_to_attachments), stringResource(R.string.viewer_in_document, document?.manifest?.title.orEmpty())) { attach = true }
            SheetRow(Icons.Save, stringResource(R.string.viewer_save_in_folder), stringResource(R.string.viewer_choose_where)) { attach = false }
        }
    } else if (ready == null) {
        DisposableEffect(page) {
            val target = pdfTarget(model, item.title)
            var running = true
            val cancel = page.pdf(item.title, target) { written ->
                running = false
                if (!written) {
                    target.parentFile?.deleteRecursively()
                    model.say(UiText(R.string.viewer_pdf_not_written))
                    onDone()
                } else if (chosen && document != null) {
                    model.attachInner(document.id, InnerFile(ShareOptions.inner(target), item, FileKind.PDF)).invokeOnCompletion { target.parentFile?.deleteRecursively() }
                    onDone()
                } else {
                    ready = target.path
                    try {
                        pick.launch(target.name)
                    } catch (e: ActivityNotFoundException) {
                        model.say(UiText(R.string.common_no_file_picker))
                        onDone()
                    }
                }
            }
            onDispose {
                if (running) {
                    cancel()
                    target.parentFile?.deleteRecursively()
                }
            }
        }
        AlertDialog({}, confirmButton = { TextButton(onDone) { Text(stringResource(R.string.common_cancel)) } }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Text(stringResource(R.string.viewer_preparing_pdf), style = MaterialTheme.typography.titleMedium)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        })
    }
}

// una cartella per volta, col nome giusto dentro; quelle rimaste da un salvataggio interrotto si buttano
private fun pdfTarget(model: AppViewModel, title: String): File {
    val folder = File(model.app.cacheDir, "viewer-pdf")
    folder.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 3_600_000 }?.forEach { it.deleteRecursively() }
    return File(File(folder, UUID.randomUUID().toString()).also { it.mkdirs() }, Library.fileName(title, ".pdf"))
}

/** Copia il PDF nel posto scelto, anche se intanto si chiude la schermata; [target] null: si è lasciato perdere. */
private fun copyPdf(model: AppViewModel, file: File, target: Uri?) {
    model.app.scope.launch {
        val message = withContext(Dispatchers.IO) {
            try {
                if (target == null) return@withContext null
                val output = model.app.contentResolver.openOutputStream(target, "wt") ?: throw IOException()
                output.use { out -> file.inputStream().use { it.copyTo(out) } }
                UiText(R.string.viewer_pdf_saved)
            } catch (e: IOException) {
                UiText(R.string.common_cannot_write_there)
            } catch (e: SecurityException) {
                UiText(R.string.common_cannot_write_there)
            } finally {
                file.parentFile?.deleteRecursively()
            }
        }
        message?.let(model::say)
    }
}
