package net.maxeo.casadoc.ui

import net.maxeo.casadoc.audio.sound
import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import net.maxeo.casadoc.ui.window.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import net.maxeo.casadoc.CasadocApp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.PdfLocks
import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.leavesTraces
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.format.ManifestItem
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ocr.OcrStore
import net.maxeo.casadoc.pdf.AndroidPdfText
import net.maxeo.casadoc.pdf.Area
import net.maxeo.casadoc.pdf.FieldKind
import net.maxeo.casadoc.pdf.FieldNames
import net.maxeo.casadoc.pdf.FormBox
import net.maxeo.casadoc.pdf.FormField
import net.maxeo.casadoc.pdf.FormNames
import net.maxeo.casadoc.pdf.FormSteps
import net.maxeo.casadoc.pdf.PdfForm
import net.maxeo.casadoc.pdf.PdfPages
import net.maxeo.casadoc.pdf.PdfSearch
import net.maxeo.casadoc.pdf.PdfText
import net.maxeo.casadoc.pdf.PdfTooLongException
import net.maxeo.casadoc.pdf.PdfWindows
import net.maxeo.casadoc.pdf.SearchStep
import net.maxeo.casadoc.pdf.heavyPdf
import net.maxeo.casadoc.ui.pdf.PasswordDialog
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlin.concurrent.withLock

/** Un PDF aperto, o perché non si apre. */
private class OpenedPdf(val pages: PdfPages?, val problem: UiText?, val source: Content? = null)

private enum class PdfPanel { NONE, PAGES, SEARCH, TEXT, INFO }

private class Hit(val page: Int, val areas: List<Area>)

/** I risultati di una ricerca in un PDF molto lungo, in ordine di pagina, mentre arrivano; [done] sono le pagine guardate. */
private class LongSearch(val hits: List<Hit> = emptyList(), val done: Int = 0, val going: Boolean = true, val problem: UiText? = null) {
    val stopped get() = hits.size >= PdfSearch.MAX

    /** Dove vanno i risultati della pagina [page]. */
    fun place(page: Int) = hits.binarySearch { if (it.page < page) -1 else 1 }.let { -it - 1 }

    fun with(step: SearchStep): LongSearch {
        val new = step.areas.take(PdfSearch.MAX - hits.size).map { Hit(step.page, it) }
        val all = if (new.isEmpty()) hits else place(step.page).let { hits.subList(0, it) + new + hits.subList(it, hits.size) }
        return LongSearch(all, step.done, all.size < PdfSearch.MAX)
    }

    fun end(problem: UiText? = null) = LongSearch(hits, done, false, problem)

    @Composable
    fun words(at: Int, count: Int): String {
        val where = if (hits.isEmpty()) null else stringResource(R.string.common_position, at + 1, hits.size)
        val how = when {
            problem != null -> problem.toString()
            stopped -> stringResource(R.string.pdf_search_stopped, PdfSearch.MAX)
            !going -> if (hits.isEmpty()) stringResource(R.string.common_not_found) else null
            else -> stringResource(if (hits.isEmpty()) R.string.pdf_search_long else R.string.pdf_search_going) + " " + stringResource(R.string.audio_page_of, maxOf(1, done), count)
        }
        return listOfNotNull(where, how).joinToString("\n")
    }
}

/** Oltre quanti caratteri il testo di un PDF non si tiene tutto in memoria: ognuno, con la sua posizione, ne prende una ventina di byte. */
private fun textLimit(context: Context) = if (context.getSystemService(ActivityManager::class.java).memoryClass >= 192) 2_000_000 else 1_000_000

