package net.maxeo.casadoc.ui

import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.audio.Mark
import net.maxeo.casadoc.audio.SpeechReader
import net.maxeo.casadoc.audio.Paragraph
import net.maxeo.casadoc.audio.SpokenDocument
import net.maxeo.casadoc.audio.SpokenPages
import net.maxeo.casadoc.audio.SpokenWindows
import net.maxeo.casadoc.ocr.OcrPlan
import net.maxeo.casadoc.pdf.Area
import net.maxeo.casadoc.pdf.PageText
import net.maxeo.casadoc.pdf.PdfText
import net.maxeo.casadoc.pdf.PdfWindows
import net.maxeo.casadoc.pdf.SpokenAreas
import java.io.File
import java.io.IOException

/** Il testo di un PDF pronto da ascoltare, e dove sta sulle pagine: [make] lo ritrova per i paragrafi che si stanno ascoltando, tutti o un gruppo di pagine. [placed]: se si può segnare sulle pagine. */
class SpokenPdf(val document: SpokenDocument, val placed: Boolean, private val make: (List<Paragraph>) -> SpokenAreas) {
    @Volatile private var last: Pair<List<Paragraph>, SpokenAreas>? = null

    /** Quello che si sa già di [paragraphs], senza aspettare. */
    fun ready(paragraphs: List<Paragraph>?): SpokenAreas? = last?.takeIf { it.first === paragraphs }?.second

    /** Le pagine di prima non servono più: due gruppi insieme sono tanta memoria. */
    fun forget() {
        last = null
    }

    /** Può rileggere il file: mai dal thread principale. Null se intanto non si legge più. */
    @Synchronized fun areas(paragraphs: List<Paragraph>?): SpokenAreas? = if (paragraphs.isNullOrEmpty()) null else ready(paragraphs) ?: try {
        make(paragraphs).also { last = paragraphs to it }
    } catch (e: IOException) {
        null
    } catch (e: OutOfMemoryError) {
        null
    }
}

/** Se le pagine di un PDF si stanno ancora riconoscendo. Il testo cambia a ogni pagina: si ascolta quando ha finito. */
fun scanning(text: PdfText?, ocr: PdfOcr?) = ocr != null && text != null && (text.isBlank || ocr.progress != null)

/** Prepara il testo di [file] per la voce; null finché non c'è. */
@Composable
fun rememberSpokenPdf(file: File, locked: Boolean, text: PdfText?, scanning: Boolean): SpokenPdf? {
    val spoken by produceState<SpokenPdf?>(null, text, scanning) {
        value = null
        if (text != null && !scanning) value = withContext(Dispatchers.Default) {
            try {
                val document = SpokenPages(text.pages.map { it.text }, file, locked)
                SpokenPdf(document, text.pages.any { it.placed }) { SpokenAreas(text, it) }.also { it.areas(document.read(0)) }
            } catch (e: IOException) {
                // il file intanto è sparito
                null
            }
        }
    }
    return spoken
}

/**
 * Come [rememberSpokenPdf] per un PDF molto lungo: la voce prende da sé da [windows] un gruppo di pagine dopo l'altro. Si comincia quando il primo è
 * [ready], con le sue scansioni già riconosciute; poi quello che succede nelle pagine attorno non la ferma. [redo] cambia se va rifatto.
 */
@Composable
fun rememberSpokenWindows(file: File, windows: PdfWindows, ready: Boolean, redo: Int, page: Int, recognized: (IntRange) -> Map<Int, PageText>): SpokenPdf? {
    var begun by remember(windows, redo) { mutableStateOf(false) }
    if (ready) begun = true
    val spoken by produceState<SpokenPdf?>(null, windows, redo, begun) {
        value = null
        val size = windows.size
        if (begun && size != null) value = withContext(Dispatchers.IO) {
            try {
                fun text(first: Int): PdfText = windows.read(first).let { own ->
                    if (OcrPlan.missing(own.pages).isEmpty()) own else OcrPlan.merge(own, recognized(own.window!!))
                }
                var made: SpokenPdf? = null
                val document = SpokenWindows(windows.count, size, file) { range ->
                    made?.forget()
                    text(range.first).pages.subList(range.first, range.last + 1).map { it.text }
                }
                SpokenPdf(document, text(page).pages.any { it.placed }) { SpokenAreas(text(it.first().page), it) }.also { made = it }
            } catch (e: IOException) {
                null
            } catch (e: OutOfMemoryError) {
                null
            }
        }
    }
    return spoken
}

