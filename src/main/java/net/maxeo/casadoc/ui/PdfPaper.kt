package net.maxeo.casadoc.ui

import android.print.PrintAttributes
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr

/**
 * La carta su cui la WebView scrive un PDF: quella delle pagine del file, [width] × [height] in pixel, o A4 coi margini se il testo scorre ([flow]).
 * [margin], in pixel, è per le pagine che non hanno il loro.
 */
fun pdfPaper(flow: Boolean, width: Double, height: Double, margin: Int = 0): PrintAttributes {
    val size = if (flow) null else paperSize(width, height)
    val edge = if (flow) 500 else margin * 1000 / 96
    // la WebView conta i margini in punti di questa risoluzione ma li usa come punti tipografici, 72 per pollice
    val dpi = if (edge > 0) 72 else 300
    return PrintAttributes.Builder()
        .setColorMode(PrintAttributes.COLOR_MODE_COLOR)
        .setResolution(PrintAttributes.Resolution("pdf", "PDF", dpi, dpi))
        .setMediaSize(size?.let { (w, h) -> PrintAttributes.MediaSize("document", tr(R.string.viewer_document), w, h) } ?: PrintAttributes.MediaSize.ISO_A4)
        // le pagine del file hanno già i loro margini; il testo che scorre no
        .setMinMargins(if (edge > 0) PrintAttributes.Margins(edge, edge, edge, edge) else PrintAttributes.Margins.NO_MARGINS)
        .build()
}
