package net.maxeo.casadoc.pdf

import android.content.Context
import android.os.Build
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import java.io.File
import kotlin.concurrent.withLock
import net.maxeo.casadoc.content.Content as Source

/** Quello che si è trovato nella pagina [page], e quante se ne sono guardate finora. */
class SearchStep(val page: Int, val areas: List<List<Area>>, val done: Int)

/** La ricerca in un PDF molto lungo: guarda una pagina per volta e tiene solo i risultati. */
object PdfSearch {
    /** Oltre, sfogliarli non serve più. */
    const val MAX = 5000

    /**
     * Cerca [query] in tutte le [count] pagine cominciando da [from] e tornando poi in cima. Su Android 15 col lettore di Android, che è molto più
     * veloce, se no con pdfbox. [recognized] dà il testo riconosciuto di una pagina che non ne ha di suo. Si ferma se si smette di ascoltare.
     */
    fun search(content: Source, context: Context, temporaries: File, query: String, from: Int, count: Int, recognized: (Int) -> PageText? = { null }): Flow<SearchStep> = channelFlow {
        val native = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM
        if (!native && !PdfWindows.fits(count)) throw PdfTooLongException()
        var done = 0
        fun look(page: Int, own: List<List<Area>>, blank: () -> Boolean): Boolean {
            ensureActive()
            // se la pagina è vuota si guarda solo dove c'è un testo riconosciuto: costa quanto cercare
            val areas = own.ifEmpty { recognized(page)?.takeIf { blank() }?.find(query).orEmpty() }
            done++
            if (areas.isNotEmpty() || done % STEP == 0 || done == count) trySendBlocking(SearchStep(page, areas, done))
            return true
        }
        for (part in parts(from, count, if (native) READER else BOX)) {
            ensureActive()
            if (native) AndroidPdfText.search(content, context, query, part, ::look)
            else try {
                heavyPdf.withLock {
                    PDFBoxResourceLoader.init(context)
                    PdfText.search(content, temporaries, query, part) { page, text, areas -> look(page, areas) { text.text.isBlank() } }
                }
            } catch (e: OutOfMemoryError) {
                throw PdfTooLongException()
            }
        }
    }.flowOn(Dispatchers.IO)

    /** Le pagine da [from] in fondo e poi quelle prima, a pezzi di [size]: fra uno e l'altro il documento si riapre, perché chi legge non dimentica niente. */
    internal fun parts(from: Int, count: Int, size: Int): List<IntRange> = listOf(from until count, 0 until from).flatMap { r -> r.step(size).map { it..minOf(r.last, it + size - 1) } }

    private const val STEP = 50

    /** Ogni pagina che Android apre costa 13 kB che non tornano finché non si chiude il documento; riaprirlo costa pochi millesimi di secondo. */
    private const val READER = 250

    /** Pezzi corti: fra uno e l'altro passa chi aspetta il testo da leggere. */
    private const val BOX = 500
}
