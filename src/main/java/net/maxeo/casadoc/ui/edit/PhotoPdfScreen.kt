package net.maxeo.casadoc.ui.edit

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.edit.PagesGoal
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.pages.Margin
import net.maxeo.casadoc.pages.PageFit
import net.maxeo.casadoc.pages.PageRender
import net.maxeo.casadoc.pages.Quality
import net.maxeo.casadoc.pages.SheetSetup
import net.maxeo.casadoc.pdf.PhotoPage
import net.maxeo.casadoc.pdf.PhotoPlace
import net.maxeo.casadoc.scan.GoogleScanner
import net.maxeo.casadoc.ui.BarButton
import net.maxeo.casadoc.ui.ConfirmDialog
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LightSystemIcons
import net.maxeo.casadoc.ui.NameDialog
import net.maxeo.casadoc.ui.Note
import net.maxeo.casadoc.ui.SheetTitle
import net.maxeo.casadoc.ui.rememberExternalCamera
import net.maxeo.casadoc.ui.files.rememberFilePicker
import net.maxeo.casadoc.ui.sizeText
import kotlin.math.roundToInt
import net.maxeo.casadoc.ui.guides.HowToButton

/** Un avviso in basso, con «Annulla» se si può tornare indietro. */
internal typealias Offer = (message: String, undo: (() -> Unit)?) -> Unit

