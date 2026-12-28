package net.maxeo.casadoc.ui.vault

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.print.pdf.PrintedPdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import java.io.IOException

/** Stampa il codice di recupero su un foglio. Il foglio nasce in memoria e va dritto ad Android: qui non resta nessun file. Falso se il telefono non stampa. */
internal fun printCode(activity: Activity, code: String): Boolean {
    val manager = activity.getSystemService(PrintManager::class.java) ?: return false
    var look: PrintAttributes? = null
    manager.print(tr(R.string.vault_paper_title), object : PrintDocumentAdapter() {
        override fun onLayout(old: PrintAttributes?, new: PrintAttributes, cancel: CancellationSignal, callback: LayoutResultCallback, extras: Bundle?) {
            if (cancel.isCanceled) return callback.onLayoutCancelled()
            look = new
            callback.onLayoutFinished(PrintDocumentInfo.Builder(tr(R.string.vault_paper_title) + ".pdf").setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(1).build(), old != new)
        }

        override fun onWrite(ranges: Array<out PageRange>, target: ParcelFileDescriptor, cancel: CancellationSignal, callback: WriteResultCallback) {
            val paper = PrintedPdfDocument(activity, look ?: return callback.onWriteFailed(null))
            try {
                draw(paper, code)
                if (cancel.isCanceled) return callback.onWriteCancelled()
                ParcelFileDescriptor.AutoCloseOutputStream(target).use(paper::writeTo)
                callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
            } catch (e: IOException) {
                callback.onWriteFailed(null)
            } finally {
                paper.close()
            }
        }
    }, null)
    return true
}

private fun draw(paper: PrintedPdfDocument, code: String) {
    val page = paper.startPage(1)
    val area = paper.pageContentRect
    val margin = 24
    val canvas = page.canvas
    canvas.translate((area.left + margin).toFloat(), (area.top + margin).toFloat())
    fun write(text: String, size: Float, face: Typeface) {
        val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            typeface = face
        }
        val block = StaticLayout.Builder.obtain(text, 0, text.length, paint, maxOf(area.width() - 2 * margin, 72)).setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0f, 1.25f).build()
        block.draw(canvas)
        canvas.translate(0f, block.height + size)
    }
    write(tr(R.string.vault_paper_title), 18f, Typeface.DEFAULT_BOLD)
    // gli spazi fanno andare a capo fra un gruppo e l'altro anche su un foglio piccolo
    write(code.replace("-", "   "), 20f, Typeface.MONOSPACE)
    write(tr(R.string.vault_paper_text), 11f, Typeface.DEFAULT)
    paper.finishPage(page)
}