/** Un PDF a schermo intero, una pagina alla volta. Le modifiche ([edit]) si aprono dalla barra in basso; i campi di un modulo ([fill])
 *  si compilano subito, uno alla volta in un riquadro in basso, col campo acceso sul foglio. Le une e gli altri solo se [editable]. Con [search] si apre già cercandolo; con [guided] si è qui per
 *  compilare e firmare: la barra comincia da lì, e un modulo si apre sul primo campo. [info] mostra le informazioni del file, con in più
 *  quelle del PDF. Con [reading] si è qui per ascoltarlo o, se è vero, per salvarlo come audio: chiusa la lettura si va via.
 *  Se è protetto si chiede la password, e da lì in poi si guarda la copia in chiaro che ne tiene [locks]: fuori di qui va sempre [content].
 *  Di un contenuto senza file si guarda e si cerca soltanto: il resto passa da copie sul disco. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PdfViewer(locks: PdfLocks, item: ManifestItem, content: Content, actions: List<MenuAction>, onShare: () -> Unit, say: (UiText) -> Unit, editable: Boolean,
              edit: PdfEdit?, onEdit: (PdfEdit?) -> Unit, onSave: (PdfEdit) -> Unit,
              fill: PdfFill?, onFill: (PdfFill?) -> Unit, onSaveFill: (PdfFill) -> Unit, onClose: () -> Unit, copied: MutableState<CopiedSignature?> = remember { mutableStateOf(null) }, search: String? = null, reading: Boolean? = null,
              guided: Boolean = false, info: (@Composable (List<Pair<String, String>>, () -> Unit) -> Unit)? = null) {
    val context = LocalContext.current
    val file = content.file.takeIf { content.leavesTraces }
    val canEdit = editable && file != null
    val lock = file?.let(locks::of)
    val open = lock?.open
    val readable = open?.copy?.content() ?: content
    // gli appoggi di un PDF protetto dicono quello che c'è scritto: si buttano con la copia
    val temporary = lock?.folder ?: WorkFiles.folder("pdf")
    DisposableEffect(file) {
        file?.let(locks::show)
        onDispose { if (file != null) locks.hide(file, (context as? Activity)?.isChangingConfigurations == true) }
    }
    // il modulo si cerca a pagina già aperta: per un PDF grande ci vuole un po'
    val form by produceState<PdfForm?>(null, readable, canEdit) {
        if (!canEdit) return@produceState
        val folder = File(temporary, "form/${UUID.randomUUID()}")
        try {
            value = withContext(Dispatchers.IO) {
                PDFBoxResourceLoader.init(context.applicationContext)
                folder.mkdirs()
                try {
                    // cercarlo con pdfbox costa tempo e memoria: se il PDF è troppo lungo, o se Android sa già che non c'è, no
                    if (AndroidPdfText.mayHaveForm(readable, context.applicationContext)) heavyPdf.withLock {
                        ensureActive()
                        PdfForm.read(readable, folder)
                    } else null
                } catch (e: Exception) {
                    null
                } catch (e: OutOfMemoryError) {
                    null
                } catch (e: StackOverflowError) {
                    null
                }
            }
            awaitCancellation()
        } finally {
            withContext(Dispatchers.IO + NonCancellable) { folder.deleteRecursively() }
        }
    }
    val source = form?.bare?.takeIf { edit?.kept == true } ?: form?.shown ?: readable
    val opened by produceState<OpenedPdf?>(null, source) {
        value = withContext(Dispatchers.IO) {
            try {
                PdfPages(source, context.applicationContext).let { if (it.count > 0) OpenedPdf(it, null, source) else OpenedPdf(null, UiText(R.string.pdf_no_pages)) }
            } catch (e: SecurityException) {
                if (file != null) withContext(Dispatchers.Main) { locks.ask(file) }
                OpenedPdf(null, if (file == null) UiText(R.string.common_password_protected) else null)
            } catch (e: Exception) {
                OpenedPdf(null, UiText(R.string.pdf_damaged))
            }
        }
    }
    val pages = opened?.pages
    DisposableEffect(pages) { onDispose { pages?.close() } }
    var savingForm by rememberSaveable { mutableStateOf(false) }
    if (pages != null && edit != null) {
        PdfEditor(pages, edit, copied, say, { onEdit(null) }) { if (form != null) savingForm = true else onSave(edit) }
        if (savingForm) SaveFormDialog({ savingForm = false }) {
            edit.flat = it
            onSave(edit)
        }
        return
    }

    var bars by rememberSaveable { mutableStateOf(true) }
    var panel by rememberSaveable { mutableStateOf(if (reading == true) PdfPanel.TEXT else if (search == null) PdfPanel.NONE else PdfPanel.SEARCH) }
    // si legge ad alta voce: sulle pagine o, se si è scelto così o lì non si può, come solo testo
    var aloud by rememberSaveable { mutableStateOf(reading == false) }
    var there by rememberSaveable { mutableStateOf(false) }
    // «Leggi ad alta voce» sul testo scelto: da dove, finché la voce non comincia
    var readFrom by remember { mutableStateOf<Pair<Int, Offset>?>(null) }
    var query by rememberSaveable { mutableStateOf(search.orEmpty()) }
    var at by rememberSaveable { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val app = context.applicationContext as CasadocApp
    val speech = context.sound().speech
    val settings = app.settings
    val pager = rememberPagerState { pages?.count ?: 0 }
    val list = rememberLazyListState()
    val scroll = remember(list) { PdfScrollState(list) }
    val sideways = rememberPagerSight(pager)
    val sight = if (settings.pdfDown) scroll else sideways
    val page = if (settings.pdfDown) scroll.page else pager.currentPage
    suspend fun goTo(index: Int) = if (settings.pdfDown) scroll.goTo(index) else pager.scrollToPage(index)
    var boxes by rememberSaveable { mutableStateOf(true) }
    fun refused(allowed: Boolean?) = (allowed == false).also { if (it) say(UiText(R.string.pdftools_owner_needed)) }
    val steps = remember(form) { form?.let { FormSteps.all(it.boxes) }.orEmpty() }
    // il campo che si sta compilando in basso, -1 se nessuno, e quante volte si è voluta la tastiera
    var current by rememberSaveable { mutableIntStateOf(-1) }
    var asked by remember { mutableIntStateOf(0) }
    var signing by rememberSaveable { mutableStateOf(false) }
    val step = steps.getOrNull(current)
    // il nome dei campi è scritto sul foglio: si cerca nel PDF di partenza, che i valori non li ha stampati
    val names by produceState<FormNames?>(null, readable, steps) {
        if (steps.isEmpty()) return@produceState
        value = withContext(Dispatchers.IO) {
            val pages = try {
                heavyPdf.withLock { PdfText.pages(readable, temporary, steps.flatMap { s -> s.boxes.map { it.page } }.toSet()) }
            } catch (e: Exception) {
                emptyMap()
            } catch (e: OutOfMemoryError) {
                emptyMap()
            } catch (e: StackOverflowError) {
                emptyMap()
            }
            FieldNames.of(steps, pages)
        }
    }
    var arrived by rememberSaveable { mutableStateOf(!guided) }
    var hint by rememberSaveable { mutableStateOf(false) }
    var leaving by rememberSaveable { mutableStateOf(false) }
    val filling = fill?.changed == true
    fun close() {
        if (filling) leaving = true else {
            // un campo aperto e lasciato com'era non è una modifica
            if (fill != null) onFill(null)
            onClose()
        }
    }
    fun silence() = if (reading != null) close() else {
        aloud = false
        if (panel == PdfPanel.TEXT) panel = PdfPanel.NONE else Unit
    }
    // il testo scelto tenendo premuto, e dove si è premuto se lo si deve ancora leggere
    var picked by remember(readable) { mutableStateOf<PickedText?>(null) }
    var pressed by remember(readable) { mutableStateOf<Pair<Int, Offset>?>(null) }
    BackHandler {
        when {
            picked != null && panel == PdfPanel.NONE -> picked = null
            step != null && panel == PdfPanel.NONE && !aloud -> current = -1
            panel != PdfPanel.NONE && panel != PdfPanel.TEXT -> panel = PdfPanel.NONE
            aloud || panel == PdfPanel.TEXT -> silence()
            else -> close()
        }
    }

    if (signing && step != null) {
        SignaturePad((fill?.signatures?.get(step.field.name) ?: step.field.ink)?.raw.orEmpty(), { signing = false }) {
            (fill ?: PdfFill(item.id).also(onFill)).signatures[step.field.name] = it
            signing = false
        }
        return
    }
    fun boxAt(page: Int, at: Offset) = form?.boxes.orEmpty().filter { it.page == page && at.x in it.area.left - 0.01f..it.area.right + 0.01f && at.y in it.area.top - 0.007f..it.area.bottom + 0.007f }
            .minByOrNull { kotlin.math.hypot((it.area.left + it.area.right) / 2 - at.x, (it.area.top + it.area.bottom) / 2 - at.y) }
    fun signatureIn(field: FormField) = (fill?.signatures?.get(field.name) ?: field.ink)?.takeIf { it.signature != null }
    var held by remember { mutableStateOf<FormField?>(null) }
    fun go(index: Int) {
        if (refused(open?.access?.fill)) return
        boxes = true
        bars = true
        current = index
        asked++
    }
    fun go(box: FormBox) = go(steps.indexOfFirst { it.field === box.field })
    fun touch(page: Int, at: Offset): Boolean {
        val box = boxAt(page, at) ?: return false
        if (refused(open?.access?.fill)) return true
        val field = box.field
        val state = fill ?: PdfFill(item.id).also(onFill)
        when (field.kind) {
            FieldKind.CHECK -> state.set(field, if (state.valueOf(field) == box.option) PdfForm.OFF else box.option)
            FieldKind.RADIO -> state.set(field, box.option)
            else -> Unit
        }
        go(box)
        return true
    }
    fun change(sign: Boolean = false, write: Boolean = false) {
        if (refused(open?.access?.edit)) return
        if (filling) say(UiText(R.string.pdf_save_first))
        else onEdit(PdfEdit(item.id, pages!!.count, page).apply {
            signFirst = sign
            writeFirst = write
            form?.let { restore(it.inks) }
        })
    }
    // se il modulo ha già il posto della firma, o un campo vuoto, si va lì
    fun sign() = form?.let { FormSteps.toSign(it.boxes, it.boxes.map { box -> box.field }.filter { field -> signatureIn(field) != null }.map { field -> field.name }.toSet()) }?.let {
        go(it)
        signing = open?.access?.fill != false
    } ?: change(sign = true)
    fun write() = form?.let { FormSteps.toWrite(it.boxes, fill?.values.orEmpty()) }?.let(::go) ?: change(write = true)
    LaunchedEffect(form, opened) {
        val f = form ?: return@LaunchedEffect
        // i valori stampati fanno riaprire le pagine: si aspetta che siano quelle
        if (arrived || pages == null || opened?.source != (f.shown ?: readable)) return@LaunchedEffect
        arrived = true
        hint = true
        // un modulo che non si può compilare si guarda e basta
        if (open?.access?.fill != false) go(0)
    }
    val compiling = step != null && panel == PdfPanel.NONE && !aloud && pages != null
    // il campo resta in vista anche quando arriva la tastiera, o si gira il telefono
    LaunchedEffect(step, compiling, pages, settings.pdfDown) {
        val box = step?.box?.takeIf { compiling } ?: return@LaunchedEffect
        // con la scritta che ha sopra
        val area = box.area.let { Area(it.left, (it.top - 0.03f).coerceAtLeast(0f), it.right, it.bottom) }
        snapshotFlow { if (settings.pdfDown) list.layoutInfo.viewportSize else sideways.zooms[box.page]?.size }.collectLatest {
            // finché la tastiera sale lo spazio cambia di continuo
            delay(60)
            if (!settings.pdfDown) sideways.approach(box.page, area)
            else {
                if (list.layoutInfo.visibleItemsInfo.none { it.index == box.page }) scroll.goTo(box.page)
                snapshotFlow { list.layoutInfo.visibleItemsInfo.any { it.index == box.page } }.first { it }
                if (!scroll.sees(box.page, area)) scroll.show(box.page, area, area)
            }
        }
    }
    // il testo si legge a pagina già aperta, subito se serve
    var wantsText by rememberSaveable { mutableStateOf(false) }
    if (panel == PdfPanel.SEARCH || panel == PdfPanel.TEXT || panel == PdfPanel.INFO || aloud) wantsText = true
    LaunchedEffect(pages) {
        if (pages == null || !settings.readScans) return@LaunchedEffect
        delay(500)
        wantsText = true
    }
    val count = pages?.count
    val windows = remember(readable, count) { count?.let { PdfWindows(readable, context, temporary, it, textLimit(context), locked = lock != null) } }
    // quante pagine per volta si leggono di un PDF molto lungo, di cui il testo intero non starebbe in memoria; null se si legge tutto
    var group by remember(readable) { mutableStateOf<Int?>(null) }
    val plain by key(readable) { produceState<ReadText?>(null, wantsText, windows, opened?.problem, group?.let { page / it }) {
        val old = value
        if (!wantsText || old != null && old.text?.window?.contains(page) != false) return@produceState
        if (windows == null) {
            if (opened?.problem != null) value = ReadText(null)
            return@produceState
        }
        // sfogliando si aspetta di essersi fermati
        if (old != null) delay(700)
        value = withContext(Dispatchers.IO) {
            try {
                ReadText(windows.read(page) { ensureActive() })
            } catch (e: CancellationException) {
                throw e
            } catch (e: PdfTooLongException) {
                ReadText(null, tooLong = true)
            } catch (e: Exception) {
                ReadText(null)
            } catch (e: OutOfMemoryError) {
                ReadText(null, tooLong = true)
            } catch (e: StackOverflowError) {
                ReadText(null)
            }
        }
        group = windows.size
    } }
    // le pagine che sono immagini prendono il testo dal riconoscimento; da qui in poi non si sa da dove viene
    val ocr = if (file == null) null else readable.file?.let { rememberPdfOcr(it, plain?.text, lock?.recognized) }
    val read = if (ocr == null) plain else remember(ocr.ready, ocr.text) { if (ocr.ready) ReadText(ocr.text) else null }
    // le scansioni si riconoscono da sole, a meno che non lo si sia fermato
    var stopped by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(ocr, ocr?.ready) { if (ocr != null && ocr.ready && !stopped && settings.readScans) ocr.start(page) }
    val scanning = scanning(read?.text, ocr)
    val long = group?.takeIf { windows != null }?.let { LongPdf(stringResource(R.string.pdf_long, it), copyFrom(speech, windows!!.count)) }
    // riconosciute altre pagine su richiesta, il testo da ascoltare si rifà; se la voce sta leggendo no
    var redo by remember { mutableIntStateOf(0) }
    val spoken = if (file == null || !aloud && panel != PdfPanel.TEXT) null
        else if (long == null) rememberSpokenPdf(file, lock != null, read?.text, scanning)
        else rememberSpokenWindows(file, windows!!, read?.text != null && !scanning, redo, page) { range ->
            lock?.recognized?.filterKeys { it in range } ?: try {
                app.ocr.read(OcrStore.key(file), range)
            } catch (e: IOException) {
                emptyMap()
            }
        }
    val hasSpoken by rememberUpdatedState(spoken != null)
    if (long != null && ocr != null) LaunchedEffect(ocr) {
        snapshotFlow { ocr.progress != null }.drop(1).collect { if (!it && hasSpoken && !speech.state.value.playing) redo++ }
    }
    if (spoken != null) SpeechSession(spoken.document, item.title, page, 0.0)
    // sulle pagine si legge solo un testo di cui si sa dov'è; intanto che lo si prepara si aspetta lì
    val unplaced = if (long != null && spoken != null) !spoken.placed else read != null && (read.text == null || (if (scanning) ocr?.progress == null else read.text?.pages?.none { it.placed } != false))
    val textOnly = panel == PdfPanel.TEXT || aloud && (settings.readAsText || unplaced)
    val inPlace = aloud && !textOnly && pages != null
    val listening = rememberPdfListening(spoken.takeIf { inPlace }, speech, sight, there) { readFrom.also { readFrom = null } }
    val menu = remember(spoken, long == null) { SpeechMenu(item.title, spoken?.document, speech, say, long?.copy) }
    val typing = WindowInsets.isImeVisible
    val docked = compiling || inPlace && !typing
    val density = LocalDensity.current
    val room = with(density) { (LocalWindowInfo.current.containerSize.height - WindowInsets.ime.getBottom(this)).toDp() }
    val low = room < 440.dp
    // di traverso con la tastiera aperta la testata lascerebbe al foglio una striscia
    val topless = compiling && low && typing
    val touched = LocalHapticFeedback.current
    LaunchedEffect(pressed, read, docked, panel) {
        if (docked || panel != PdfPanel.NONE) {
            picked = null
            pressed = null
            return@LaunchedEffect
        }
        val (i, at) = pressed ?: return@LaunchedEffect
        val text = read?.text
        val on = text?.pages?.getOrNull(i)
        // per un PDF grande ci vuole un po'
        if (read == null || text != null && on?.read == false) {
            delay(500)
            return@LaunchedEffect say(UiText(R.string.pdf_reading_text))
        }
        if (on == null) {
            pressed = null
            return@LaunchedEffect say(UiText(R.string.pdf_text_unreadable))
        }
        val ratio = withContext(Dispatchers.IO) { pages?.size(i) }?.let { it.height.toFloat() / it.width } ?: PdfScrollState.A4
        val word = withContext(Dispatchers.Default) { if (on.placed) on.word(at.x, at.y, ratio) else null }
        if (word != null) {
            touched.performHapticFeedback(HapticFeedbackType.LongPress)
            picked = PickedText(i, word.first, word.last + 1)
        } else if (!on.placed) say(UiText(R.string.pdf_no_text_here))
        pressed = null
    }
    LightSystemIcons(!textOnly && panel != PdfPanel.PAGES, !textOnly && panel != PdfPanel.PAGES && !docked)
    // aumenta quando la pagina deve andare al risultato
    var jump by remember { mutableIntStateOf(0) }
    var searched by remember { mutableStateOf("") }
    val near by produceState<List<Hit>?>(null, read, query, panel) {
        // se è solo arrivato altro testo si resta sul risultato di prima
        val old = if (query == searched && panel == PdfPanel.SEARCH) value?.getOrNull(at) else null
        if (old == null) value = null
        val text = read?.text
        if (panel != PdfPanel.SEARCH || text == null || text.window != null || query.isBlank()) return@produceState
        if (old == null) delay(200)
        val found = withContext(Dispatchers.Default) { text.pages.flatMapIndexed { i, p -> p.find(query).map { Hit(i, it) } } }
        // si parte dalla pagina che si sta guardando
        at = found.indexOfFirst { if (old == null) it.page >= page else it.page == old.page && it.areas[0].left == old.areas[0].left && it.areas[0].top == old.areas[0].top }.coerceAtLeast(0)
        value = found
        searched = query
        if (old == null) jump++
    }
    // in un PDF molto lungo si cerca pagina per pagina, tenendo solo i risultati
    var far by remember { mutableStateOf<LongSearch?>(null) }
    LaunchedEffect(windows, long == null, query, panel) {
        far = null
        if (long == null || windows == null || panel != PdfPanel.SEARCH || query.isBlank()) return@LaunchedEffect
        delay(200)
        var now = LongSearch()
        at = 0
        far = now
        try {
            PdfSearch.search(readable, context.applicationContext, temporary, query, page, windows.count) { ocr?.takeIf { o -> o.recognized(it) }?.text?.pages?.getOrNull(it) }.takeWhile { !now.stopped }.collect { step ->
                val before = now.hits.size
                // chi sta guardando un risultato ci resta, anche se ne arrivano da pagine prima
                val place = now.place(step.page)
                now = now.with(step)
                if (before > 0 && place <= at) at += now.hits.size - before
                far = now
                if (before == 0 && now.hits.isNotEmpty()) jump++
            }
            far = now.end()
        } catch (e: CancellationException) {
            throw e
        } catch (e: PdfTooLongException) {
            far = now.end(UiText(R.string.pdf_search_too_long))
        } catch (e: Exception) {
            // il file intanto è sparito, o è rovinato
            far = now.end(UiText(R.string.pdf_text_unreadable))
        }
    }
    val hits = if (long == null) near else far?.hits
    val hit = hits?.getOrNull(at)
    LaunchedEffect(jump) {
        if (hit == null) return@LaunchedEffect
        listening?.leave()
        if (hit.page != page) goTo(hit.page)
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF202124)).clickable(remember { MutableInteractionSource() }, null) { }) { Box(Modifier.weight(1f).fillMaxWidth().then(if (docked) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier)) {
        var zoomed by remember { mutableStateOf(false) }
        // la barra in basso può andare su due righe
        var barHeight by remember { mutableStateOf(0.dp) }
        fun DrawScope.above(i: Int) {
            for (h in hits.orEmpty()) if (h.page == i) for (a in h.areas) drawRect(if (h === hit) Color(0xFFFF9F40) else Color(0xFFFFE850),
                Offset(a.left * size.width, a.top * size.height), Size((a.right - a.left) * size.width, (a.bottom - a.top) * size.height), blendMode = BlendMode.Multiply)
            listening?.apply { draw(i) }
            picked?.takeIf { it.page == i }?.let { p -> read?.text?.pages?.getOrNull(i)?.areas(p.from, p.to) }?.forEach { a ->
                drawRect(PICKED, Offset(a.left * size.width, a.top * size.height), Size((a.right - a.left) * size.width, (a.bottom - a.top) * size.height), blendMode = BlendMode.Multiply)
            }
            form?.let { drawForm(it, i, fill, boxes, size, step?.field?.takeIf { compiling }) }
        }
        fun hold(i: Int, at: Offset) {
            val field = boxAt(i, at)?.field?.takeIf { boxes && it.kind == FieldKind.SIGNATURE }
            if (field == null) {
                wantsText = true
                pressed = i to at
                return
            }
            if (open?.access?.fill == false) return
            if (signatureIn(field) != null || copied.value != null) held = field
        }
        // i gesti tengono la prima funzione che ricevono: l'ascolto comincia dopo
        val heard by rememberUpdatedState(listening)
        fun tap(i: Int?, at: Offset) {
            pressed = null
            if (picked != null) {
                picked = null
                return
            }
            if (i != null && (boxes && touch(i, at) || heard?.tapped(i, at) == true)) return
            if (compiling) current = -1 else bars = !bars
        }
        if (pages != null && settings.pdfDown) {
            val edges = WindowInsets.safeDrawing.asPaddingValues()
            PdfScroll(pages, item.title, scroll, PaddingValues(top = edges.calculateTopPadding() + if (topless) 4.dp else 56.dp, bottom = if (docked) 12.dp else maxOf(edges.calculateBottomPadding() + 72.dp, barHeight + 12.dp)), { above(it) }, ::hold) { i, at -> tap(i, at) }
        } else if (pages != null) HorizontalPager(pager, Modifier.fillMaxSize()
            // in lettura le barre restano: la pagina sta fra loro
            .then(if (docked) Modifier.windowInsetsPadding(topInsets()).padding(top = if (topless) 4.dp else 56.dp) else Modifier), userScrollEnabled = !zoomed) { i ->
            val current = pager.settledPage == i
            val zoom = remember { ZoomState() }
            // quella che si guarda è fitta quanto lo schermo, le vicine meno
            val sharp = rememberSharpSide(pages, i, zoom.size)
            val picture by rememberPage(pages, i, if (current) sharp else minOf(sharp, PdfTiles.NEAR))
            picture?.bitmap?.let { zoom.finest = 4000f / maxOf(it.width, it.height) }
            val details = remember(pages) { PdfDetails(pages) }
            if (current) LaunchedEffect(details, i) { details.follow(i, { zoom.spot() }) { picture?.bitmap?.let { maxOf(it.width, it.height) } ?: 0 } }
            DisposableEffect(i) {
                sideways.zooms[i] = zoom
                onDispose { sideways.zooms.remove(i, zoom) }
            }
            ZoomablePicture(picture, stringResource(R.string.pdf_page_named, i + 1, item.title), stringResource(R.string.pdf_page_unreadable), current, { zoomed = it }, { size ->
                withSize(size) {
                    with(details) { draw(i) }
                    above(i)
                }
            }, { point -> if (point != null) hold(i, point) }, zoom) { point -> tap(if (point == null) null else i, point ?: Offset.Zero) }
        } else Box(Modifier.fillMaxSize().padding(32.dp), Alignment.Center) {
            val problem = lock?.failed ?: opened?.problem
            if (problem == null) CircularProgressIndicator(color = Color.White)
            else Text(problem.toString(), color = Color.White, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        }
        picked?.let { p ->
            read?.text?.pages?.getOrNull(p.page)?.let { text ->
                val spot = { if (settings.pdfDown) scroll.spot(p.page) else sideways.zooms[p.page]?.takeIf { pager.settledPage == p.page && !pager.isScrollInProgress }?.spot() }
                PdfHandles(text, p, spot) { picked = it }
                PickedMenu(text, p, spot, 88.dp, if (bars) barHeight else 32.dp, {
                    try {
                        copyText(context, text.text.substring(p.from, p.to).trim())
                        say(UiText(R.string.audio_text_copied))
                        picked = null
                    } catch (e: RuntimeException) {
                        // oltre circa un megabyte gli appunti di Android non lo accettano
                        say(UiText(R.string.audio_text_too_long))
                    }
                }, { picked = p.copy(from = 0, to = text.text.length) }, if (file == null) null else { {
                    text.areas(p.from, p.to).firstOrNull()?.let { a ->
                        // la voce parte da qui, sulle pagine
                        readFrom = p.page to Offset(a.left, (a.top + a.bottom) / 2)
                        settings.readAsText(false)
                        picked = null
                        bars = true
                        there = false
                        aloud = true
                    }
                } })
            }
        }
        val bar = Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.88f))
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            if (panel == PdfPanel.SEARCH) {
                val focus = remember { FocusRequester() }
                // arrivando con la parola già scritta la tastiera coprirebbe il risultato
                LaunchedEffect(Unit) { if (query.isEmpty() || query != search) focus.requestFocus() }
                Row(bar.windowInsetsPadding(topInsets()).padding(4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                    IconAction(Icons.Back, stringResource(R.string.common_close_search)) { panel = PdfPanel.NONE }
                    SearchField(query, { query = it }, stringResource(R.string.pdf_search), Modifier.weight(1f).padding(end = 8.dp).focusRequester(focus))
                }
                Row(bar.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    val all = hits
                    val searching = far?.takeIf { long != null }
                    Text(when {
                        searching != null -> searching.words(at, windows!!.count)
                        long != null -> stringResource(R.string.common_search_type)
                        read == null -> stringResource(R.string.pdf_reading_text)
                        read.tooLong -> stringResource(R.string.pdf_search_too_long)
                        read.text == null -> stringResource(R.string.pdf_text_unreadable)
                        ocr?.progress != null && hits.isNullOrEmpty() -> ocr.progress.let { p -> if (p == null || p.second == 1) stringResource(R.string.ocr_running) else stringResource(R.string.pdf_recognizing, p.first, p.second) }
                        read.text?.isBlank == true && ocr?.left == 0 -> stringResource(R.string.pdf_nothing_to_search)
                        read.text?.isBlank == true -> stringResource(R.string.pdf_images_only)
                        query.isBlank() -> stringResource(R.string.common_search_type)
                        all == null -> stringResource(R.string.common_searching)
                        all.isEmpty() -> stringResource(R.string.common_not_found)
                        else -> stringResource(R.string.common_position, at + 1, all.size)
                    }, Modifier.weight(1f).padding(12.dp), style = MaterialTheme.typography.bodyLarge)
                    if (all != null && all.size > 1) {
                        IconAction(Icons.Up, stringResource(R.string.common_result_previous)) {
                            at = (at + all.size - 1) % all.size
                            jump++
                        }
                        IconAction(Icons.Down, stringResource(R.string.common_result_next)) {
                            at = (at + 1) % all.size
                            jump++
                        }
                    }
                }
            } else {
                if (inPlace) {
                    if (bars) Row(bar.windowInsetsPadding(topInsets()).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconAction(Icons.Back, stringResource(R.string.pdf_back_to_page), onClick = ::silence)
                        Text(item.title, Modifier.weight(1f).padding(horizontal = 4.dp), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        IconAction(Icons.Search, stringResource(R.string.common_search)) { panel = PdfPanel.SEARCH }
                        menu.Buttons()
                        OverflowMenu(stringResource(R.string.common_more), listOf(MenuAction(Icons.Letter, stringResource(R.string.pdf_text_only)) { settings.readAsText(true) }) + menu.actions())
                    }
                } else if ((bars || pages == null) && !topless) Column { Row(bar.windowInsetsPadding(topInsets()).padding(4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                    IconAction(Icons.Back, stringResource(R.string.common_back), onClick = ::close)
                    Text(item.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (pages != null && pages.count > 1) Text(stringResource(R.string.common_position, page + 1, pages.count), style = MaterialTheme.typography.labelLarge)
                    if (filling) Button({
                        current = -1
                        // chi può solo compilare non può cambiare le pagine: resta un modulo
                        if (open?.access?.edit != false) savingForm = true else fill?.let(onSaveFill)
                    }) { Text(stringResource(R.string.common_save)) }
                    else IconAction(Icons.Share, stringResource(R.string.common_share), onClick = onShare)
                    OverflowMenu(stringResource(R.string.common_more), menuGroups(buildList {
                        if (pages != null) {
                            if (file != null) add(MenuAction(Icons.Wave, stringResource(R.string.viewer_read_aloud)) {
                                there = false
                                readFrom = null
                                aloud = true
                            })
                            // nella barra di chi compila non c'è posto
                            if (guided) {
                                add(MenuAction(Icons.Letter, stringResource(R.string.pdf_text_only)) { panel = PdfPanel.TEXT })
                                add(MenuAction(Icons.Edit, stringResource(R.string.common_edit)) { change() })
                            }
                            if (form != null) add(MenuAction(Icons.Grid, if (boxes) stringResource(R.string.pdf_hide_boxes) else stringResource(R.string.pdf_show_boxes)) { boxes = !boxes })
                            if (pages.count > 1) add(MenuAction(Icons.Sort, if (settings.pdfDown) stringResource(R.string.pdf_flip_sideways) else stringResource(R.string.pdf_scroll_down)) {
                                val here = page
                                settings.pdfDown(!settings.pdfDown)
                                scope.launch { goTo(here) }
                            })
                            readable.file?.let { f -> add(MenuAction(Icons.Print, stringResource(R.string.common_print)) { if (!printPdf(context, f, item.title, pages.count)) say(UiText(R.string.common_cannot_print)) }) }
                        }
                    }, actions.filter { !it.danger }, listOf(MenuAction(Icons.Info, stringResource(R.string.common_info)) { panel = PdfPanel.INFO }) + actions.filter { it.danger }))
                }
                    if (long != null && !docked) Banner(Icons.Info, long.notice, Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                }
                if (pages != null && ocr != null && !inPlace) OcrPill(ocr, Modifier.align(Alignment.BottomCenter).padding(start = 16.dp, end = 16.dp, bottom = barHeight + 12.dp)) {
                    stopped = true
                    ocr.cancel()
                }
                if (hint && bars && !filling && pages != null && !docked) FillHint(Modifier.align(Alignment.BottomCenter).padding(start = 16.dp, end = 16.dp, bottom = barHeight + 12.dp))
                val bottom = bar.align(Alignment.BottomCenter).onSizeChanged { barHeight = with(density) { it.height.toDp() } }.navigationBarsPadding()
                if (bars && pages != null && !inPlace && !compiling) ViewerBar(buildList {
                    val signing = MenuAction(Icons.Sign, stringResource(R.string.pdf_signature)) { sign() }
                    if (guided) {
                        add(signing)
                        add(MenuAction(Icons.Letter, stringResource(R.string.pdf_write)) { write() })
                    }
                    if (!guided || pages.count > 1) add(MenuAction(Icons.Grid, stringResource(R.string.pdf_pages)) { panel = PdfPanel.PAGES })
                    add(MenuAction(Icons.Search, stringResource(R.string.common_search)) { panel = PdfPanel.SEARCH })
                    if (!guided) {
                        if (file != null) add(MenuAction(Icons.Letter, stringResource(R.string.pdf_text_only)) { panel = PdfPanel.TEXT })
                        if (canEdit) {
                            add(MenuAction(Icons.Edit, stringResource(R.string.common_edit)) { change() })
                            add(signing)
                        }
                    }
                }, bottom)
            }
        }
        if (listening != null) PdfBackToPlace(listening, sight, speech, Modifier.align(Alignment.BottomCenter)) { scope.launch { listening.back(sight) } }
    }
        if (compiling) FillPanel(steps, current, names, fill, low, asked, FillActions(
            write = { field, text -> (fill ?: PdfFill(item.id).also(onFill)).write(field, text) },
            set = { field, value -> (fill ?: PdfFill(item.id).also(onFill)).set(field, value) },
            sign = { signing = true }, go = ::go, close = { current = -1 }))
        else if (docked) when {
            ocr?.progress != null && scanning -> WaitingDock(null) { OcrProgress(ocr) }
            spoken == null || speech.paragraphs == null -> WaitingDock(null)
            speech.paragraph < 0 -> WaitingDock(stringResource(R.string.audio_no_words))
            else -> SpeechDock(spoken.document, speech, flat = true, menu::openPages)
        }
    }
    if (inPlace) menu.Sheets()
    if (file != null && lock != null && open == null && !lock.known && lock.failed == null)
        PasswordDialog(item.title, lock.password, { lock.password = it }, lock.problem, lock.fraction != null, ::close, lock.fraction) { locks.open(file) }
    held?.let { field ->
        val ink = signatureIn(field)
        SignatureSheet(if (ink == null) null else { { copied.value = CopiedSignature(ink, null) } },
            copied.value?.let { c -> { (fill ?: PdfFill(item.id).also(onFill)).signatures[field.name] = c.ink } }) { held = null }
    }
    if (savingForm) SaveFormDialog({ savingForm = false }) { flat ->
        fill?.let {
            it.flat = flat
            onSaveFill(it)
        }
    }
    if (leaving) ConfirmDialog(stringResource(R.string.common_leave_title), stringResource(R.string.pdf_leave_fill), stringResource(R.string.common_leave), danger = true, { leaving = false }) {
        onFill(null)
        onClose()
    }
    if (textOnly) TextPanel(item.title, spoken, read, ocr, page, say, long, reading == true, if (!aloud || unplaced) null else { {
        there = true
        settings.readAsText(false)
    } }, ::silence)
    when (panel) {
        PdfPanel.PAGES -> if (pages != null) PagesPanel(pages, page, { panel = PdfPanel.NONE }) {
            panel = PdfPanel.NONE
            scope.launch { goTo(it) }
        }
        PdfPanel.INFO -> {
            val facts = pdfFacts(pages?.count, read)
            if (info != null) info(facts) { panel = PdfPanel.NONE } else InfoDialog(item, content.size, facts) { panel = PdfPanel.NONE }
        }
        else -> Unit
    }
}

/** Disegna come se la tela fosse grande [size]. */
private fun DrawScope.withSize(size: Size, draw: DrawScope.() -> Unit) {
    val before = drawContext.size
    drawContext.size = size
    draw()
    drawContext.size = before
}

