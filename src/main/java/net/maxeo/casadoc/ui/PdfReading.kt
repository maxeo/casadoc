package net.maxeo.casadoc.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.audio.SpeechReader
import net.maxeo.casadoc.pdf.PdfText

/** Il testo di un PDF; null se non si riesce a leggere, o se è troppo ([tooLong]) per questo telefono. */
class ReadText(val text: PdfText?, val tooLong: Boolean = false)

/** Quanto se ne copia per volta di un PDF molto lungo: gli appunti di Android non accettano più di circa un megabyte. */
private const val MAX_COPY = 300_000

/** Da copiare di un PDF molto lungo: dalla pagina a cui si è in giù, finché ci sta. Chi copia legge quali pagine ha preso. */
fun copyFrom(speech: SpeechReader, count: Int) = CopyText(R.string.pdf_copy_from_here) {
    val all = speech.paragraphs.orEmpty()
    val first = all.getOrNull(speech.paragraph)?.page ?: all.firstOrNull()?.page ?: 0
    var length = 0
    // pagine intere, almeno una
    val pages = all.filter { it.page >= first }.groupBy { it.page }.entries.sortedBy { it.key }.takeWhile { (page, own) ->
        length += own.sumOf { it.text.length + 2 }
        page == first || length <= MAX_COPY
    }
    pages.joinToString("\n\n") { (_, own) -> own.joinToString("\n\n") { it.text } } to UiText(R.string.pdf_copied_pages, first + 1, (pages.lastOrNull()?.key ?: first) + 1, count)
}

/** Di un PDF molto lungo: l'avviso che si lavora su un gruppo di pagine per volta, e che cosa se ne copia. */
class LongPdf(val notice: String, val copy: CopyText)

/** Solo il testo di un PDF, da leggere, copiare o ascoltare; [page] è quella che si stava guardando. Con [onPage] si può tornare a leggerlo sulle pagine. */
@Composable
fun TextPanel(title: String, spoken: SpokenPdf?, read: ReadText?, ocr: PdfOcr?, page: Int, say: (UiText) -> Unit, long: LongPdf? = null, export: Boolean = false, onPage: (() -> Unit)? = null, onClose: () -> Unit) {
    val text = read?.text
    ReadingPanel(title, spoken?.document, page, say, onClose, export = export, onPage = onPage,
        copy = when {
            long != null -> long.copy
            text == null || text.isBlank -> null
            else -> CopyText(R.string.audio_copy_all) { text.pages.joinToString("\n\n") { it.text.trim() } to UiText(R.string.audio_text_copied) }
        },
        instead = when {
            // la voce ha il testo per conto suo: quello delle pagine attorno può cambiare senza disturbarla
            long != null && spoken != null -> null
            read == null -> ({ Loading() })
            text == null -> ({ Note(stringResource(if (read.tooLong) R.string.pdf_text_too_long else R.string.pdf_text_unreadable)) })
            scanning(text, ocr) -> ({ ScannedPages(text, ocr!!, page) })
            else -> null
        },
        above = {
            if (long != null) Banner(Icons.Info, long.notice, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            if (ocr != null) OcrOffer(ocr, page)
            if (long != null && ocr != null) OcrProgress(ocr)
        },
        abovePage = { if (ocr != null) OcrNote(ocr, it) })
}