/** Le pagine da preparare, foto o scansioni, ognuna come uscirà nel PDF: si aggiungono, si mettono in ordine, si aprono per regolarle. */
@Composable
fun PhotoPdfScreen(model: AppViewModel) {
    val making = model.photoPdf
    val context = LocalContext.current
    var leaving by rememberSaveable { mutableStateOf(false) }
    var saving by rememberSaveable { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    var sheetOpen by rememberSaveable { mutableStateOf(false) }
    // la pagina aperta, per nome del file: resta la stessa anche se le altre si spostano
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    var finding by remember { mutableStateOf(false) }
    val appending = making.goal is PagesGoal.Append
    val (scanner, scan) = rememberScanner(making)
    val gallery = rememberFilePicker(PickKind.PHOTOS, limit = 50) { making.add(it) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { making.addShot(it) }
    val takePhoto = rememberExternalCamera(model, { making.addShot(false) }) {
        camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.files", making.shot()))
    }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val undoLabel = stringResource(R.string.pages_undo)
    val offer: Offer = { message, undo ->
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(message, actionLabel = undo?.let { undoLabel }, withDismissAction = false, duration = if (undo != null) SnackbarDuration.Long else SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) undo?.invoke()
        }
    }
    fun attempt(block: () -> Unit) = try {
        block()
    } catch (e: ActivityNotFoundException) {
        model.say(UiText(R.string.document_no_app))
    }
    val addPhotos = { attempt(gallery) }
    val leave = { if (making.photos.isEmpty()) making.close() else leaving = true }
    val pageCount = making.photos.size
    val sample by rememberSample(model)
    val summary = pagesSummary(pageCount, sample)
    LightSystemIcons(false)

    val open = opened?.let { name -> making.photos.indexOfFirst { it.file.name == name } }?.takeIf { it >= 0 }
    if (open != null) {
        TopBackHandler(model) { opened = null }
        Box(Modifier.fillMaxSize()) {
            PageScreen(model, open, { opened = making.photos.getOrNull(it)?.file?.name }, { opened = null }, offer)
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 88.dp))
        }
        return
    }
    TopBackHandler(model) { leave() }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))) {
                Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 4.dp, end = 8.dp, top = 4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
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
                    if (making.scan) HowToButton(model, "scan")
                    Button({ if (making.scan && !appending) saving = true else model.pages.save() }, Modifier.heightIn(min = 48.dp), enabled = pageCount > 0 && !making.adding && model.work == null && !finding) {
                        Text(stringResource(if (making.scan) R.string.common_save else R.string.edit_create_pdf))
                    }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 2.dp), Arrangement.spacedBy(8.dp)) {
                    FilterChip(false, { sheetOpen = true }, { Text("${stringResource(R.string.pages_sheet)} · ${fitName(making.sheet.fit)}") }, Modifier.heightIn(min = 48.dp))
                    // una scansione è già ritagliata: non si propone, ma ogni pagina si può ancora ritagliare a mano
                    if (!making.scan && pageCount > 0) FilterChip(false, {
                        finding = true
                        scope.launch {
                            val (before, count) = making.findSheets()
                            finding = false
                            if (count == 0) offer(context.getString(R.string.pages_found_none), null)
                            else offer(context.resources.getQuantityString(R.plurals.pages_found, count, count)) { making.putBack(before) }
                        }
                    }, { Text(stringResource(if (finding) R.string.pages_finding else R.string.pages_find_all)) }, Modifier.heightIn(min = 48.dp), enabled = !finding, leadingIcon = { Icon(PageIcons.Look, null, Modifier.size(18.dp)) })
                }
                if (making.scan) ScannerNotice(scanner) { if (making.photos.isEmpty()) making.close() }
                if (making.adding || finding) LinearProgressIndicator(Modifier.fillMaxWidth())
                Box(Modifier.weight(1f)) {
                    if (making.photos.isEmpty()) { if (!making.adding) Note(stringResource(if (making.scan) R.string.scan_empty else R.string.edit_add_photos)) }
                    else PageGrid(model, { opened = making.photos[it].file.name }, addPhotos)
                }
                Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                    Row(Modifier.fillMaxWidth().navigationBarsPadding()) {
                        if (making.scan) BarButton(ScanIcon, stringResource(R.string.scan_scan), scanner.state !is GoogleScanner.State.Loading, onClick = scan)
                        BarButton(Icons.Photo, stringResource(R.string.edit_take), onClick = takePhoto)
                        BarButton(Icons.Gallery, stringResource(R.string.edit_gallery), onClick = addPhotos)
                    }
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 80.dp))
        }
    }
    if (sheetOpen) SheetPanel(making.sheet, summary, { sheetOpen = false }) { making.chooseSheet(it) }
    if (renaming) NameDialog(stringResource(R.string.pages_rename), stringResource(R.string.common_name), making.name.orEmpty(), stringResource(R.string.common_rename), { renaming = false }) {
        renaming = false
        making.rename(it)
    }
    if (saving) SaveScanDialog(making.name.orEmpty(), { saving = false }) { name, images -> model.pages.save(name, images) }
    if (leaving) ConfirmDialog(stringResource(if (making.scan) R.string.scan_leave_title else R.string.edit_leave_pdf_title), stringResource(if (making.scan) R.string.scan_leave_text else R.string.edit_leave_pdf_text), stringResource(R.string.edit_leave_pdf), danger = true, { leaving = false }) { making.close() }
}

/** Quanto pesa davvero la prima pagina col foglio di adesso: la stima del PDF viene da lì. */
@Composable
internal fun rememberSample(model: AppViewModel) = model.photoPdf.let { making ->
    val first = making.photos.firstOrNull()
    produceState<Long?>(null, first, making.sheet) {
        value = null
        if (first == null) return@produceState
        delay(500)
        value = withContext(Dispatchers.IO) { runCatching { making.sample(first, making.sheet) }.getOrNull() }
    }
}

@Composable
internal fun pagesSummary(count: Int, sample: Long?): String =
    if (sample == null) pluralStringResource(R.plurals.pages_count, count, count)
    else pluralStringResource(R.plurals.pages_count_size, count, count, sizeText(sample * count + 1500L * count + 1000))

@Composable
internal fun fitName(fit: PageFit) = stringResource(if (fit == PageFit.A4) R.string.pages_fit_a4 else R.string.pages_fit_photo)

