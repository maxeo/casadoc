package net.maxeo.casadoc.ui

import android.content.Context
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

/** Apre la stampa di Android per un PDF; falso se il telefono non ce l'ha. */
fun printPdf(context: Context, file: File, title: String, pages: Int): Boolean {
    val manager = context.getSystemService(PrintManager::class.java) ?: return false
    manager.print(title, object : PrintDocumentAdapter() {
        override fun onLayout(old: PrintAttributes?, new: PrintAttributes, cancel: CancellationSignal, callback: LayoutResultCallback, extras: Bundle?) {
            if (cancel.isCanceled) return callback.onLayoutCancelled()
            callback.onLayoutFinished(PrintDocumentInfo.Builder("$title.pdf").setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(pages).build(), old != new)
        }

        override fun onWrite(ranges: Array<out PageRange>, target: ParcelFileDescriptor, cancel: CancellationSignal, callback: WriteResultCallback) {
            thread {
                try {
                    ParcelFileDescriptor.AutoCloseOutputStream(target).use { out -> file.inputStream().use { it.copyTo(out) } }
                    if (cancel.isCanceled) callback.onWriteCancelled() else callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                } catch (e: IOException) {
                    callback.onWriteFailed(tr(R.string.pdf_unreadable))
                }
            }
        }
    }, null)
    return true
}
