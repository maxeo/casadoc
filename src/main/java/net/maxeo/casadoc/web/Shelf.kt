package net.maxeo.casadoc.web

import net.maxeo.casadoc.files.Progress
import java.io.File
import java.io.InputStream

/** Quello che si è chiesto non c'è, o da qui non si può sapere che c'è: chi guarda non deve distinguere i due casi. */
class Missing : Exception()

/** Una riga di un elenco. [at] dice dove sta, e solo chi l'ha scritto lo sa leggere. */
class Item(
    val at: String, val name: String, val folder: Boolean, val size: Long, val modified: Long,
    /** Il file di cui fare la miniatura, se ce n'è uno. */
    val picture: File? = null,
    /** Un documento CasaDoc, di cui si legge il testo. */
    val document: Boolean = false,
)

/** Una cartella aperta: [trail] sono quelle da attraversare, dalla cima fino a lei. Con [more] non è tutto. */
class Opened(val trail: List<Pair<String, String>>, val items: List<Item>, val more: Boolean = false)

/** Un file da mandare. [source] è l'originale; con [make] è un documento, e il file da mandare lo si scrive al momento. */
class Served(val name: String, val size: Long, val modified: Long, val source: File, val make: ((File) -> Unit)? = null)

/** Una voce di uno ZIP: [path] coi suoi percorsi, e una cartella se non ha [served]. */
class Packed(val path: String, val modified: Long, val served: Served?)

/** Com'è andata un'operazione su più cose: quante fatte, e perché la prima che non è riuscita no. */
class Done(val done: Int, val problem: String? = null)

/**
 * Una delle due parti che si vedono dal browser. Quello che riceve viene dalla rete: ogni [Item.at] si ricontrolla da capo, e quello che non
 * si può raggiungere è [Missing]. Tutto bloccante.
 */
interface Shelf {
    /** La cima. */
    val top: String

    fun open(at: String): Opened

    /** Per nome, in tutta la parte. */
    fun search(query: String, progress: Progress): Opened

    fun serve(at: String): Served
    fun picture(at: String): File

    /** Il testo di un documento CasaDoc, o null se [at] è un file. */
    fun text(at: String): String?

    fun pack(ats: List<String>): List<Packed>

    /** Una cartella nuova; con [free] prende un nome libero, se no un nome già preso è un errore. Dà dove sta. */
    fun folder(at: String, name: String, free: Boolean): String
    fun rename(at: String, name: String)

    /** Sposta o copia; un nome già preso prende un numero, non si sovrascrive e non si unisce niente. */
    fun transfer(ats: List<String>, to: String, move: Boolean, progress: Progress): Done

    /** Nel Cestino, mai per sempre. */
    fun trash(ats: List<String>, progress: Progress): Done

    /** Lancia se in [at] non ci stanno [size] byte. */
    fun room(at: String, size: Long)

    /** Un file nuovo da [input], che ne ha [size]; dà il nome che ha preso. Se si interrompe non resta niente. */
    fun receive(at: String, name: String, size: Long, modified: Long?, input: InputStream): String

    companion object {
        /** Quanti risultati si mandano al massimo. */
        const val MAX_FOUND = 1_000
    }
}
