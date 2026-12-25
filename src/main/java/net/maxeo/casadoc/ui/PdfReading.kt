package net.maxeo.casadoc.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.R
import net.maxeo.casadoc.audio.SpokenPages
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ocr.OcrStore
import net.maxeo.casadoc.pdf.PdfText
import java.io.File

/** Il testo di un PDF; null se non si riesce a leggere. */
class ReadText(val text: PdfText?)

/** Solo il testo di un PDF, da leggere, copiare o ascoltare; [page] è quella che si stava guardando. */
@Composable
fun TextPanel(title: String, file: File, locked: Boolean, read: ReadText?, ocr: PdfOcr?, page: Int, say: (UiText) -> Unit, export: Boolean = false, onClose: () -> Unit) {
    val text = read?.text
    // mentre si riconosce il testo cambia a ogni pagina: si ascolta quando ha finito
    val scanning = ocr != null && text != null && (text.isBlank || ocr.progress != null)
    val document by produceState<SpokenPages?>(null, text, scanning) {
        value = null
        if (text != null && !scanning) value = withContext(Dispatchers.Default) { SpokenPages(text.pages.map { it.text }, file, if (locked) OcrStore.key(file) else null) }
    }
    ReadingPanel(title, document, page, 0.0, say, onClose, export = export,
        copy = if (text == null || text.isBlank) null else ({ text.pages.joinToString("\n\n") { it.text.trim() } }),
        instead = when {
            read == null -> ({ Loading() })
            text == null -> ({ Note(stringResource(R.string.pdf_text_unreadable)) })
            scanning -> ({ ScannedPages(text, ocr!!, page) })
            else -> null
        },
        above = { if (ocr != null) OcrOffer(ocr, page) },
        abovePage = { if (ocr != null) OcrNote(ocr, it) })
}
