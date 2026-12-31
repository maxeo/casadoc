package net.maxeo.casadoc.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import net.maxeo.casadoc.ui.window.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ocr.OcrEngine
import net.maxeo.casadoc.ocr.OcrPlan
import net.maxeo.casadoc.ocr.OcrStore
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.pdf.PageText
import net.maxeo.casadoc.pdf.PdfPages
import net.maxeo.casadoc.pdf.PdfText
import java.io.File
import java.io.IOException



private fun store(context: Context) = (context.applicationContext as CasadocApp).ocr

/** Il testo di un PDF, più quello riconosciuto nelle pagine che sono immagini, o in tutte ([whole]) se quello scritto non va bene. Il riconoscimento parte con [start]. */
class PdfOcr(private val context: Context, private val file: File, private val own: PdfText, private val scope: CoroutineScope,
             /** Di un PDF protetto: il testo resta qui, in memoria, e non su disco. */
             private val kept: MutableMap<Int, PageText>? = null) {
    private val images = OcrPlan.missing(own.pages).toSet()
    // di un PDF molto lungo si riconoscono solo pagine lette: delle altre non si sa se servirebbe
    private val readable = own.pages.indices.filter { own.pages[it].read }
    private val missing: Set<Int> get() = if (whole) readable.toSet() else images
    private var key: String? = null

    /** Se si legge il testo riconosciuto anche dove il PDF ha il suo; si cambia con [use]. */
    var whole by mutableStateOf(false)
        private set
    private var job: Job? = null
    private var found by mutableStateOf<Map<Int, PageText>>(emptyMap())
    private var failed by mutableStateOf<Set<Int>>(emptySet())

    /** Falso finché si guarda se le pagine erano già state riconosciute un'altra volta. */
    var ready by mutableStateOf(images.isEmpty())
        private set

    /** A che pagina è (da 1) e quante sono; null se non sta lavorando. */
    var progress by mutableStateOf<Pair<Int, Int>?>(null)
        private set

    /** Com'è andata, appena finito; chi lo dice poi lo toglie. */
    var outcome by mutableStateOf<UiText?>(null)

    val text: PdfText by derivedStateOf { OcrPlan.merge(own, found, whole) }

    /** Se il PDF ha del testo suo, e quindi si può scegliere quale leggere. */
    val hasOwn = images.size < readable.size

    /** Di un PDF molto lungo no: la scelta varrebbe solo per il gruppo di pagine che si sta guardando. */
    val canChoose = hasOwn && own.window == null

    fun isImage(page: Int) = page in images
    /** Quante pagine sono immagini ancora da riconoscere. */
    val left get() = (missing - found.keys).size

    fun recognized(page: Int) = page in found
    fun unreadable(page: Int) = page in failed

    suspend fun load() {
        if (!ready) recall()
        ready = true
    }

    /** Sceglie se leggere il testo scritto nel PDF o quello riconosciuto dalle pagine, che se manca si cerca cominciando da [from]. */
    fun use(whole: Boolean, from: Int) {
        if (whole == this.whole) return
        cancel()
        this.whole = whole
        if (whole) scope.launch {
            if (key == null && found.isEmpty()) recall()
            if (this@PdfOcr.whole) start(from)
        }
    }

    private suspend fun recall() {
        if (kept != null) found = kept.filterKeys { own.pages.getOrNull(it)?.read == true }
        else try {
            withContext(Dispatchers.IO) {
                val name = OcrStore.key(file) { ensureActive() }
                key = name
                found = store(context).read(name, own.window).filterKeys { it in own.pages.indices }
            }
        } catch (e: IOException) {
            // senza chiave si riconosce lo stesso, ma non si conserva
        }
    }

    /** Riconosce le pagine che mancano, cominciando da [from]. */
    fun start(from: Int) {
        val queue = OcrPlan.queue(missing - found.keys, from)
        if (queue.isEmpty()) return
        val before = job
        before?.cancel()
        failed = emptySet()
        outcome = null
        progress = 1 to queue.size
        job = scope.launch {
            // la pagina che si stava leggendo quando si è annullato arriva comunque in fondo
            before?.join()
            withContext(Dispatchers.IO) {
                try {
                    PdfPages(file).use { pages ->
                        OcrEngine(context).use { engine ->
                            queue.forEachIndexed { n, i ->
                                ensureActive()
                                progress = n + 1 to queue.size
                                val page = engine.page(pages, i)
                                ensureActive()
                                if (page == null) failed += i else {
                                    found += i to page
                                    kept?.put(i, page)
                                    key?.let { store(context).write(it, i, page) }
                                }
                            }
                        }
                    }
                } catch (e: IOException) {
                    failed = queue.toSet() - found.keys
                } catch (e: SecurityException) {
                    failed = queue.toSet() - found.keys
                }
            }
            progress = null
            val lost = queue.count { it in failed }
            outcome = when {
                lost == queue.size -> UiText(R.string.ocr_failed)
                queue.all { found[it]?.text.isNullOrBlank() } -> UiText(R.string.ocr_nothing)
                lost > 0 -> UiText.plural(R.plurals.ocr_done_except, lost, lost)
                else -> UiText(R.string.ocr_done)
            }
        }
    }

    fun cancel() {
        job?.cancel()
        progress = null
    }
}