@Composable
private fun PageGrid(model: AppViewModel, onOpen: (Int) -> Unit, onAdd: () -> Unit) {
    val making = model.photoPdf
    val grid = rememberLazyGridState()
    val bounds = remember { mutableStateMapOf<String, Rect>() }
    var gridBox by remember { mutableStateOf(Rect.Zero) }
    // il trascinamento: da quale pagina, dove sta il dito e su quale pagina si lascerebbe
    var dragged by remember { mutableStateOf<String?>(null) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    val over = dragged?.let { d -> bounds.entries.firstOrNull { it.key != d && it.value.contains(finger) }?.key }
    LaunchedEffect(dragged) {
        // vicino ai bordi la griglia scorre da sola
        while (dragged != null) {
            val edge = 120f
            val by = when {
                finger.y < gridBox.top + edge -> -18f
                finger.y > gridBox.bottom - edge -> 18f
                else -> 0f
            }
            if (by != 0f) grid.scrollBy(by)
            delay(16)
        }
    }
    // si rilegge tutto qui: il gesto è cominciato in una composizione di prima
    fun drop() {
        val from = making.photos.indexOfFirst { it.file.name == dragged }
        val target = bounds.entries.firstOrNull { it.key != dragged && it.value.contains(finger) }?.key
        val to = making.photos.indexOfFirst { it.file.name == target }
        dragged = null
        if (from >= 0 && to >= 0) making.place(from, to)
    }
    LazyVerticalGrid(
        GridCells.Adaptive(150.dp), Modifier.fillMaxSize().onGloballyPositioned { gridBox = it.boundsInRoot() }, grid,
        PaddingValues(14.dp, 6.dp, 14.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        itemsIndexed(making.photos, { _, p -> p.file.name }) { i, page ->
            val name = page.file.name
            val dragging = Dragging({ dragged = name; finger = it }, { finger = it }, { drop() }, { dragged = null })
            PageTile(
                model, page, i, making.photos.size, dragged == name, over == name,
                Modifier.animateItem().onGloballyPositioned { bounds[name] = it.boundsInRoot() }, dragging, { onOpen(i) },
            ) { making.move(page, it) }
            androidx.compose.runtime.DisposableEffect(name) { onDispose { bounds.remove(name) } }
        }
        item(key = "add") {
            Column {
                Box(
                    Modifier.fillMaxWidth().aspectRatio(210f / 297f).clip(RoundedCornerShape(8.dp)).border(BorderStroke(2.dp, MaterialTheme.colorScheme.outlineVariant), RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button, onClick = onAdd),
                    Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Add, null, tint = MaterialTheme.colorScheme.primary)
                        Text(stringResource(R.string.pages_add), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

/** Cosa fare trascinando una pagina; i punti sono dello schermo intero. */
private class Dragging(val start: (Offset) -> Unit, val move: (Offset) -> Unit, val end: () -> Unit, val cancel: () -> Unit)

/** Trascina subito ([now]) o dopo aver tenuto premuto; i punti si portano sullo schermo intero con le coordinate dell'elemento stesso. */
@Composable
private fun Modifier.dragging(key: Any, d: Dragging, now: Boolean): Modifier {
    var here by remember { mutableStateOf<LayoutCoordinates?>(null) }
    fun root(at: Offset) = here?.localToRoot(at) ?: Offset.Zero
    return onGloballyPositioned { here = it }.pointerInput(key, now) {
        if (now) detectDragGestures({ d.start(root(it)) }, d.end, d.cancel) { change, _ -> d.move(root(change.position)) }
        else detectDragGesturesAfterLongPress({ d.start(root(it)) }, d.end, d.cancel) { change, _ -> d.move(root(change.position)) }
    }
}

@Composable
private fun PageTile(model: AppViewModel, page: PhotoPage, index: Int, count: Int, dragged: Boolean, over: Boolean, modifier: Modifier, drag: Dragging, onOpen: () -> Unit, onMove: (Int) -> Unit) {
    val making = model.photoPdf
    val shown by rememberPage(page, PagePreviews.SMALL)
    val adjusted = !page.look.plain
    val label = stringResource(if (adjusted) R.string.pages_open_adjusted else R.string.pages_open, index + 1)
    val earlier = stringResource(R.string.edit_page_earlier, index + 1)
    val later = stringResource(R.string.edit_page_later, index + 1)
    Column(modifier.alpha(if (dragged) 0.45f else 1f)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(210f / 297f).clip(RoundedCornerShape(6.dp))
                .then(if (over) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp)) else Modifier)
                .dragging(page.file.name, drag, now = false).clickable(onClick = onOpen)
                .semantics {
                    contentDescription = label
                    role = Role.Button
                    customActions = buildList {
                        if (index > 0) add(CustomAccessibilityAction(earlier) { onMove(-1); true })
                        if (index < count - 1) add(CustomAccessibilityAction(later) { onMove(1); true })
                    }
                },
        ) {
            val s = shown
            if (s == null) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHigh))
            else PagePaper(s, making.sheet, making.scan, Modifier.fillMaxSize())
        }
        Row(Modifier.fillMaxWidth().padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (adjusted) stringResource(R.string.pages_number_adjusted, index + 1) else "${index + 1}", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Box(
                Modifier.size(48.dp).dragging(page.file.name, drag, now = true).semantics(mergeDescendants = true) {
                    contentDescription = model.app.getString(R.string.pages_move, index + 1)
                    customActions = buildList {
                        if (index > 0) add(CustomAccessibilityAction(earlier) { onMove(-1); true })
                        if (index < count - 1) add(CustomAccessibilityAction(later) { onMove(1); true })
                    }
                },
                Alignment.Center,
            ) { Icon(PageIcons.Grip, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** Dove sta la pagina nel riquadro e dove sta l'immagine sulla pagina, in punti dello schermo. */
internal class PaperLayout(val paper: Rect, val image: Rect)

/** La pagina nel riquadro [box]: il foglio con le sue proporzioni e l'immagine al suo posto, coi margini, come nel PDF. */
internal fun placeOf(shown: PagePreviews.Shown, setup: SheetSetup, scan: Boolean): PhotoPlace {
    val photo = shown.photo
    if (photo != null) return PageRender.size(photo[0], photo[1], shown.turn, shown.look, setup.side(scan)).let { (w, h) -> setup.place(scan, w, h) }
    // misure che non si sanno: si suppone che la foto arrivi al lato della qualità
    val grow = setup.side(scan).toFloat() / maxOf(shown.width, shown.height)
    return setup.place(scan, (shown.width * grow).roundToInt().coerceAtLeast(1), (shown.height * grow).roundToInt().coerceAtLeast(1))
}

internal fun paperLayout(shown: PagePreviews.Shown, setup: SheetSetup, scan: Boolean, box: Size): PaperLayout {
    val at = placeOf(shown, setup, scan)
    val scale = minOf(box.width / at.pageWidth, box.height / at.pageHeight)
    val pw = at.pageWidth * scale
    val ph = at.pageHeight * scale
    val left = (box.width - pw) / 2
    val top = (box.height - ph) / 2
    // nel PDF y va dal basso
    val image = Rect(left + at.x * scale, top + (at.pageHeight - at.y - at.height) * scale, left + (at.x + at.width) * scale, top + (at.pageHeight - at.y) * scale)
    return PaperLayout(Rect(left, top, left + pw, top + ph), image)
}

internal fun DrawScope.drawPaper(shown: PagePreviews.Shown, layout: PaperLayout) {
    drawRect(Color.White, layout.paper.topLeft, layout.paper.size)
    drawImage(
        shown.image, IntOffset.Zero, IntSize(shown.image.width, shown.image.height), IntOffset(layout.image.left.roundToInt(), layout.image.top.roundToInt()),
        IntSize(layout.image.width.roundToInt().coerceAtLeast(1), layout.image.height.roundToInt().coerceAtLeast(1)), filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium,
    )
}

@Composable
internal fun PagePaper(shown: PagePreviews.Shown, setup: SheetSetup, scan: Boolean, modifier: Modifier) = Canvas(modifier) { drawPaper(shown, paperLayout(shown, setup, scan, size)) }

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
