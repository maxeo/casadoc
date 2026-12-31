package net.maxeo.casadoc.pdf

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.pdf
import java.io.File
import java.text.Normalizer
import net.maxeo.casadoc.content.Content as Source

/** Il testo di una pagina; [boxes] ha quattro numeri per carattere (sinistra, alto, destra, basso), tutti zero dove non c'è disegno. */
class PageText(val text: String, val boxes: FloatArray) {
    /** Falso se la pagina non si è letta, perché il PDF è molto lungo: non vuol dire che non abbia testo. */
    val read get() = this !== UNREAD

    private val folded = String(CharArray(text.length) { fold(text[it]) })

    /** Dove compare [query], senza badare a maiuscole e accenti: per ogni volta i rettangoli da evidenziare, uno per riga. */
    fun find(query: String): List<List<Area>> {
        val wanted = String(query.trim().replace(Regex("\\s+"), " ").let { q -> CharArray(q.length) { fold(q[it]) } })
        if (wanted.isEmpty()) return emptyList()
        return generateSequence(folded.indexOf(wanted)) { folded.indexOf(wanted, it + wanted.length) }.takeWhile { it >= 0 }
            .map { areas(it, it + wanted.length) }.filter { it.isNotEmpty() }.toList()
    }

    /** I rettangoli dei caratteri da [from] a [to] escluso, uno per riga. */
    fun areas(from: Int, to: Int): List<Area> {
        if (boxes.isEmpty()) return emptyList()
        val found = mutableListOf<Area>()
        for (i in from until to) {
            val a = Area(boxes[i * 4], boxes[i * 4 + 1], boxes[i * 4 + 2], boxes[i * 4 + 3])
            if (a.right <= a.left || a.bottom <= a.top) continue
            val last = found.lastOrNull()
            // stessa riga: si allunga il rettangolo di prima
            if (last != null && a.top < last.bottom && a.bottom > last.top && a.left >= last.left)
                found[found.size - 1] = Area(last.left, minOf(last.top, a.top), maxOf(last.right, a.right), maxOf(last.bottom, a.bottom))
            else found += a
        }
        return found
    }

    private fun box(i: Int) = Area(boxes[i * 4], boxes[i * 4 + 1], boxes[i * 4 + 2], boxes[i * 4 + 3]).takeIf { it.right > it.left && it.bottom > it.top }

    // conta soprattutto la riga: a fianco di una parola si intende lei, non quella sotto
    private fun nearest(x: Float, y: Float, ratio: Float): Pair<Int, Float>? {
        if (boxes.isEmpty()) return null
        var best = -1
        var least = Float.MAX_VALUE
        for (i in text.indices) {
            val a = box(i) ?: continue
            val away = maxOf(a.left - x, x - a.right, 0f) + maxOf(a.top - y, y - a.bottom, 0f) * ratio * 3 + kotlin.math.abs((a.top + a.bottom) / 2 - y) * ratio * 0.1f
            if (away < least) {
                least = away
                best = i
            }
        }
        return if (best < 0) null else best to least
    }

    /** La parola sotto il punto ([x], [y]), in parti della pagina, che è alta [ratio] volte la larghezza; null se lì non ce n'è. */
    fun word(x: Float, y: Float, ratio: Float): IntRange? {
        val (at, away) = nearest(x, y, ratio) ?: return null
        if (away > 0.04f || text[at].isWhitespace()) return null
        val words = java.text.BreakIterator.getWordInstance().also { it.setText(text) }
        val to = words.following(at)
        val from = words.previous()
        return if (from in 0..at && to > at) from until to else at..at
    }

    /** Fra quali caratteri cade il punto ([x], [y]): il numero di quello dopo. */
    fun boundary(x: Float, y: Float, ratio: Float): Int? = nearest(x, y, ratio)?.let { (i, _) -> if (x > (boxes[i * 4] + boxes[i * 4 + 2]) / 2) i + 1 else i }

    /** Dove sta il primo ([start]) o l'ultimo dei caratteri disegnati da [from] a [to] escluso. */
    fun edge(from: Int, to: Int, start: Boolean): Area? = if (boxes.isEmpty()) null else (from until to).let { if (start) it else it.reversed() }.firstNotNullOfOrNull(::box)

    /** Se si sa dove stanno i suoi caratteri. */
    val placed get() = boxes.any { it != 0f }

