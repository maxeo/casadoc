package net.maxeo.casadoc.web

import net.maxeo.casadoc.backup.Backups
import net.maxeo.casadoc.files.Progress
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.security.MessageDigest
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
    /** Un documento che è un video montato: si apre nell'editor di video. */
    val montage: Boolean = false,
)

/** Un posto a cui andare con un tocco; [star] è fra i preferiti dell'app, con [total] è una memoria intera, di cui [free] byte sono liberi. */
class Spot(val at: String, val name: String, val star: Boolean = false, val total: Long = 0, val free: Long = 0)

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

/** Disfa quello che si è fatto: anche lui passa da tutti i controlli. */
internal typealias Undo = (Progress, Passage) -> Done

/** Com'è andata un'operazione su più cose: quante fatte, perché la prima che non è riuscita no, e come si annulla. */
class Done(val done: Int, val problem: String? = null, internal val undo: Undo? = null)

/** Un file arrivato: il nome che ha preso e dove sta; [undo] è null se c'era già tale e quale. */
class Landed internal constructor(val at: String, val name: String, internal val undo: Undo?)

/** Un documento CasaDoc aperto: il testo e, con un [Item.at] per ognuno, le registrazioni e gli allegati. */
class Note(val title: String, val text: String, val canEdit: Boolean, val items: List<Item>)

/** Una voce del cestino; [from] è la cartella da cui viene, come si legge. */
class Binned(val at: String, val name: String, val folder: Boolean, val size: Long, val deleted: Long, val from: String)

/** Il cestino; con [locked] ci sono anche voci protette dal blocco, che si vedono solo dal telefono. */
class Bin(val items: List<Binned>, val locked: Boolean = false)

/** L'impronta che dice se un file è ancora quello che si è letto. */
internal fun digest(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/**
 * Una delle due parti che si vedono dal browser. Quello che riceve viene dalla rete: ogni [Item.at] si ricontrolla da capo, e quello che non
 * si può raggiungere è [Missing]. Tutto bloccante.
 */
interface Shelf {
    /** La cima. */
    val top: String

    fun open(at: String): Opened

    /** Le memorie e le cartelle da tenere a portata di mano. */
    fun spots(): List<Spot> = emptyList()

    /** Per nome, in tutta la parte. */
    fun search(query: String, progress: Progress): Opened

    fun serve(at: String): Served
    fun picture(at: String): File

    /** I posti che dicono di chi è [at], come [Served.origins]. */
    fun origins(at: String): List<File>

    /** Un documento CasaDoc, o null se [at] è un file. */
    fun note(at: String): Note?

    fun pack(ats: List<String>): Pack

    /** Una cartella nuova; con [free] prende un nome libero, se no un nome già preso è un errore. Dà dove sta. */
    fun folder(at: String, name: String, free: Boolean): String
    fun rename(at: String, name: String): Done

    /** Sposta o copia; un nome già preso prende un numero, non si sovrascrive e non si unisce niente. */
    fun transfer(ats: List<String>, to: String, move: Boolean, progress: Progress, passage: Passage): Done

    /** Nel Cestino, mai per sempre. */
    fun trash(ats: List<String>, progress: Progress): Done

    fun bin(): Bin

    /** Rimette dov'erano delle voci del Cestino. */
    fun restore(ats: List<String>, progress: Progress): Done

    /** Lancia se in [at] non ci stanno [size] byte. */
    fun room(at: String, size: Long)

    /** Quello che in [at] ha già il nome che prenderebbe un file, o una cartella, [name]; null se è libero. */
    fun child(at: String, name: String, folder: Boolean): Item?

    /** Un file nascosto da riempire con calma, che diventerà [name] in [at]: poi [land], o [drop]. */
    fun part(at: String, name: String, size: Long): File

    /** [part] è intero: prende il suo nome, o uno libero. Con [replace] il file che lo aveva va nel Cestino. */
    fun land(at: String, name: String, part: File, modified: Long?, replace: Boolean): Landed
    fun drop(part: File)

    /** Un file nuovo da [input], che ne ha [size]. Se si interrompe non resta niente; [sure] può ancora fermare tutto prima che abbia un nome. */
    fun receive(at: String, name: String, size: Long, modified: Long?, input: InputStream, sure: () -> Unit = {}): Landed {
        val part = part(at, name, size)
        try {
            FileOutputStream(part).use { out ->
                if (input.copyTo(out, 256 * 1024) != size) throw EOFException()
                out.fd.sync()
            }
            sure()
            return land(at, name, part, modified, false)
        } finally {
            drop(part)
        }
    }

    /** I byte di un file, o del testo di un documento, da modificare. */
    fun read(at: String, limit: Int): ByteArray

    /** Mette [bytes] al posto di quelli di impronta [expected]; falso, senza toccare niente, se intanto sono cambiati. */
    fun write(at: String, bytes: ByteArray, expected: String): Boolean

    /** Mette nel Cestino [bytes], quello che c'è in [at] e che si sta per riscrivere. */
    fun keep(at: String, bytes: ByteArray)

    /** Un altro come [at], accanto a lui e col nome suo o uno libero, con dentro [bytes]. */
    fun beside(at: String, bytes: ByteArray): Landed

    companion object {
        /** Quanti risultati si mandano al massimo. */
        const val MAX_FOUND = 1_000
    }
}