/** I pulsanti in basso, su due righe se su una qualche nome non ci starebbe intero. */
@Composable
private fun ViewerBar(buttons: List<MenuAction>, modifier: Modifier) = BoxWithConstraints(modifier) {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelMedium
    val widest = with(LocalDensity.current) { buttons.maxOf { measurer.measure(it.label, style, maxLines = 1).size.width }.toDp() }
    val rows = if (widest + 6.dp <= maxWidth / buttons.size) listOf(buttons) else buttons.chunked((buttons.size + 1) / 2)
    Column { for (row in rows) Row { for (b in row) BarButton(b.icon, b.label, color = Color.White, onClick = b.run) } }
}

/** Aprendo un modulo da «Compila e firma»: che cosa fare, finché non si è scritto qualcosa. */
@Composable
private fun FillHint(modifier: Modifier) = Surface(modifier.semantics { liveRegion = LiveRegionMode.Polite }, MaterialTheme.shapes.large, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer) {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Icon(Icons.Edit, null, Modifier.size(20.dp))
        Text(stringResource(R.string.pdf_fill_hint), style = MaterialTheme.typography.bodyMedium)
    }
}

/** Una schermata normale sopra il visore, con la sua testata; [insets] sono i bordi da lasciare liberi. */
@Composable
fun PanelScreen(title: String, onClose: () -> Unit, back: String = stringResource(R.string.pdf_back_to_page), action: @Composable () -> Unit = {}, insets: WindowInsets = WindowInsets.safeDrawing, content: @Composable () -> Unit) =
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        // può aprirsi sopra un visore, che sta sul nero
        LightSystemIcons(false)
        Column(Modifier.fillMaxSize().windowInsetsPadding(insets)) {
            Row(Modifier.fillMaxWidth().padding(4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                IconAction(Icons.Back, back, onClick = onClose)
                Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                action()
            }
            content()
        }
    }

