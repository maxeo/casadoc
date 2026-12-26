package net.maxeo.casadoc.books

import net.maxeo.casadoc.files.FileList
import java.text.Normalizer
import java.util.Locale

/** Come si può prendere un libro dello scaffale: da leggere, da ascoltare o tutt'e due. */
enum class BookKind { READ, LISTEN, BOTH }

/** Quali libri mostrare. */
enum class ShelfFilter { ALL, READ, LISTEN, BOTH }

/** In che ordine. */
enum class ShelfOrder { RECENT, TITLE, AUTHOR, PROGRESS }

/**
 * Un libro sullo scaffale. [path] è il file del testo o, per un libro solo da ascoltare, quello del primo audio; [cover] la copertina
 * già pronta nella cache, se c'è. [folder] è la cartella di Documenti in cui sta (null se in cima o se è sul telefono), [document]
 * la sua voce: un libro di una cartella chiusa non si mostra finché non si sblocca.
 */
data class ShelfBook(
    val key: String,
    val title: String,
    val author: String,
    val path: String,
    val kind: BookKind,
    val cover: String? = null,
    val progress: Double = 0.0,
    val opened: Long = 0,
    val document: String? = null,
    val folder: String? = null,
    /** Il capitolo a cui si è, -1 se non si è mai aperto. */
    /** Il titolo del capitolo in cui si è; vuoto se non ne ha. */
    val chapter: String = "",
) {
    val finished get() = progress >= BookRecord.FINISHED
    val new get() = opened == 0L && progress <= 0.0
    val canRead get() = kind != BookKind.LISTEN
    val canListen get() = true
}

/** Filtri, ricerca e ordine dello scaffale: senza Android, così si provano sul PC. */
object Shelf {
    fun show(books: List<ShelfBook>, filter: ShelfFilter, query: String, order: ShelfOrder, locale: Locale = Locale.getDefault()): List<ShelfBook> {
        val wanted = plain(query.trim())
        val chosen = books.filter { b ->
            val kind = when (filter) {
                ShelfFilter.ALL -> true
                ShelfFilter.READ -> b.kind == BookKind.READ
                ShelfFilter.LISTEN -> b.kind == BookKind.LISTEN
                ShelfFilter.BOTH -> b.kind == BookKind.BOTH
            }
            kind && (wanted.isEmpty() || wanted in plain(b.title) || wanted in plain(b.author))
        }
        // come i file del telefono: «Bosco 9» prima di «Bosco 50»
        val words = FileList.NameOrder(locale)
        val byTitle = Comparator<ShelfBook> { a, b -> words.compare(a.title, b.title) }
        return chosen.sortedWith(when (order) {
            // quelli mai aperti dopo, per titolo
            ShelfOrder.RECENT -> compareByDescending<ShelfBook> { it.opened }.then(byTitle)
            ShelfOrder.TITLE -> byTitle
            ShelfOrder.AUTHOR -> Comparator<ShelfBook> { a, b -> words.compare(a.author.ifBlank { "\uffff" }, b.author.ifBlank { "\uffff" }) }.then(byTitle)
            ShelfOrder.PROGRESS -> compareByDescending<ShelfBook> { if (it.finished) -1.0 else it.progress }.then(byTitle)
        })
    }

    /** Quello da proporre in «Continua»: l'ultimo aperto, se non è finito. */
    fun continuing(books: List<ShelfBook>): ShelfBook? = books.filter { it.opened > 0 && !it.finished }.maxByOrNull { it.opened }

    fun plain(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(MARKS, "")

    private val MARKS = Regex("\\p{M}+")
}