/** Il riconoscimento per [file], quando se ne è letto il testo ([own]); si ferma quando si chiude il visore. */
@Composable
fun rememberPdfOcr(file: File, own: PdfText?, kept: MutableMap<Int, PageText>? = null): PdfOcr? {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val ocr = remember(file, own) { own?.let { PdfOcr(context, file, it, scope, kept) } }
    LaunchedEffect(ocr) { ocr?.load() }
    DisposableEffect(ocr) { onDispose { ocr?.cancel() } }
    return ocr
}

/** Sopra la pagina mentre si riconosce: a che punto è e come fermarlo, poi per poco com'è andata, e sparisce. */
@Composable
fun OcrPill(ocr: PdfOcr, modifier: Modifier, onStop: () -> Unit) {
    val progress = ocr.progress
    val outcome = ocr.outcome
    LaunchedEffect(outcome) {
        if (outcome == null) return@LaunchedEffect
        delay(3500)
        ocr.outcome = null
    }
    // mentre sfuma resta scritto quello che c'era
    var last by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var words by remember { mutableStateOf("") }
    if (progress != null || outcome != null) {
        last = progress
        words = outcome?.toString() ?: stringResource(R.string.ocr_running)
    }
    AnimatedVisibility(progress != null || outcome != null, modifier, fadeIn(), fadeOut()) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.inverseSurface, contentColor = MaterialTheme.colorScheme.inverseOnSurface) {
            Row(Modifier.heightIn(min = 48.dp).padding(start = 16.dp, end = if (last == null) 20.dp else 0.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                val at = last
                if (at == null) Icon(Icons.Letter, null, Modifier.size(20.dp))
                else CircularProgressIndicator({ (at.first - 0.5f) / at.second }, Modifier.size(20.dp), MaterialTheme.colorScheme.inversePrimary, 3.dp, MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.25f))
                Text(words, Modifier.weight(1f, fill = false).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
                if (at != null) {
                    if (at.second > 1) Text(stringResource(R.string.common_position, at.first, at.second), style = MaterialTheme.typography.labelLarge)
                    IconAction(Icons.Close, stringResource(R.string.ocr_stop), onClick = onStop)
                }
            }
        }
    }
}

/** In cima a «Solo testo» mentre si riconosce: a che punto è, e come fermarlo. */
@Composable
fun OcrProgress(ocr: PdfOcr) {
    val (at, total) = ocr.progress ?: return
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.audio_page_of, at, total), Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyLarge)
            TextButton(ocr::cancel) { Text(stringResource(R.string.common_cancel)) }
        }
        LinearProgressIndicator({ (at - 1f) / total }, Modifier.fillMaxWidth())
    }
}

