package net.maxeo.casadoc.cloud

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.UnknownServiceException
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/** Quante voci al massimo si leggono di una cartella: oltre, o è un server ostile o non si può mostrare. */
internal const val MAX_ENTRIES = 200_000
internal const val CONNECT_TIMEOUT_MS = 15_000
internal const val READ_TIMEOUT_MS = 60_000

internal fun RemoteAccount.field(f: RemoteField): String = fields[f]?.trim().orEmpty()

/** La cartella di partenza scritta dall'utente, a pezzi: senza barre doppie e senza uscire con «..». */
internal fun segments(path: String): List<String> = path.split('/').filter { it.isNotEmpty() && it != "." }.onEach { if (it == "..") throw RemoteException(RemoteProblem.UNSUPPORTED, "cartella con ..") }

/** Il nome di un file che si crea: non deve poter indicare un altro posto. */
internal fun checkedName(name: String): String =
    if (isName(name) && name.toByteArray().size <= 1000) name else throw RemoteException(RemoteProblem.UNSUPPORTED, "nome non ammesso")

/** Un nome arrivato dal server: quelli che indicherebbero un altro posto non si mostrano. */
internal fun isName(name: String) = name.isNotEmpty() && name.length <= 1000 && name != "." && name != ".." && '/' !in name && '\u0000' !in name

/** Il nome provvisorio di un file che sta arrivando. Non «.part», che Nextcloud vieta. */
internal fun partName() = ".casadoc-${UUID.randomUUID()}.tmp"

internal fun checkNotInside(moved: String, folder: String) {
    if ("$folder/".startsWith("${moved.trimEnd('/')}/")) throw RemoteException(RemoteProblem.UNSUPPORTED, "una cartella non va dentro se stessa")
}

/** Se [now] non è più la voce che l'utente ha visto. Senza versioni si guardano grandezza e data. */
internal fun changed(seen: RemoteEntry, now: RemoteEntry) =
    if (seen.version != null && now.version != null) seen.version != now.version else seen.size != now.size || seen.modified != now.modified

/** «host», «host:porta», «[::1]:porta», con davanti qualunque «schema://» o «\\»; quello che segue l'host sono cartelle. */
internal class HostAddress(address: String, port: String) {
    val host: String
    val port: Int?
    val rest: List<String>

    init {
        val parts = address.trim().substringAfter("://").replace('\\', '/').trim('/').split('/')
        val at = parts[0].substringAfterLast('@')
        val v6 = at.startsWith("[")
        host = if (v6) at.substring(1).substringBefore(']') else if (at.count { it == ':' } > 1) at else at.substringBefore(':')
        val own = if (v6) at.substringAfter("]:", "") else if (at.count { it == ':' } == 1) at.substringAfter(':') else ""
        val text = port.trim().ifEmpty { own }
        this.port = text.toIntOrNull()?.takeIf { it in 1..65535 }
        rest = parts.drop(1).filter { it.isNotEmpty() }
        if (host.isEmpty() || (text.isNotEmpty() && this.port == null)) throw RemoteException(RemoteProblem.UNSUPPORTED, "indirizzo non valido")
    }
}

private val watch = ScheduledThreadPoolExecutor(1) { r -> Thread(r, "remote-watch").apply { isDaemon = true } }.apply {
    removeOnCancelPolicy = true
    setKeepAliveTime(10, TimeUnit.SECONDS)
    allowCoreThreadTimeOut(true)
}

/**
 * Esegue [block] e, se nel frattempo il thread viene interrotto, chiama [abort]: chi legge da un socket non si accorge dell'interruzione, ma
 * di un socket chiuso sì. L'interruzione resta segnata.
 */
internal fun <T> abortable(abort: () -> Unit, block: () -> T): T {
    val thread = Thread.currentThread()
    val task = watch.scheduleWithFixedDelay({ if (thread.isInterrupted) runCatching(abort) }, 200, 200, TimeUnit.MILLISECONDS)
    try {
        return block()
    } finally {
        task.cancel(false)
    }
}

/** Per rimettere a posto dopo un guaio: funziona anche se il thread è stato interrotto, e non copre il guaio con un altro. */
internal fun tidy(block: () -> Unit) {
    val interrupted = Thread.interrupted()
    try {
        block()
    } catch (_: Exception) {
    } finally {
        if (interrupted) Thread.currentThread().interrupt()
    }
}

