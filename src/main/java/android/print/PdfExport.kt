package android.print

import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.IOException

/**
 * Scrive in un file il PDF che un [adapter] darebbe alla stampante, senza passare dalla finestra di stampa. Sta in questo pacchetto
 * perché i costruttori delle due risposte sono nascosti al resto delle app. Tutto sul thread dell'interfaccia.
 */
class PdfExport(private val adapter: PrintDocumentAdapter, private val attributes: PrintAttributes) {
    private val signal = CancellationSignal()
    private var finished = false

    /** [done] riceve vero se il PDF è scritto; dopo [cancel] non arriva più niente. */
    fun write(target: File, done: (Boolean) -> Unit) {
        val output = try {
            ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE)
        } catch (e: IOException) {
            return done(false)
        }
        fun finish(written: Boolean) {
            if (finished) return
            finished = true
            output.close()
            adapter.onFinish()
            if (!signal.isCanceled) done(written)
        }
        adapter.onStart()
        adapter.onLayout(null, attributes, signal, object : PrintDocumentAdapter.LayoutResultCallback() {
            override fun onLayoutFinished(info: PrintDocumentInfo, changed: Boolean) =
                if (signal.isCanceled) finish(false)
                else adapter.onWrite(arrayOf(PageRange.ALL_PAGES), output, signal, object : PrintDocumentAdapter.WriteResultCallback() {
                    override fun onWriteFinished(pages: Array<out PageRange>) = finish(pages.isNotEmpty())
                    override fun onWriteFailed(error: CharSequence?) = finish(false)
                    override fun onWriteCancelled() = finish(false)
                })

            override fun onLayoutFailed(error: CharSequence?) = finish(false)
            override fun onLayoutCancelled() = finish(false)
        }, Bundle())
    }

    fun cancel() = signal.cancel()
}