/** Le pagine sullo schermo, una sotto l'altra o di lato, per chi deve tenerci in vista un punto. */
interface PdfSight {
    /** Cresce ogni volta che chi legge muove le pagine da sé. */
    val moves: Int

    /** Niente si sta muovendo. */
    val idle: Boolean

    /** La pagina da cui si comincia, e da dove si vede, da 0 a 1. */
    val top: Pair<Int, Float>

    fun sees(page: Int, area: Area): Boolean

    /** Porta in vista [area] o, se ci sta, tutto [whole]. */
    suspend fun show(page: Int, area: Area, whole: Area)
}

/** Quelle che si sfogliano di lato, coi loro ingrandimenti. */
class PagerSight(private val pager: PagerState) : PdfSight {
    val zooms = mutableStateMapOf<Int, ZoomState>()
    var turned by mutableIntStateOf(0)
    override val moves get() = turned + (zooms[pager.currentPage]?.drags ?: 0)
    override val idle get() = !pager.isScrollInProgress && zooms[pager.currentPage]?.busy != true
    override val top get() = pager.currentPage to 0f
    override fun sees(page: Int, area: Area) = pager.currentPage == page && zooms[page]?.sees(area) != false

    override suspend fun show(page: Int, area: Area, whole: Area) {
        if (pager.currentPage != page) pager.animateScrollToPage(page)
        zooms[page]?.show(area)
    }

    /** Come [show], ma abbastanza vicino da leggere anche in poco posto; aspetta che la pagina ci sia. */
    suspend fun approach(page: Int, area: Area) {
        if (pager.currentPage != page) pager.scrollToPage(page)
        snapshotFlow { zooms[page]?.takeIf { pager.settledPage == page && it.shape != Size.Zero && it.size != IntSize.Zero } }.filterNotNull().first().approach(area)
    }
}

@Composable
fun rememberPagerSight(pager: PagerState): PagerSight {
    val sight = remember(pager) { PagerSight(pager) }
    val dragged by pager.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(dragged) { if (dragged) sight.turned++ }
    return sight
}

/** Quello che si sente su una pagina di un PDF. */
private class Spoken(val page: Int, val all: List<Paragraph>, val paragraph: Int, val lines: List<Area>, val word: List<Area>) {
    // di un paragrafo conta dove comincia
    val line = word.firstOrNull() ?: lines.first()
    val whole = Area(lines.minOf { it.left }, lines.minOf { it.top }, lines.maxOf { it.right }, lines.maxOf { it.bottom })
}

/**
 * La lettura ad alta voce sulle pagine di un PDF: segna il paragrafo e la parola, li tiene in vista finché chi legge non va altrove, e da un
 * tocco sul testo ricomincia da lì.
 */
class PdfListening(private val spoken: SpokenPdf, private val speech: SpeechReader) {
    private var now by mutableStateOf<Spoken?>(null)
    private var following by mutableStateOf(true)
    private var moves = 0

    /** Quello che si sente è fuori dallo schermo, e non lo si sta seguendo. */
    fun away(sight: PdfSight, playing: Boolean) = now?.let { sight.idle && !(following && playing) && !sight.sees(it.page, it.line) } == true

    /** Ci si è spostati per un altro motivo, come cercare. */
    fun leave() {
        following = false
    }

    suspend fun back(sight: PdfSight) {
        following = true
        now?.let { sight.show(it.page, it.line, it.whole) }
    }

    /** Vero se al punto [at] della pagina [page] c'è del testo: si legge da lì. */
    fun tapped(page: Int, at: Offset): Boolean {
        val from = speech.document
        if (from?.paged == true && from.sectionOf(page) != speech.section) {
            // è in un altro gruppo di pagine, ancora da leggere: si riprende dall'inizio della pagina toccata
            following = true
            speech.toPage(page)
            speech.play()
            return true
        }
        val place = spoken.ready(speech.paragraphs)?.at(page, at.x, at.y) ?: return false
        following = true
        speech.playFrom(Mark(place, speech.section))
        return true
    }