    // quasi tutte le lettere non hanno accenti: togliere loro quello che non c'è, in un documento lungo, costerebbe un minuto
    private fun fold(c: Char) = if (c.code < 128) (if (c.isWhitespace()) ' ' else c.lowercaseChar()) else if (c.isWhitespace() || c == '\u00a0') ' ' else Normalizer.normalize(c.toString(), Normalizer.Form.NFD)[0].lowercaseChar()

    companion object {
        /** Al posto di ogni pagina non letta: una sola per tutte, perché possono essere decine di migliaia. */
        val UNREAD = PageText("", FloatArray(0))
    }
}

/** Quello che un PDF dice di sé, e il testo delle sue pagine. Di uno molto lungo si leggono solo quelle di [window]; le altre sono [PageText.UNREAD]. */
class PdfText(val pages: List<PageText>, val title: String?, val author: String?, val program: String?, val created: Long?, val window: IntRange? = null) {
    /** Se le pagine lette non hanno testo: delle altre non si sa. */
    val isBlank get() = pages.all { it.text.isBlank() }

    companion object {
        /** Prima di ogni pagina chiede a [more], coi caratteri letti fin lì, se andare avanti: dopo un no le altre pagine mancano. */
        fun read(file: File, temporaries: File, more: (Int) -> Boolean = { true }): PdfText = read(file.content(), temporaries, more)

        /** Il testo delle sole pagine [wanted], che in un documento lungo sono poche. */
        fun pages(file: Source, temporaries: File, wanted: Set<Int>): Map<Int, FormPage> = file.pdf(temporaries).use { pdf ->
            wanted.filter { it in 0 until pdf.numberOfPages }.sorted().associateWith { i ->
                val pages = mutableListOf<PageText>()
                Collector(pages::add) { true }.apply {
                    setStartPage(i + 1)
                    setEndPage(i + 1)
                }.getText(pdf)
                FormPage(pages.single(), pdf.getPage(i).let { p -> p.cropBox.let { PageFrame(0f, 0f, it.width, it.height, p.rotation) } }.let { it.shownWidth / it.shownHeight })
            }
        }

        fun read(file: Source, temporaries: File, more: (Int) -> Boolean = { true }): PdfText = file.pdf(temporaries).use { pdf ->
            val pages = mutableListOf<PageText>()
            Collector(pages::add, more).getText(pdf)
            of(pdf, pages, null)
        }

        /** Il testo delle sole pagine [window]. */
        fun read(file: Source, temporaries: File, window: IntRange, more: (Int) -> Boolean = { true }): PdfText = file.pdf(temporaries).use { of(it, some(it, window, more), window) }

        /**
         * Tutto il testo o, se passerebbe i [limit] caratteri, quello del solo gruppo di pagine in cui sta [page]; il secondo numero è quante
         * pagine ha un gruppo, null se si è letto tutto. Si comincia dalle pagine attorno: se da quelle il documento risulta ben oltre il
         * limite ci si ferma lì, senza leggerne centinaia da buttare. [check] a ogni pagina può interrompere.
         */
        fun read(file: Source, temporaries: File, page: Int, limit: Int, check: () -> Unit = {}): Pair<PdfText, Int?> = file.pdf(temporaries).use { pdf ->
            val count = pdf.numberOfPages
            val near = group(page, GROUP, count)
            var length = 0
            fun some(range: IntRange): List<PageText> {
                val before = length
                return some(pdf, range) {
                    check()
                    before + it < limit
                }.also { length += it.sumOf { p -> p.text.length } }
            }
            val own = some(near)
            val each = length / maxOf(1, own.size)
            if (own.size == near.count() && each.toLong() * count < limit * 2L) {
                val before = some(0 until near.first)
                val after = some(near.last + 1 until count)
                if (before.size + own.size + after.size == count) return of(pdf, before + own + after, null) to null
            }
            // un gruppo di pagine fittissime è più corto: anche lui deve stare nel limite
            val size = if (each * GROUP <= limit) GROUP else (limit / each / 50 * 50).coerceAtLeast(50)
            if (size == GROUP && own.size == near.count()) return of(pdf, own, near) to size
            val window = group(page, size, count)
            of(pdf, some(pdf, window) { check(); true }, window) to size
        }

        /** Quante pagine si leggono insieme di un documento molto lungo. */
        const val GROUP = 300

        /** Il gruppo di [size] pagine in cui sta [page], in un documento che ne ha [count]. */
        fun group(page: Int, size: Int, count: Int): IntRange = (page.coerceIn(0, maxOf(0, count - 1)) / size * size).let { it until minOf(count, it + size) }

        private fun some(pdf: PDDocument, window: IntRange, more: (Int) -> Boolean): List<PageText> {
            if (window.isEmpty()) return emptyList()
            val pages = mutableListOf<PageText>()
            Collector(pages::add, more).apply {
                setStartPage(window.first + 1)
                setEndPage(window.last + 1)
            }.getText(pdf)
            return pages
        }

        // le pagine lette, se non sono tutte, vanno al loro posto fra quelle non lette
        private fun of(pdf: PDDocument, read: List<PageText>, window: IntRange?): PdfText {
            val info = pdf.documentInformation
            fun clean(s: String?) = s?.trim()?.ifEmpty { null }
            return PdfText(if (window == null) read else spread(read, window, pdf.numberOfPages), clean(info.title), clean(info.author), clean(info.creator) ?: clean(info.producer),
                runCatching { info.creationDate?.timeInMillis }.getOrNull(), window)
        }

        internal fun spread(read: List<PageText>, window: IntRange, count: Int) = List(count) { read.getOrNull(it - window.first) ?: PageText.UNREAD }

        /** Cerca [query] nelle pagine [window], in ordine: [found] riceve quello che c'è in ognuna, che poi si butta, e dice se andare avanti. */
        internal fun search(file: Source, temporaries: File, query: String, window: IntRange, found: (Int, PageText, List<List<Area>>) -> Boolean) = file.pdf(temporaries).use { pdf ->
            var at = window.first
            var going = true
            Collector({ page ->
                going = found(at, page, page.find(query))
                at++
            }, { going }).apply {
                setStartPage(window.first + 1)
                setEndPage(window.last + 1)
            }.getText(pdf)
        }
    }

