package net.maxeo.casadoc.files.index

import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.ocr.OcrEngine
import net.maxeo.casadoc.ocr.OcrStore
import net.maxeo.casadoc.pdf.PdfPages
import java.io.Closeable
import java.io.File

/** Il testo delle immagini per l'indice: lo riconosce [OcrEngine], e le pagine che un visore ha già riconosciuto si riprendono da lì. */
class ImageReader(private val app: CasadocApp) : Recognizer, Closeable {
    private val engine = lazy { OcrEngine(app) }

    override fun photo(file: File): String? = engine.value.photo(file)?.text

    override fun pages(file: File, pages: List<Int>, check: () -> Unit): Map<Int, String> {
        val out = HashMap<Int, String>()
        val ready = app.ocr.read(OcrStore.key(file, check))
        PdfPages(file).use { pdf ->
            for (i in pages) {
                check()
                (ready[i] ?: engine.value.page(pdf, i))?.let { out[i] = it.text }
            }
        }
        return out
    }

    override fun close() {
        if (engine.isInitialized()) engine.value.close()
    }
}
