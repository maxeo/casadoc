package net.maxeo.casadoc.convert.pdf

import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import net.maxeo.casadoc.pdf.PageText
import java.io.File
import java.io.IOException

/** Un pezzo di riga scritto tutto allo stesso modo. */
internal class Run(val text: String, val bold: Boolean, val italic: Boolean)

/** Una riga di una pagina: [size] è la grandezza del carattere in punti, 0 se non si sa; le posizioni partono dall'alto a sinistra. */
internal class Line(val runs: List<Run>, val size: Float, val left: Float, val top: Float, val bottom: Float) {
    val text = runs.joinToString("") { it.text }.trim()
    val bold get() = runs.all { it.bold || it.text.isBlank() }
}

internal object PdfLines {
    /** Le righe di ogni pagina, nell'ordine in cui il file le scrive: è quello di lettura anche quando ci sono più colonne. */
    fun read(file: File, temporaries: File, step: (Int, Int) -> Unit): List<List<Line>> = PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly().setTempDir(temporaries)).use { pdf ->
        Collector(pdf.numberOfPages, step).also { it.getText(pdf) }.pages
    }

    /** Le righe di una pagina riconosciuta da un'immagine: dei caratteri si sa solo il posto. */
    fun of(page: PageText): List<Line> {
        val out = ArrayList<Line>()
        var at = 0
        for (text in page.text.split('\n')) {
            val boxes = (at until at + text.length).filter { page.boxes[it * 4 + 3] > page.boxes[it * 4 + 1] }
            if (boxes.isNotEmpty()) out += Line(listOf(Run(text, false, false)), 0f, boxes.minOf { page.boxes[it * 4] }, boxes.minOf { page.boxes[it * 4 + 1] }, boxes.maxOf { page.boxes[it * 4 + 3] })
            at += text.length + 1
        }
        return out
    }

    private class Collector(private val total: Int, private val step: (Int, Int) -> Unit) : PDFTextStripper() {
        val pages = ArrayList<List<Line>>()
        private var lines = ArrayList<Line>()
        private val runs = ArrayList<Run>()
        private val text = StringBuilder()
        private var look = false to false
        private var sizes = HashMap<Float, Int>()
        private var left = Float.MAX_VALUE
        private var top = Float.MAX_VALUE
        private var bottom = 0f

        override fun startPage(page: PDPage) = step(pages.size, total)

        // una pagina rovinata non toglie le altre
        override fun processPage(page: PDPage) {
            try {
                super.processPage(page)
            } catch (_: IOException) {
                endPage(page)
            }
        }

        override fun endPage(page: PDPage) {
            endLine()
            pages += lines
            lines = ArrayList()
        }

        override fun writeString(text: String, positions: List<TextPosition>) {
            for (p in positions) {
                val s = p.unicode ?: continue
                val now = bold(p.font) to italic(p.font)
                if (s.isNotBlank() && now != look) {
                    endRun()
                    look = now
                }
                this.text.append(s)
                sizes.merge(Math.round(p.fontSizeInPt * 2) / 2f, s.length, Int::plus)
                left = minOf(left, p.xDirAdj)
                top = minOf(top, p.yDirAdj - p.fontSizeInPt * 0.8f)
                bottom = maxOf(bottom, p.yDirAdj + p.fontSizeInPt * 0.2f)
            }
        }

        private fun endRun() {
            if (text.isNotEmpty()) runs += Run(text.toString(), look.first, look.second)
            text.clear()
        }

        private fun endLine() {
            endRun()
            if (runs.any { it.text.isNotBlank() }) lines += Line(runs.toList(), sizes.maxByOrNull { it.value }?.key ?: 0f, left, top, bottom)
            runs.clear()
            sizes = HashMap()
            left = Float.MAX_VALUE
            top = Float.MAX_VALUE
            bottom = 0f
        }

        override fun writeWordSeparator() {
            text.append(' ')
        }

        override fun writeLineSeparator() = endLine()
        override fun writeParagraphSeparator() = Unit
        override fun writeParagraphStart() = Unit
        override fun writeParagraphEnd() = Unit
        override fun writePageStart() = Unit
        override fun writePageEnd() = Unit

        private fun bold(f: PDFont): Boolean = f.name.orEmpty().let { it.contains("bold", true) || it.contains("black", true) || it.contains("heavy", true) } || (f.fontDescriptor?.fontWeight ?: 0f) >= 600f
        private fun italic(f: PDFont): Boolean = f.name.orEmpty().let { it.contains("italic", true) || it.contains("oblique", true) } || f.fontDescriptor?.isItalic == true
    }
}