    private class Collector(private val done: (PageText) -> Unit, private val more: (Int) -> Boolean) : PDFTextStripper() {
        private val text = StringBuilder()
        private var boxes = FloatArray(4096)
        private var frame = PageFrame(0f, 0f, 1f, 1f, 0)

        init {
            sortByPosition = true
        }

        private var read = 0
        private var going = true

        override fun processPage(page: PDPage) {
            if (going) going = more(read)
            if (going) super.processPage(page)
        }

        override fun startPage(page: PDPage) {
            text.clear()
            // le posizioni partono già dall'angolo del riquadro visibile
            frame = page.cropBox.let { PageFrame(0f, 0f, it.width, it.height, page.rotation) }
        }

        override fun endPage(page: PDPage) {
            done(PageText(text.toString(), boxes.copyOf(text.length * 4)))
            read += text.length
        }

        override fun writeString(text: String, positions: List<TextPosition>) {
            for (p in positions) {
                val area = areaOf(p)
                for (c in p.unicode.orEmpty()) add(c, area)
            }
        }

        override fun writeWordSeparator() = add(' ', null)
        override fun writeLineSeparator() = add('\n', null)
        override fun writeParagraphSeparator() = Unit
        override fun writePageStart() = Unit
        override fun writePageEnd() = Unit

        private fun add(c: Char, area: Area?) {
            val i = text.length * 4
            if (i + 4 > boxes.size) boxes = boxes.copyOf(boxes.size * 2)
            boxes[i] = area?.left ?: 0f
            boxes[i + 1] = area?.top ?: 0f
            boxes[i + 2] = area?.right ?: 0f
            boxes[i + 3] = area?.bottom ?: 0f
            text.append(c)
        }

        private fun areaOf(p: TextPosition): Area? {
            val x = p.textMatrix.translateX
            val y = p.textMatrix.translateY
            val length = kotlin.math.hypot(p.endX - x, p.endY - y)
            if (length <= 0f) return null
            // dalla riga di base in su, nel verso in cui è scritto
            val tall = p.heightDir * 1.35f
            val ux = -(p.endY - y) / length * tall
            val uy = (p.endX - x) / length * tall
            val corners = listOf(frame.unmap(x - ux * 0.2f, y - uy * 0.2f), frame.unmap(p.endX - ux * 0.2f, p.endY - uy * 0.2f), frame.unmap(x + ux, y + uy), frame.unmap(p.endX + ux, p.endY + uy))
            return Area(corners.minOf { it.x }, corners.minOf { it.y }, corners.maxOf { it.x }, corners.maxOf { it.y })
        }
    }
}