/** Il certificato o la chiave del server non sono di fiducia. */
internal class UntrustedException(val fingerprint: String, message: String, cause: Throwable? = null) : java.security.cert.CertificateException(message, cause)

/** A rompersi è stato il file che si stava mandando, non la rete. */
internal class SourceException(message: String, cause: Throwable? = null) : IOException(message, cause)

private fun Throwable.causes() = generateSequence(this) { it.cause }.take(12)

/** Qualunque guaio diventa una [RemoteException]. Il testo è solo il tipo del guaio: quello delle librerie può contenere indirizzi e nomi. */
internal fun remote(e: Throwable): RemoteException {
    val all = e.causes().toList()
    all.firstNotNullOfOrNull { it as? RemoteException }?.let { return it }
    val what = all.joinToString(" < ") { it.javaClass.simpleName }
    all.firstNotNullOfOrNull { it as? UntrustedException }?.let { return RemoteException(RemoteProblem.CERTIFICATE, what, e, it.fingerprint) }
    val interrupted = all.any { it is InterruptedException || (it is InterruptedIOException && it !is SocketTimeoutException && it.message != "timeout") }
    // la libreria può aver consumato l'interruzione
    if (all.any { it is InterruptedException }) Thread.currentThread().interrupt()
    if (interrupted || Thread.currentThread().isInterrupted) return RemoteException(RemoteProblem.OFFLINE, "interrotto: $what", e)
    return RemoteException(
        when {
            all.any { it is SourceException } -> RemoteProblem.BROKEN
            all.any { it is UnknownServiceException } -> RemoteProblem.UNSUPPORTED
            all.any { it is SSLException && it.causes().none { c -> c is EOFException || c is java.net.SocketException } } -> RemoteProblem.BROKEN
            // senza il permesso INTERNET Android lancia SecurityException
            all.any { it is IOException || it is SecurityException || it is java.util.concurrent.TimeoutException } -> RemoteProblem.OFFLINE
            all.any { it is IllegalArgumentException } -> RemoteProblem.UNSUPPORTED
            else -> RemoteProblem.BROKEN
        },
        what, e,
    )
}

/** Esegue [block] con [abort] pronto e lancia solo [RemoteException]. */
internal inline fun <T> remotely(noinline abort: () -> Unit = {}, crossinline block: () -> T): T = try {
    if (Thread.currentThread().isInterrupted) throw InterruptedIOException("prima di cominciare")
    abortable(abort) { block() }
} catch (e: Exception) {
    throw remote(e)
}

/** Esattamente [size] byte di [source]: se finisce prima è un guaio, così non si scrive mai un file mozzo. */
internal class ExactSource(private val source: InputStream, val size: Long) : InputStream() {
    var left = size
        private set

    override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 255 }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (left == 0L) return -1
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException("interrotto")
        val n = try {
            source.read(b, off, minOf(len.toLong(), left).toInt())
        } catch (e: IOException) {
            throw SourceException("lettura della fonte", e)
        }
        if (n < 0) throw SourceException("la fonte è finita prima")
        left -= n
        return n
    }

    /** I prossimi [max] byte, o quelli che restano. */
    fun chunk(max: Int): ByteArray {
        val out = ByteArray(minOf(max.toLong(), left).toInt())
        var at = 0
        while (at < out.size) at += read(out, at, out.size - at)
        return out
    }
}

/** Il contenuto di un file remoto, che lancia solo [RemoteException]. [expected] sono i byte attesi: se finisce prima è caduta la rete. */
internal class RemoteInput(private val source: InputStream, private var expected: Long?, private val abort: () -> Unit, private val done: () -> Unit = {}) : InputStream() {
    private var closed = false

    override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 255 }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (expected == 0L) return -1
        return remotely(abort) {
            if (closed) throw IOException("chiuso")
            var n: Int
            // alcune librerie danno 0 byte invece di aspettare
            do n = source.read(b, off, len) while (n == 0)
            val left = expected
            if (left != null) {
                if (n < 0) throw EOFException("finito prima")
                n = minOf(n.toLong(), left).toInt()
                expected = left - n
            }
            n
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        // chiudere non deve aspettare il resto del file né lanciare
        tidy { source.close() }
        tidy(done)
    }
}

internal fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

internal fun sha256(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)