@Composable
private fun PagesPanel(pages: PdfPages, current: Int, onClose: () -> Unit, onPick: (Int) -> Unit) = PanelScreen(stringResource(R.string.pdf_pages), onClose) {
    LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.fillMaxSize(), rememberLazyGridState(current), PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(pages.count) { i ->
            val picture by rememberPage(pages, i, 420)
            Column(Modifier.clickable(onClickLabel = stringResource(R.string.pdf_go_to_page)) { onPick(i) }, Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                val line = if (i == current) Modifier.border(3.dp, MaterialTheme.colorScheme.primary) else Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant)
                Box(Modifier.fillMaxWidth().aspectRatio(0.707f).background(MaterialTheme.colorScheme.surfaceContainerHigh).then(line), Alignment.Center) {
                    picture?.bitmap?.let { Image(it, null, Modifier.fillMaxSize().padding(3.dp), contentScale = ContentScale.Fit) }
                }
                Text("${i + 1}", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
fun Note(text: String) = Box(Modifier.fillMaxSize().padding(32.dp), Alignment.Center) { Text(text, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center) }

/** Quello che si sa di un PDF oltre a nome e peso. */
@Composable
private fun pdfFacts(count: Int?, read: ReadText?): List<Pair<String, String>> {
    val t = read?.text
    return listOfNotNull(
        count?.let { stringResource(R.string.pdf_pages) to "$it" },
        t?.created?.let { stringResource(R.string.pdf_created_on) to Formats.longMoment(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDateTime()) },
        t?.title?.let { stringResource(R.string.common_title) to it }, t?.author?.let { stringResource(R.string.pdf_author) to it }, t?.program?.let { stringResource(R.string.pdf_made_with) to it },
        stringResource(R.string.common_text) to when {
            read == null -> "…"
            t == null -> stringResource(R.string.pdf_text_state_unreadable)
            t.isBlank && t.window == null -> stringResource(R.string.pdf_text_state_images)
            else -> stringResource(R.string.pdf_text_state_ready)
        },
    )
}

@Composable
private fun InfoDialog(item: ManifestItem, size: Long, facts: List<Pair<String, String>>, onClose: () -> Unit) = AlertDialog(onClose,
    confirmButton = { TextButton(onClose) { Text(stringResource(R.string.common_close)) } },
    title = { Text(item.title, style = MaterialTheme.typography.headlineSmall) },
    text = {
        val rows = listOf(stringResource(R.string.common_size) to sizeText(size)) + facts
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(rows) { (name, value) ->
                Column {
                    Text(name, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(value, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    })

/** La pagina disegnata col lato lungo di [side] punti, girata di altri [turn] gradi; mentre se ne prepara una più fitta resta quella di prima. */
@Composable
fun rememberPage(pages: PdfPages, index: Int, side: Int, turn: Int = 0): State<Picture?> {
    val state = remember(pages, index, turn) { mutableStateOf<Picture?>(null) }
    // con 0 non si sa ancora quanto fitta: si aspetta
    LaunchedEffect(state, side) { if (side > 0) state.value = withContext(Dispatchers.IO) { Picture(pages.render(index, side, turn)?.asImageBitmap()) } }
    return state
}
