package net.maxeo.casadoc.content

import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.channels.SeekableByteChannel

/** Se di un contenuto senza [Content.file] si può fare una copia in chiaro, per chi vuole per forza un percorso: vedi [ContentCopies]. */
enum class CopyRule { FREE, ASK, NEVER }

/**
 * Quello che un lettore apre: un file normale, o uno che sul disco non esiste in chiaro. Niente classi di Android: i lettori si provano sul PC.
 * Per un file normale [file] c'è, e chi ha già una strada veloce col percorso continua a usarla.
 */
interface Content {
    val name: String
    val size: Long

    /** Dall'inizio; può dare meno byte di quelli chiesti. */
    fun stream(): InputStream

    /** Ogni chiamata ne apre uno indipendente, da chiudere. */
    fun channel(): SeekableByteChannel

    val file: File? get() = null

    /** Chi non dice niente non viene mai copiato. */
    val copies: CopyRule get() = CopyRule.NEVER
}

data class FileContent(override val file: File) : Content {
    override val name: String get() = file.name
    override val size get() = file.length()
    override fun stream(): InputStream = file.inputStream()
    override fun channel(): SeekableByteChannel = FileInputStream(file).channel
}

/** Come un [File] diventa un contenuto. Le prove lo cambiano per rifare con un contenuto senza file tutte quelle dei lettori. */
internal object FileContents {
    @Volatile var make: (File) -> Content = ::FileContent
}

fun File.content(): Content = FileContents.make(this)

/**
 * L'unica regola su quello che resta in giro: di un contenuto senza file non si scrive niente sul disco, né miniature, né testo riconosciuto,
 * né il punto a cui si era, né audio di passaggio.
 */
val Content.leavesTraces get() = file != null

/** I primi [count] byte, o quelli che ci sono. */
fun Content.head(count: Int): ByteArray = stream().use { s -> ByteArray(count).let { b -> b.copyOf(s.fill(b)) } }

/** Riempie [into] finché ce n'è: un flusso può dare i byte a pezzetti. Dà quanti ne ha messi. */
internal fun InputStream.fill(into: ByteArray): Int {
    var n = 0
    while (n < into.size) n += read(into, n, into.size - n).also { if (it < 0) return n }
    return n
}

fun Content.readBytes(): ByteArray = file?.readBytes() ?: stream().use { it.readBytes() }

/** Per leggerne un pezzo qualunque, come con RandomAccessFile. */
fun Content.input(): ContentInput = file?.let(::FileInput) ?: ChannelInput(channel())
