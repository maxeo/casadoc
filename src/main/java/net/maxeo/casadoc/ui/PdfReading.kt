package net.maxeo.casadoc.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.pdf.PdfText

/** Il testo di un PDF; null se non si riesce a leggere. */
class ReadText(val text: PdfText?)

/** Solo il testo di un PDF, da leggere, copiare o ascoltare; [page] è quella che si stava guardando. Con [onPage] si può tornare a leggerlo sulle pagine. */
@Composable
fun TextPanel(title: String, spoken: SpokenPdf?, read: ReadText?, ocr: PdfOcr?, page: Int, say: (UiText) -> Unit, export: Boolean = false, onPage: (() -> Unit)? = null, onClose: () -> Unit) {
    val text = read?.text
    ReadingPanel(title, spoken?.document, page, say, onClose, export = export, onPage = onPage,
        copy = if (text == null || text.isBlank) null else ({ text.pages.joinToString("\n\n") { it.text.trim() } }),
        instead = when {
            read == null -> ({ Loading() })
            text == null -> ({ Note(stringResource(R.string.pdf_text_unreadable)) })
            scanning(text, ocr) -> ({ ScannedPages(text, ocr!!, page) })
            else -> null
        },
        above = { if (ocr != null) OcrOffer(ocr, page) },
        abovePage = { if (ocr != null) OcrNote(ocr, it) })
}
