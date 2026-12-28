package net.maxeo.casadoc.pdf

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

    /** Se si sa dove stanno i suoi caratteri. */
    val placed get() = boxes.any { it != 0f }

    private fun fold(c: Char) = if (c.isWhitespace() || c == '\u00a0') ' ' else Normalizer.normalize(c.toString(), Normalizer.Form.NFD)[0].lowercaseChar()
}

/** Quello che un PDF dice di sé, e il testo delle sue pagine. */
class PdfText(val pages: List<PageText>, val title: String?, val author: String?, val program: String?, val created: Long?) {
    val isBlank get() = pages.all { it.text.isBlank() }

    companion object {
        /** Prima di ogni pagina chiede a [more], coi caratteri letti fin lì, se andare avanti: dopo un no le altre pagine mancano. */
        fun read(file: File, temporaries: File, more: (Int) -> Boolean = { true }): PdfText = read(file.content(), temporaries, more)

        /** Il testo delle sole pagine [wanted], che in un documento lungo sono poche. */
        fun pages(file: Source, temporaries: File, wanted: Set<Int>): Map<Int, FormPage> = file.pdf(temporaries).use { pdf ->
            wanted.filter { it in 0 until pdf.numberOfPages }.sorted().associateWith { i ->
                val pages = mutableListOf<PageText>()
                Collector(pages) { true }.apply {
                    setStartPage(i + 1)
                    setEndPage(i + 1)
                }.getText(pdf)
                FormPage(pages.single(), pdf.getPage(i).let { p -> p.cropBox.let { PageFrame(0f, 0f, it.width, it.height, p.rotation) } }.let { it.shownWidth / it.shownHeight })
            }
        }

        fun read(file: Source, temporaries: File, more: (Int) -> Boolean = { true }): PdfText = file.pdf(temporaries).use { pdf ->
            val pages = mutableListOf<PageText>()
            Collector(pages, more).getText(pdf)
            val info = pdf.documentInformation
            fun clean(s: String?) = s?.trim()?.ifEmpty { null }
            PdfText(pages, clean(info.title), clean(info.author), clean(info.creator) ?: clean(info.producer), runCatching { info.creationDate?.timeInMillis }.getOrNull())
        }
    }

    private class Collector(private val pages: MutableList<PageText>, private val more: (Int) -> Boolean) : PDFTextStripper() {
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
            pages += PageText(text.toString(), boxes.copyOf(text.length * 4))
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
