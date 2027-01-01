package net.maxeo.casadoc.ui.edit

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import net.maxeo.casadoc.ui.window.ModalBottomSheet
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.PagesStart
import net.maxeo.casadoc.R
import net.maxeo.casadoc.edit.PagesGoal
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.pages.Margin
import net.maxeo.casadoc.pages.PageFit
import net.maxeo.casadoc.pages.Quality
import net.maxeo.casadoc.pages.SheetSetup
import net.maxeo.casadoc.pdf.PhotoPage
import net.maxeo.casadoc.scan.GoogleScanner
import net.maxeo.casadoc.ui.BarButton
import net.maxeo.casadoc.ui.ConfirmDialog
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LibraryPicker
import net.maxeo.casadoc.ui.LightSystemIcons
import net.maxeo.casadoc.ui.NameDialog
import net.maxeo.casadoc.ui.SelectionBar
import net.maxeo.casadoc.ui.SheetTitle
import net.maxeo.casadoc.ui.files.rememberFilePicker
import net.maxeo.casadoc.ui.guides.HowToButton
import net.maxeo.casadoc.ui.pdf.PasswordDialog
import net.maxeo.casadoc.ui.pdf.ReadingDialog
import net.maxeo.casadoc.ui.sizeText

/** Un avviso in basso, con «Annulla» se si può tornare indietro. */
internal typealias Offer = (message: String, undo: (() -> Unit)?) -> Unit

