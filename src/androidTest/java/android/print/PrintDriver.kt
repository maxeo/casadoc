package android.print

import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Fa a un adattatore le domande della finestra di stampa, anche su certe pagine o annullando. Sta qui perché i costruttori delle risposte sono nascosti. */
class PrintDriver(private val adapter: PrintDocumentAdapter) {
    private var before: PrintAttributes? = null
    var info: PrintDocumentInfo? = null
        private set

    fun layout(look: PrintAttributes) {
        adapter.onLayout(before, look, CancellationSignal(), object : PrintDocumentAdapter.LayoutResultCallback() {
            override fun onLayoutFinished(info: PrintDocumentInfo, changed: Boolean) { this@PrintDriver.info = info }
        }, Bundle())
        before = look
    }

    /** «ok», «annullata» o l'errore; [started] riceve come annullare appena la richiesta è partita. */
    fun write(target: File, vararg pages: PageRange = arrayOf(PageRange.ALL_PAGES), started: (CancellationSignal) -> Unit = {}): String {
        val done = CountDownLatch(1)
        var result = ""
        fun end(what: String) { result = what; done.countDown() }
        val cancel = CancellationSignal()
        val output = ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE)
        adapter.onWrite(pages, output, cancel, object : PrintDocumentAdapter.WriteResultCallback() {
            override fun onWriteFinished(pages: Array<out PageRange>) = end("ok")
            override fun onWriteFailed(error: CharSequence?) = end("errore: $error")
            override fun onWriteCancelled() = end("annullata")
        })
        started(cancel)
        check(done.await(120, TimeUnit.SECONDS)) { "nessuna risposta" }
        return result
    }
}
