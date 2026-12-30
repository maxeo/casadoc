package net.maxeo.casadoc.view.sheet

import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.view.Elsewhere
import java.util.TreeMap

/** Conta un testo in tutti i fogli di una cartella divisa in parti, senza costruire quello che serve per mostrarli. */
fun interface SheetFinder {
    /** Dà a [found], man mano che le sa, quante volte [query] si trova in ogni foglio, cominciando vicino a [from]; si ferma quando [stopped]. */
    fun find(query: String, from: Int, stopped: () -> Boolean, found: (sheet: Int, count: Int) -> Unit)
}

/** La ricerca nelle altre parti, in un thread suo perché intanto quella aperta deve restare usabile. */
internal class SheetSearch(val query: String, finder: SheetFinder, from: Int) {
    private val found = TreeMap<Int, Int>()

    @Volatile
    private var stopped = false

    @Volatile
    private var done = false

    @Volatile
    private var failed = false

    private val thread = Thread({
        try {
            finder.find(query, from, { stopped }) { sheet, count -> synchronized(found) { found[sheet] = count } }
        } catch (e: Throwable) {
            // anche la memoria finita: la pagina deve dire che l'elenco non è completo
            if (!stopped) {
                AppLog.error("CasadocViewer", LogEvent.PAGE, e)
                failed = true
            }
        } finally {
            done = true
        }
    }, "cerca nelle parti").apply { start() }

    fun state(): Elsewhere {
        // letto prima dei risultati: con la ricerca finita ci sono già tutti
        val finished = done
        return Elsewhere(synchronized(found) { found.filterValues { it > 0 }.toList() }, finished, failed)
    }

    /** Ferma la ricerca e aspetta che abbia lasciato il file: non ne girano mai due. */
    fun cancel() {
        stopped = true
        thread.join()
    }

    companion object {
        const val MAX_HITS = 10_000
    }
}