/** Le pagine da preparare, foto, scansioni o pagine di altri PDF, ognuna come uscirà: si aggiungono, si mettono in ordine, si aprono per regolarle. */
@Composable
fun PhotoPdfScreen(model: AppViewModel) {
    val making = model.photoPdf
    val context = LocalContext.current
    var leaving by rememberSaveable { mutableStateOf(false) }
    var saving by rememberSaveable { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    var sheetOpen by rememberSaveable { mutableStateOf(false) }
    var addOpen by rememberSaveable { mutableStateOf(false) }
    var pdfOpen by rememberSaveable { mutableStateOf(false) }
    var documentsOpen by rememberSaveable { mutableStateOf(false) }
    var moving by rememberSaveable { mutableStateOf(false) }
    // la pagina aperta e quelle scelte: restano le stesse anche se le altre si spostano
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    var picked by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var finding by remember { mutableStateOf(false) }
    val appending = making.goal is PagesGoal.Append
    val (scanner, scan) = rememberScanner(making)
    val gallery = rememberFilePicker(PickKind.PHOTOS, limit = 50) { making.add(it) }
    val phonePdf = rememberFilePicker(PickKind.PDF, multiple = false) { uris -> uris.firstOrNull()?.let { making.fromPdf.open(it, if (it.scheme == "file") it.lastPathSegment.orEmpty() else model.describe(it).first) } }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val grid = rememberLazyGridState()
    val undoLabel = stringResource(R.string.pages_undo)
    val offer: Offer = { message, undo ->
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(message, actionLabel = undo?.let { undoLabel }, withDismissAction = false, duration = if (undo != null) SnackbarDuration.Long else SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) undo?.invoke()
        }
    }
    fun offerCount(message: Int, count: Int, undo: () -> Unit) = offer(context.resources.getQuantityString(message, count, count), undo)
    fun attempt(block: () -> Unit) = try {
        block()
    } catch (e: ActivityNotFoundException) {
        model.say(UiText(R.string.document_no_app))
    }
    val isPdf = { name: String -> PickKind.PDF.accepts(name) }
    val ways = listOf(
        PageWay(Icons.Scan, R.string.scan_scan, R.string.pages_scan_detail, scanner.state !is GoogleScanner.State.Loading, scan),
        PageWay(Icons.Photo, R.string.edit_take, R.string.pages_take_detail, run = model.camera::pages),
        PageWay(Icons.Gallery, R.string.edit_gallery, R.string.pages_gallery_detail) { attempt(gallery) },
        // senza PDF in Documenti c'è un posto solo dove cercare
        PageWay(Icons.File, R.string.pages_pdf, R.string.pages_pdf_detail) { if (model.documents.orEmpty().any { d -> d.file?.let { isPdf(it.name) } == true }) pdfOpen = true else attempt(phonePdf) },
    )
    LaunchedEffect(Unit) {
        when (making.opening()) {
            PagesStart.SCANNER -> scan()
            PagesStart.GALLERY -> attempt(gallery)
            PagesStart.ANYWHERE -> Unit
        }
    }
    DisposableEffect(Unit) { onDispose { model.app.scope.launch(Dispatchers.IO) { PagePreviews.release() } } }
    val leave = { if (making.photos.isEmpty()) making.close() else leaving = true }
    val pageCount = making.photos.size
    val pages = making.photos.map { it.result }
    val summary = pagesSummary(pageCount, rememberWeight(model))
    val selected = making.photos.map { it.id }.filter { it in picked }.toSet()
    LightSystemIcons(false)

    making.fromPdf.choice?.let { choice ->
        if (choice.count != null) return PdfPagesScreen(model, choice)
        if (choice.locked) PasswordDialog(choice.name, choice.password, { choice.password = it }, choice.problem, choice.busy, making.fromPdf::close, onConfirm = making.fromPdf::unlock)
        else ReadingDialog(making.fromPdf::close)
    }
    val open = opened?.let { id -> making.photos.indexOfFirst { it.id == id } }?.takeIf { it >= 0 }
    if (open != null) {
        TopBackHandler(model) { opened = null }
        Box(Modifier.fillMaxSize()) {
            PageScreen(model, open, { opened = making.photos.getOrNull(it)?.id }, { opened = null }, offer)
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 88.dp))
        }
        return
    }
    TopBackHandler(model) { if (selected.isNotEmpty()) picked = emptyList() else leave() }
    val toggle = { id: String -> picked = if (id in picked) picked - id else picked + id }
    // dopo un cambiamento chiesto coi comandi, la prima delle pagine toccate si porta in vista
    fun reveal(ids: Set<String>) = making.photos.indexOfFirst { it.id in ids }.let { if (it >= 0) scope.launch { grid.animateScrollToItem(it) } }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                if (selected.isNotEmpty()) SelectionBar(selected.size, pageCount, { picked = emptyList() }, { picked = making.photos.map { it.id } },
                    pluralStringResource(R.plurals.pages_chosen, selected.size, selected.size), stringResource(R.string.pages_every)) {}
                else Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)).heightIn(min = 64.dp).padding(start = 4.dp, end = 8.dp, top = 4.dp),
                    Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                    IconAction(Icons.Back, stringResource(R.string.common_close), onClick = leave)
                    val title = if (appending) stringResource(R.string.scan_add_pages) else making.name.orEmpty()
                    Column(
                        Modifier.weight(1f).clip(MaterialTheme.shapes.small).then(if (appending) Modifier else Modifier.clickable(onClickLabel = stringResource(R.string.common_rename)) { renaming = true })
                            .heightIn(min = 48.dp).padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (pageCount > 0) Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HowToButton(model, "scan")
                    Button({ if (appending) model.pages.save() else saving = true }, Modifier.heightIn(min = 48.dp), enabled = pageCount > 0 && !making.adding && model.work == null && !finding) {
                        Text(stringResource(R.string.common_save))
                    }
                }
                Column(Modifier.weight(1f).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                    // il foglio vale per le foto e le scansioni; si ritagliano le foto, anche quelle dentro un PDF
                    if (selected.isEmpty() && (pages.any { it.picture } || making.searchable.isNotEmpty())) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 2.dp), Arrangement.spacedBy(8.dp)) {
                        if (pages.any { it.picture }) FilterChip(false, { sheetOpen = true }, { Text("${stringResource(R.string.pages_sheet)} · ${fitName(making.sheet.fit)}") }, Modifier.heightIn(min = 48.dp))
                        if (making.searchable.isNotEmpty()) FilterChip(false, {
                            finding = true
                            scope.launch {
                                val (before, count) = making.findSheets()
                                finding = false
                                if (count == 0) offer(context.getString(R.string.pages_found_none), null) else offerCount(R.plurals.pages_found, count) { making.putBack(before) }
                            }
                        }, { Text(stringResource(if (finding) R.string.pages_finding else R.string.pages_find_all)) }, Modifier.heightIn(min = 48.dp), enabled = !finding, leadingIcon = { Icon(PageIcons.Look, null, Modifier.size(18.dp)) })
                    }
                    ScannerNotice(scanner)
                    if (making.adding || finding) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Box(Modifier.weight(1f)) {
                        if (pageCount > 0) PageGrid(model, grid, selected, { opened = it }, toggle, { addOpen = true }) { ids, held, target ->
                            offerCount(R.plurals.pages_moved, ids.size, making.drop(ids, held, target))
                        }
                        else if (!making.adding) NoPages(ways)
                    }
                }
                if (pageCount > 0 || making.adding) Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                    Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).navigationBarsPadding()) {
                        if (selected.isEmpty()) for (w in ways) BarButton(w.icon, stringResource(w.label), w.enabled, onClick = w.run)
                        else {
                            BarButton(Icons.Rotate, stringResource(R.string.pages_turn)) { offerCount(R.plurals.pages_turned, selected.size, making.turn(selected)) }
                            BarButton(Icons.Copy, stringResource(R.string.pages_duplicate)) {
                                val (made, undo) = making.duplicate(selected)
                                picked = made.toList()
                                reveal(made)
                                offerCount(R.plurals.pages_duplicated, made.size, undo)
                            }
                            BarButton(Icons.Move, stringResource(R.string.files_move)) { moving = true }
                            BarButton(Icons.Trash, stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error) {
                                picked = emptyList()
                                offerCount(R.plurals.pages_removed_count, selected.size, making.remove(selected))
                            }
                        }
                    }
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 80.dp))
        }
    }
    if (sheetOpen) SheetPanel(making.sheet, summary, { sheetOpen = false }) { making.chooseSheet(it) }
    if (addOpen) WaysSheet(stringResource(R.string.scan_add_pages), ways) { addOpen = false }
    if (pdfOpen) WaysSheet(stringResource(R.string.pages_pdf_pick), listOf(
        PageWay(Icons.Phone, R.string.pages_pdf_phone) { attempt(phonePdf) },
        PageWay(Icons.Document, R.string.library_from_documents) { documentsOpen = true },
    )) { pdfOpen = false }
    if (documentsOpen) LibraryPicker(model, { documentsOpen = false }, single = true, accepts = isPdf) { ids ->
        ids.firstOrNull()?.let(model.app.library::file)?.let { making.fromPdf.open(Uri.fromFile(it), it.name) }
    }
    if (moving && selected.isNotEmpty()) MovePagesDialog(pageCount, { moving = false }) { before ->
        val undo = making.gather(selected, before)
        reveal(selected)
        offerCount(R.plurals.pages_moved, selected.size, undo)
    }
    if (renaming) NameDialog(stringResource(R.string.pages_rename), stringResource(R.string.common_name), making.name.orEmpty(), stringResource(R.string.common_rename), { renaming = false }) {
        renaming = false
        making.rename(it)
    }
    if (saving) SavePagesDialog(making.name.orEmpty(), pages, { saving = false }) { name, images -> model.pages.save(name, images) }
    if (leaving) ConfirmDialog(stringResource(R.string.common_leave_title), stringResource(R.string.scan_leave_text), stringResource(R.string.common_leave), danger = true, { leaving = false }) { making.close() }
}

