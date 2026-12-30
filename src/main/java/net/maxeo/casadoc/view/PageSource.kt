package net.maxeo.casadoc.view

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import java.io.Closeable
import java.io.File

/** Un file che non si riesce a leggere: il messaggio, nella lingua dell'app, si mostra così com'è. */
class UnreadableException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Come la pagina del visore (assets/viewer/page.js) dispone le parti di un file. */
enum class Layout {
    /** Testo largo quanto lo schermo, con le parti una sotto l'altra. */
    FLOW,

    /** Pagine larghe [PageInfo.width]; si possono anche adattare allo schermo. */
    PAPER,

    /** Parti tutte grandi [PageInfo.width] × [PageInfo.height], disegnate solo quando si avvicinano. */
    SLIDES,

    /** Un foglio di celle di cui si disegna il pezzo che si guarda: serve un [SheetSource]. */
    SHEET,

    /** Tutto lo schermo a disposizione del modulo [PageInfo.style].js. */
    CANVAS,
}

/** Un file dentro un altro (l'allegato di un'email): si apre toccando un elemento con `data-attachment="indice"`. */
class Attachment(val name: String, val size: Long)

/**
 * Che cosa c'è in un file aperto.
 *
 * [style] è il nome del foglio di stile del formato, assets/viewer/[style].css, e la classe messa su `<html>`; se c'è anche
 * [script], assets/viewer/[style].js è un modulo che esporta `ready(root, info, host)`, chiamato a pagina disegnata.
 */
class PageInfo(
    val layout: Layout,
    val style: String,
    /** Titoli di slide e capitoli, nomi dei fogli; una voce per parte. */
    val parts: List<String> = listOf(""),
    val width: Double = 0.0,
    val height: Double = 0.0,
    /** Quello che non si è potuto mostrare, nella lingua dell'app. */
    val warnings: List<String> = emptyList(),
    val attachments: List<Attachment> = emptyList(),
    val script: Boolean = false,
    /** Vero se il foglio sa trovare una cella dal suo nome ([SheetSource.locate]): il visore mostra «Vai alla cella». */
    val locate: Boolean = false,
    /** Vero se il lettore cerca da sé ([Searchable]) e la pagina, nella vista di testo, non usa la ricerca del browser. */
    val searchable: Boolean = false,
    /** Vero se [style].js ha già indice, grandezza del testo, avanzamento e punto di lettura (i libri): il visore non mette i suoi. */
    val ownReading: Boolean = false,
)

/** Un'immagine, un foglio di stile o un pezzo di pagina che l'HTML di una parte richiama con `res/nome`. */
class PageResource(val type: String, val bytes: ByteArray)

/**
 * Un file letto e pronto per la pagina del visore. Lo crea un lettore (vedi [Readers]); le chiamate arrivano una alla volta
 * da un thread secondario. Niente classi di Android qui e nei lettori: si provano sul PC.
 */
abstract class PageSource : Closeable {
    abstract val info: PageInfo

    /** L'HTML della parte [part]. Tutto quello che viene dal file va passato da [Html.text] o [Html.attribute]. */
    abstract fun html(part: Int): String

    open fun resource(name: String): PageResource? = null

    /** Scrive l'allegato [index] in [target]. */
    open fun extract(index: Int, target: File) {
        throw UnreadableException(tr(R.string.common_attachment_unavailable))
    }

    override fun close() {}
}

/** Un file in cui il lettore sa cercare da sé, senza che la pagina lo disegni tutto. */
interface Searchable {
    /** Cerca nelle parti da [from] finché ha lavorato abbastanza (circa 10 MB o mezzo secondo); dà i risultati di questo giro e da dove riprendere. */
    fun search(query: String, from: Int): SearchStep
}

/** Un risultato: la parte della pagina, la riga dentro la parte (da 0), il carattere nella riga e quanto è lungo. */
class TextHit(val part: Int, val line: Int, val column: Int, val length: Int)

/** [next] è la parte da cui riprendere, -1 se la ricerca è finita. */
class SearchStep(val hits: List<TextHit>, val next: Int)

/** Il pezzo di foglio disegnato: [range] dice quale, per non ridisegnare lo stesso. */
class SheetPart(val range: String, val html: String)

/** Un rettangolo in pixel dentro un foglio o una pagina. */
class Box(val left: Double, val top: Double, val width: Double, val height: Double)

/** Una cella trovata dal suo nome: [name] è quello con cui si disegna, che per una cella unita è la prima che si vede. */
class CellPlace(val name: String, val box: Box)

/** Dove si trova un testo fuori dal foglio aperto: quante volte in ognuno, finora. [failed] se qualcosa non si è potuto guardare. */
class Elsewhere(val found: List<Pair<Int, Int>>, val done: Boolean, val failed: Boolean) {
    companion object {
        val NONE = Elsewhere(emptyList(), done = true, failed = false)
    }
}

/** Un file fatto di fogli di celle. Le misure sono in pixel, alla grandezza naturale. */
abstract class SheetSource : PageSource() {
    /** Rende corrente il foglio [index] e ne dà la misura, intestazioni comprese. */
    abstract fun select(index: Int): Box

    /** Il pezzo di foglio attorno alla vista; null se è ancora quello di [known]. */
    abstract fun window(view: Box, known: String): SheetPart?

    /** Cerca nel foglio corrente; dà quante volte si trova. */
    abstract fun find(query: String): Int

    /**
     * Per i file divisi in parti: cerca in tutte mentre si continua a usare quella aperta, e dà quello che si è trovato finora.
     * Un testo diverso ferma la ricerca di prima, uno vuoto la ferma soltanto.
     */
    open fun elsewhere(query: String) = Elsewhere.NONE

    /** Rende corrente un risultato della ricerca e dice dov'è la sua cella. */
    abstract fun goTo(hit: Int): Box

    /** Dà a [cell], riga per riga, il testo delle celle del foglio corrente che si vedono, finché risponde vero. */
    open fun texts(cell: (String) -> Boolean) {}

    /** Dov'è nel foglio corrente la cella [reference], come la scrive una persona; null se non c'è, con misura zero se è nascosta. Vedi [PageInfo.locate]. */
    open fun locate(reference: String): CellPlace? = null

    override fun html(part: Int) = ""
}
