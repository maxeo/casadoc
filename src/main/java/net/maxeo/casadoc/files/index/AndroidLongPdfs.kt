package net.maxeo.casadoc.files.index

import android.content.Context
import android.os.Build
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.pdf.AndroidPdfText
import net.maxeo.casadoc.pdf.PdfText
import net.maxeo.casadoc.pdf.PdfWindows
import net.maxeo.casadoc.pdf.renderer
import java.io.File

/** I PDF troppo lunghi per la memoria li legge Android, dalla versione 15. Prima non si può: danno un testo vuoto, e si trovano dal nome. */
class AndroidLongPdfs(private val context: Context, private val fits: (Int) -> Boolean = { PdfWindows.fits(it) }) : LongPdfs {
    override fun read(file: File, check: () -> Unit, page: (String) -> Boolean): Boolean {
        val content = file.content()
        // protetto o rovinato: ci prova pdfbox, che dice cosa non va
        val count = runCatching { content.renderer(context).use { it.pageCount } }.getOrNull() ?: return false
        if (fits(count)) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return true
        for (first in 0 until count step PdfText.GROUP) {
            val window = PdfText.group(first, PdfText.GROUP, count)
            if (!AndroidPdfText.read(content, context, window, check).pages.subList(window.first, window.last + 1).all { page(it.text) }) break
        }
        return true
    }
}