/** Il peso di una foto, di una scansione e di una pagina di ogni PDF. */
private class PageWeights(val photo: Long, val scan: Long, val sheets: Map<File, Long>)

/** Quanto peserà il PDF, più o meno: una foto e una scansione si fanno davvero col foglio di adesso, le altre si contano uguali. */
@Composable
private fun rememberWeight(model: AppViewModel): Long? {
    val making = model.photoPdf
    val pages = making.photos.map { it.result }
    val photo = pages.firstOrNull { it.picture && !it.scan }
    val scan = pages.firstOrNull { it.scan }
    val files = pages.filter { !it.picture }.map { it.file }.distinct()
    val weights by produceState<PageWeights?>(null, photo, scan, files, making.sheet) {
        value = null
        if (photo == null && scan == null && files.isEmpty()) return@produceState
        delay(500)
        value = withContext(Dispatchers.IO) {
            runCatching {
                fun sample(p: PhotoPage?) = p?.let { making.sample(it, making.sheet) } ?: 0L
                PageWeights(sample(photo), sample(scan), files.associateWith { it.length() / (PagePreviews.count(it) ?: 1) })
            }.getOrNull()
        }
    }
    return weights?.let { w -> pages.sumOf { p -> if (!p.picture) w.sheets[p.file] ?: 0L else if (p.scan) w.scan else w.photo } }
}

@Composable
private fun pagesSummary(count: Int, weight: Long?): String =
    if (weight == null) pluralStringResource(R.plurals.pages_count, count, count)
    else pluralStringResource(R.plurals.pages_count_size, count, count, sizeText(weight + 1500L * count + 1000))

@Composable
private fun fitName(fit: PageFit) = stringResource(if (fit == PageFit.A4) R.string.pages_fit_a4 else R.string.pages_fit_photo)

/** Il foglio del PDF: formato, margine e qualità, uguali per tutte le pagine. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun SheetPanel(setup: SheetSetup, summary: String, onDismiss: () -> Unit, onChange: (SheetSetup) -> Unit) =
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        SheetTitle(stringResource(R.string.pages_sheet_title))
        Column(Modifier.navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            @Composable
            fun <T> group(title: Int, all: List<T>, chosen: T, name: @Composable (T) -> String, pick: (T) -> Unit) {
                Text(stringResource(title), Modifier.padding(top = 10.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (x in all) FilterChip(x == chosen, { pick(x) }, { Text(name(x)) }, Modifier.heightIn(min = 48.dp).semantics { role = Role.RadioButton })
                }
            }
            group(R.string.pages_fit, PageFit.entries, setup.fit, { fitName(it) }) { onChange(setup.copy(fit = it)) }
            group(R.string.pages_margin, Margin.entries, setup.margin, {
                stringResource(when (it) { Margin.NONE -> R.string.pages_margin_none; Margin.SMALL -> R.string.pages_margin_small; Margin.WIDE -> R.string.pages_margin_wide })
            }) { onChange(setup.copy(margin = it)) }
            group(R.string.pages_quality, Quality.entries, setup.quality, {
                stringResource(when (it) { Quality.LIGHT -> R.string.pages_quality_light; Quality.NORMAL -> R.string.pages_quality_normal; Quality.HIGH -> R.string.pages_quality_high })
            }) { onChange(setup.copy(quality = it)) }
            Text(summary, Modifier.padding(top = 14.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
