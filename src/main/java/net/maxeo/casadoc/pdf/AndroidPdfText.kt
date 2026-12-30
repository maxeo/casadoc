package net.maxeo.casadoc.pdf

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.os.Build
import androidx.annotation.RequiresApi
import net.maxeo.casadoc.content.Content as Source

/** Il testo di un PDF come lo dà Android dalla versione 15: velocissimo e con poca memoria, ma senza dire dove sta ogni carattere. Tutto bloccante. */
object AndroidPdfText {
    /** Se il modulo di un PDF va cercato con pdfbox: no se ha troppe pagine per la memoria, o se Android, dalla versione 15, sa che non ne ha. Se non si apre non si sa. */
    fun mayHaveForm(content: Source, context: Context): Boolean = runCatching {
        content.renderer(context).use { PdfWindows.fits(it.pageCount) && (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM || it.pdfFormType != PdfRenderer.PDF_FORM_TYPE_NONE) }
    }.getOrDefault(true)

    /** Il testo delle pagine [window], senza le posizioni. */
    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    fun read(content: Source, context: Context, window: IntRange, check: () -> Unit): PdfText = content.renderer(context).use { pdf ->
        val pages = window.map { i ->
            check()
            PageText(page(pdf, i, ::text).orEmpty(), FloatArray(0))
        }
        PdfText(PdfText.spread(pages, window, pdf.pageCount), null, null, null, null, window)
    }

    /**
     * Cerca [query] nelle pagine [window], in ordine: [found] riceve quello che c'è in ognuna, e come sapere se la pagina è senza testo. Android non
     * bada a maiuscole e accenti come [PageText.find], e in più ritrova una parola divisa col trattino a fine riga.
     */
    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    fun search(content: Source, context: Context, query: String, window: IntRange, found: (Int, List<List<Area>>, () -> Boolean) -> Unit) = content.renderer(context).use { pdf ->
        val wanted = query.trim().replace(Regex("\\s+"), " ")
        for (i in window) {
            val areas = page(pdf, i) { page ->
                page.searchText(wanted).map { m -> m.bounds.map { Area(it.left / page.width, it.top / page.height, it.right / page.width, it.bottom / page.height) } }.filter { it.isNotEmpty() }
            }.orEmpty()
            found(i, areas) { page(pdf, i, ::text).isNullOrBlank() }
        }
    }

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    private fun text(page: PdfRenderer.Page) = page.textContents.joinToString("") { it.text }.replace("\r\n", "\n")

    // una pagina rovinata è come una vuota: le altre si leggono lo stesso
    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    private fun <T> page(pdf: PdfRenderer, index: Int, use: (PdfRenderer.Page) -> T): T? = try {
        pdf.openPage(index).use(use)
    } catch (e: RuntimeException) {
        null
    }
}