    /**
     * Segue la voce finché non si annulla; con [there] comincia dal punto a cui si era, se no da quello che si guarda. [chosen] dà una volta sola
     * la pagina e il punto da cui leggere subito, se chi legge li ha scelti.
     */
    suspend fun follow(sight: PdfSight, there: Boolean, chosen: () -> Pair<Int, Offset>?, playing: () -> Boolean) {
        snapshotFlow { speech.paragraphs }.first { it != null }
        val shown = speech.paragraphs
        val from = chosen()
        if (from != null) withContext(Dispatchers.IO) { spoken.areas(shown) }
        if (from != null && tapped(from.first, from.second)) Unit
        else if (!speech.started) withContext(Dispatchers.IO) { spoken.areas(shown)?.let { areas -> sight.top.let { (page, y) -> areas.below(page, y) ?: areas.below(page + 1, 0f) } } }?.let(speech::aim)
        moves = sight.moves
        var before: Spoken? = null
        // senza annullare: le parole sono tante, e uno spostamento cominciato va finito
        snapshotFlow { Shown(speech.paragraphs, speech.paragraph, speech.word, speech.started, playing(), sight.moves, sight.idle, following) }.conflate().collect { s ->
            val next = when {
                !s.started -> null
                else -> withContext(Dispatchers.IO) { s.all?.let { spoken(it, s.paragraph, s.word) } } ?: now
            }
            now = next
            if (next == null || !s.idle) return@collect
            if (s.moves != moves) {
                moves = s.moves
                following = sight.sees(next.page, next.line)
            }
            // aprendo si resta su quello che si guardava, finché non si comincia o ci si muove coi comandi
            val first = before == null
            val moved = !first && (before?.all !== next.all || before?.paragraph != next.paragraph || before?.line?.top != next.line.top)
            before = next
            if (following && (s.playing || moved || first && there) && !sight.sees(next.page, next.line)) sight.show(next.page, next.line, next.whole)
        }
    }

    private data class Shown(val all: List<Paragraph>?, val paragraph: Int, val word: IntRange?, val started: Boolean, val playing: Boolean, val moves: Int, val idle: Boolean, val following: Boolean)

    // null se il paragrafo sulla pagina non si è ritrovato: resta segnato quello di prima
    private fun spoken(all: List<Paragraph>, paragraph: Int, word: IntRange?): Spoken? {
        val areas = spoken.areas(all) ?: return null
        val lines = now?.takeIf { it.all === all && it.paragraph == paragraph }?.lines ?: areas.of(paragraph)
        if (lines.isEmpty()) return null
        return Spoken(all.getOrNull(paragraph)?.page ?: return null, all, paragraph, lines, if (word == null) emptyList() else areas.of(paragraph, word))
    }

    /** Il segno sulla pagina [page], grande [size]. Le pagine sono carta bianca anche col tema scuro. */
    fun DrawScope.draw(page: Int) {
        val s = now?.takeIf { it.page == page } ?: return
        for (a in s.lines) fill(a, SENTENCE, BlendMode.Multiply)
        for (a in s.word) {
            fill(a, WORD, BlendMode.Multiply)
            // su una pagina scura il colore da solo non si vedrebbe
            fill(Area(a.left, a.bottom, a.right, a.bottom + (a.bottom - a.top) * 0.12f), LINE, BlendMode.SrcOver)
        }
    }

    private fun DrawScope.fill(a: Area, color: Color, blend: BlendMode) {
        val edge = (a.bottom - a.top) * size.height * 0.08f
        drawRect(color, Offset(a.left * size.width - edge, a.top * size.height - edge / 2), Size((a.right - a.left) * size.width + edge * 2, (a.bottom - a.top) * size.height + edge), blendMode = blend)
    }

    private companion object {
        val SENTENCE = Color(0xFFD5E4FF)
        val WORD = Color(0xFF9CC2FF)
        val LINE = Color(0xFF1558B0)
    }
}

/** La lettura di [spoken] sulle pagine di [sight]; null finché non c'è niente da leggere. */
@Composable
fun rememberPdfListening(spoken: SpokenPdf?, speech: SpeechReader, sight: PdfSight, there: Boolean, chosen: () -> Pair<Int, Offset>?): PdfListening? {
    val listening = remember(spoken) { spoken?.let { PdfListening(it, speech) } }
    val state by speech.state.collectAsState()
    val playing by rememberUpdatedState(state.playing)
    LaunchedEffect(listening, sight) { listening?.follow(sight, there, chosen) { playing } }
    return listening
}

/** Il pulsante per tornare su quello che si sente, quando serve. */
@Composable
fun PdfBackToPlace(listening: PdfListening, sight: PdfSight, speech: SpeechReader, modifier: androidx.compose.ui.Modifier, onBack: () -> Unit) {
    val state by speech.state.collectAsState()
    val playing by rememberUpdatedState(state.playing)
    val away by remember(listening, sight) { derivedStateOf { listening.away(sight, playing) } }
    BackToPlace(away, modifier, onBack)
}
