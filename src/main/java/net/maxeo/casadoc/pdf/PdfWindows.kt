package net.maxeo.casadoc.pdf

import android.content.Context
import android.os.Build
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import java.io.File
import java.io.IOException
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import net.maxeo.casadoc.content.Content as Source

/** Un PDF aperto con pdfbox per volta: due insieme, se sono lunghi, non stanno in memoria. Passa prima chi aspetta da più tempo. */
val heavyPdf = ReentrantLock(true)

/** Il PDF ha troppe pagine per la memoria di questo telefono. */
class PdfTooLongException : IOException("PDF troppo lungo")

/**
 * Il testo di un PDF di [count] pagine: tutto o, se passa i [limit] caratteri, a gruppi di [size] pagine. Resta in memoria solo l'ultimo gruppo
 * letto, e muore col visore. [locked]: gli appoggi stanno in una cartella che fa e butta chi ha aperto il PDF. Tutto bloccante, da ogni thread.
 */
class PdfWindows(private val content: Source, context: Context, private val temporaries: File, val count: Int, private val limit: Int, private val locked: Boolean) {
    private val context = context.applicationContext

    /** Quante pagine ha un gruppo; null finché non si sa, o se il documento si legge tutto. */
    @Volatile var size: Int? = null
        private set
    @Volatile private var last: PdfText? = null

    /** Il testo del documento o, se è lungo, del gruppo in cui sta [page]. [check] a ogni pagina può interrompere. */
    fun read(page: Int, check: () -> Unit = {}): PdfText {
        cached(page)?.let { return it }
        // Android legge anche dove pdfbox non ci sta, ma non dice dov'è ogni carattere
        if (!fits(count)) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) throw PdfTooLongException()
            size = PdfText.GROUP
            return AndroidPdfText.read(content, context, PdfText.group(page, PdfText.GROUP, count), check).also { last = it }
        }
        return heavyPdf.withLock {
            cached(page)?.let { return it }
            check()
            PDFBoxResourceLoader.init(context)
            if (!locked) temporaries.mkdirs()
            val group = size
            if (group != null) PdfText.read(content, temporaries, PdfText.group(page, group, count)) { check(); true }.also { last = it }
            else PdfText.read(content, temporaries, page, limit, check).let { (text, each) ->
                size = each
                if (each != null) last = text
                text
            }
        }
    }

    private fun cached(page: Int) = last?.takeIf { page in it.window!! }

    companion object {
        /** Quanto tiene pdfbox per ogni pagina solo aprendo un documento: 101 MB misurati per 20.000, 111 se non è un file. */
        private const val PER_PAGE = 6_000L

        /** Quello che serve oltre al documento: due gruppi di pagine fitte da 28 MB, quello che si vede e quello che si sta leggendo, e il resto dell'app. */
        private const val REST = 90L shl 20

        /** Fin qui bastano 12 MB: si prova anche sui telefoni che danno poco. */
        private const val ALWAYS = 2_000

        /** Se un documento di [count] pagine si può aprire con pdfbox lasciando libero un terzo della memoria dell'app: senza, la pulizia continua rallenta tutto, e un'immagine in più la finisce. */
        fun fits(count: Int, memory: Long = Runtime.getRuntime().maxMemory()) = count <= ALWAYS || count * PER_PAGE + REST <= memory / 3 * 2
    }
}