/** Le pagine mentre si riconoscono, o prima: ognuna col suo pulsante; si parte da [page]. */
@Composable
fun ScannedPages(text: PdfText, ocr: PdfOcr, page: Int) = Column {
    OcrOffer(ocr, page)
    OcrProgress(ocr)
    // di un PDF molto lungo ci sono solo le pagine lette, col loro numero vero
    val shown = remember(text) { text.pages.indices.filter { text.pages[it].read } }
    SelectionContainer(Modifier.weight(1f)) {
        LazyColumn(Modifier.fillMaxSize(), rememberLazyListState(if (text.pages.getOrNull(page)?.text.isNullOrBlank()) shown.indexOf(page).coerceAtLeast(0) else 0),
            PaddingValues(start = 20.dp, top = 20.dp, end = 20.dp, bottom = 48.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            items(shown) { i ->
                val p = text.pages[i]
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (text.pages.size > 1) Text(stringResource(R.string.audio_page_number, i + 1), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    OcrNote(ocr, i)
                    if (p.text.isNotBlank()) Text(p.text.trim(), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

/** Sopra un testo: quale leggere, se quello scritto nel PDF o quello riconosciuto, e la proposta di leggere anche le pagine scansionate. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OcrOffer(ocr: PdfOcr, page: Int) {
    if (ocr.canChoose) FlowRow(Modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
        FilterChip(!ocr.whole, { ocr.use(false, page) }, { Text(stringResource(R.string.ocr_source_pdf)) })
        FilterChip(ocr.whole, { ocr.use(true, page) }, { Text(stringResource(R.string.ocr_source_pages)) })
    }
    val left = ocr.left
    if (left > 0 && ocr.hasOwn && ocr.progress == null) Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text(pluralStringResource(R.plurals.ocr_pages_are_images, left, left), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        TextButton({ ocr.start(page) }) { Text(stringResource(R.string.common_recognize_text)) }
    }
}

/** Sopra il testo della pagina [page]: se è un'immagine, il pulsante per riconoscerla o l'avviso che il testo viene da lì. */
@Composable
fun OcrNote(ocr: PdfOcr, page: Int) = DisableSelection {
    if (ocr.isImage(page)) when {
        !ocr.recognized(page) -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (ocr.unreadable(page)) stringResource(R.string.ocr_page_failed) else stringResource(R.string.ocr_page_is_image), style = MaterialTheme.typography.bodyLarge)
            if (ocr.progress == null) Button({ ocr.start(page) }) { Text(stringResource(R.string.common_recognize_text)) }
        }
        ocr.text.pages[page].text.isBlank() -> Text(stringResource(R.string.ocr_page_empty), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        else -> Mistakes()
    } else if (ocr.whole && ocr.recognized(page)) Mistakes()
}

@Composable
private fun Mistakes() = Text(stringResource(R.string.ocr_mistakes), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Il testo letto in una foto; null se non ci si è riusciti. */
private class PhotoText(val text: String?)

/** Il foglio col testo di una foto, da selezionare, copiare o mandare. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoTextSheet(file: File, title: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val read by produceState<PhotoText?>(null, file) { value = withContext(Dispatchers.IO) { PhotoText(photoText(context.applicationContext, file) { ensureActive() }) } }
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(horizontal = 24.dp).navigationBarsPadding(), Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.ocr_photo_text), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            val text = read?.text
            when {
                read == null -> Box(Modifier.fillMaxWidth().heightIn(min = 160.dp), Alignment.Center) { CircularProgressIndicator() }
                text == null -> Text(stringResource(R.string.ocr_photo_unreadable), Modifier.padding(bottom = 24.dp), style = MaterialTheme.typography.bodyLarge)
                text.isBlank() -> Text(stringResource(R.string.ocr_photo_empty), Modifier.padding(bottom = 24.dp), style = MaterialTheme.typography.bodyLarge)
                else -> {
                    Mistakes()
                    SelectionContainer(Modifier.weight(1f, fill = false)) { Text(text, Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodyLarge) }
                    Row(Modifier.padding(bottom = 16.dp), Arrangement.spacedBy(12.dp)) {
                        var copied by remember { mutableStateOf(false) }
                        OutlinedButton({
                            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(title, text))
                            copied = true
                        }) { Text(if (copied) stringResource(R.string.common_copied) else stringResource(R.string.common_copy)) }
                        Button({
                            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
                        }) { Text(stringResource(R.string.common_share)) }
                    }
                }
            }
        }
    }
}

private fun photoText(context: Context, file: File, check: () -> Unit): String? {
    val key = try {
        OcrStore.key(file, check)
    } catch (e: IOException) {
        return null
    }
    store(context).read(key)[0]?.let { return it.text }
    val page = OcrEngine(context).use { it.photo(file) } ?: return null
    // intanto la foto può essere stata chiusa, e anche eliminata
    check()
    store(context).write(key, 0, page)
    return page.text
}
