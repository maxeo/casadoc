package net.maxeo.casadoc.web

import net.maxeo.casadoc.backup.Backups
import net.maxeo.casadoc.files.Progress
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.CancellationException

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

/**
 * Un file da mandare. [source] è dove si legge adesso; con [make] è un documento, e il file da mandare lo si scrive al momento. [origins] sono i
 * posti che dicono di chi è anche se intanto cambia nome: è quello che si dà a [Passage.from].
 */
class Served(val name: String, val size: Long, val modified: Long, val source: File, val origins: List<File>, val make: ((File) -> Unit)? = null)

/** Una voce di uno ZIP: [path] coi suoi percorsi, e una cartella se non ha [served]. */
class Packed(val path: String, val modified: Long, val served: Served?)

/** Quello che va in uno ZIP; [skipped] sono le copie di sicurezza che non ci vanno. */
class Pack(val entries: List<Packed>, val skipped: Int)

/**
 * Dei file che si stanno mandando o copiando. Chi lavora dice prima da dove vengono ([from]) e chiama [check] a ogni pezzo e subito prima di
 * dare il nome a quello che ha scritto; chi porta un file in Cassaforte chiama [forget], e da lì in poi [check] ferma tutto.
 */
class Passage(private val alive: () -> Boolean) {
    @Volatile private var sources: Collection<File> = emptyList()
    @Volatile private var piece: File? = null

    /** Un originale è entrato in Cassaforte. */
    @Volatile var stopped = false
        private set

    /** Da adesso si lavora su [files], e non più su quelli di prima. Di un documento la sua cartella, non il file: quello può cambiare nome. */
    fun from(files: Collection<File>) {
        sources = files
    }

    /** Fa [block] con [copy], una copia di passaggio in chiaro: alla fine non c'è più, comunque vada. */
    fun <T> through(copy: File, block: (File) -> T): T {
        piece = copy
        try {
            return block(copy)
        } finally {
            piece = null
            copy.delete()
        }
    }

    fun check() {
        if (stopped || !alive()) throw CancellationException()
    }

    /** [input], controllato a ogni lettura. */
    fun watched(input: InputStream): InputStream = object : FilterInputStream(input) {
        override fun read(): Int {
            check()
            return super.read()
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            check()
            return super.read(b, off, len)
        }
    }

    internal fun forget(files: Collection<File>) {
        if (sources.none { source -> files.any { it.startsWith(source) || source.startsWith(it) } }) return
        stopped = true
        piece?.delete()
    }
}

/**
 * Un nome come lo confronta la memoria di un telefono, che secondo la versione di Android non guarda maiuscole, lettere equivalenti e segni
 * invisibili, e su una scheda nemmeno i punti in fondo. Serve solo per i controlli: nei nomi veri quei segni restano, ce li hanno le faccine.
 */
internal fun folded(name: String): String = if (name.all { it in ' '..'~' }) name.lowercase(Locale.ROOT).trimEnd('.', ' ') else
    Normalizer.normalize(name.replace(IGNORED, ""), Normalizer.Form.NFD).uppercase(Locale.ROOT).lowercase(Locale.ROOT).replace(IGNORED, "").trimEnd('.', ' ')

// i «Default_Ignorable_Code_Point» di Unicode, e quelli di controllo
private val IGNORED = Regex("[\\p{Cc}\\p{Cf}\\u034F\\u115F\\u1160\\u17B4\\u17B5\\u180B-\\u180F\\u2065\\u3164\\uFE00-\\uFE0F\\uFFA0\\uFFF0-\\uFFF8\\x{E0000}-\\x{E0FFF}]")

/** Il nome di una copia di sicurezza, anche travestito o con altro in fondo. */
internal fun namedBackup(name: String) = Backups.EXTENSION in folded(name)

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

    /** I posti che dicono di chi è [at], come [Served.origins]. */
    fun origins(at: String): List<File>

    /** Il testo di un documento CasaDoc, o null se [at] è un file. */
    fun text(at: String): String?

    fun pack(ats: List<String>): Pack

    /** Una cartella nuova; con [free] prende un nome libero, se no un nome già preso è un errore. Dà dove sta. */
    fun folder(at: String, name: String, free: Boolean): String
    fun rename(at: String, name: String)

    /** Sposta o copia; un nome già preso prende un numero, non si sovrascrive e non si unisce niente. */
    fun transfer(ats: List<String>, to: String, move: Boolean, progress: Progress, passage: Passage): Done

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
