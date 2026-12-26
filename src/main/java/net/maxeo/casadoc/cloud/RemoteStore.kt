package net.maxeo.casadoc.cloud

import java.io.Closeable
import java.io.IOException
import java.io.InputStream

/**
 * Una voce di un posto remoto. [id] la identifica per il suo servizio: un percorso per WebDAV, S3, SFTP e SMB, un codice per Drive. Chi
 * la mostra non lo interpreta. [version] cambia quando cambia il contenuto (ETag, revisione), null se il servizio non lo dice.
 * [converted]: un documento che vive solo nel servizio (Documenti Google) e si scarica convertito, per esempio in docx; non si riscrive.
 */
data class RemoteEntry(
    val id: String, val name: String, val folder: Boolean, val size: Long? = null, val modified: Long? = null, val version: String? = null, val mime: String? = null,
    val converted: Boolean = false,
)

/**
 * Un pezzo di elenco; [next] è da ridare a [RemoteStore.list] per il seguito, null se è finito. [shared]: i posti condivisi a cui si arriva
 * dalla radice, che non stanno fra le sue voci; si elencano con [RemoteStore.SHARED].
 */
class RemotePage(val entries: List<RemoteEntry>, val next: String? = null, val shared: List<RemoteEntry> = emptyList())

/** Quello che non tutti i servizi sanno fare; il resto del contratto c'è sempre. */
enum class RemoteFeature { SPACE, MOVE, TRASH, RANGE }

/** Byte usati e totali; [total] è null se non c'è un limite. */
class RemoteSpace(val used: Long, val total: Long?)

enum class RemoteProblem { AUTH, FORBIDDEN, NOT_FOUND, EXISTS, CONFLICT, OFFLINE, CERTIFICATE, FULL, BUSY, UNSUPPORTED, BROKEN }

/**
 * Un guaio col servizio. [message] è per i registri, senza segreti: quello che si mostra dipende da [problem]. Con CERTIFICATE,
 * [fingerprint] è l'impronta che il server ha mostrato e che non è quella di [RemoteAccount.trusted]: la si fa vedere e si chiede.
 */
class RemoteException(val problem: RemoteProblem, message: String, cause: Throwable? = null, val fingerprint: String? = null) : IOException(message, cause)

/**
 * Un posto remoto già collegato. I metodi bloccano il thread e si interrompono con esso; lanciano solo [RemoteException]. Solo Kotlin e Java,
 * niente classi `android.*`: si prova sul PC. Una istanza si usa da più thread insieme.
 */
interface RemoteStore : Closeable {
    /** L'[RemoteEntry.id] della cartella da cui si parte. */
    val root: String
    val features: Set<RemoteFeature>

    /** Si collega e legge la radice: dice se indirizzo e credenziali vanno bene. */
    fun check()

    fun list(folder: String, next: String? = null): RemotePage

    fun entry(id: String): RemoteEntry

    /** Il contenuto, da [from] se c'è [RemoteFeature.RANGE]. */
    fun read(id: String, from: Long = 0): InputStream

    /**
     * Scrive [size] byte in [folder] col nome [name]. Con [replacing] null non sovrascrive mai: se il nome c'è lancia EXISTS. Se no sostituisce
     * quella voce, e lancia CONFLICT se la sua versione nel frattempo è cambiata. Interrotto a metà, il file di prima resta intero.
     */
    fun write(folder: String, name: String, size: Long, source: InputStream, replacing: RemoteEntry? = null): RemoteEntry

    fun createFolder(folder: String, name: String): RemoteEntry

    fun rename(entry: RemoteEntry, name: String): RemoteEntry

    fun move(entry: RemoteEntry, folder: String): RemoteEntry

    /** Nel cestino del servizio se c'è [RemoteFeature.TRASH], se no per sempre. Una cartella va via con quello che contiene. */
    fun delete(entry: RemoteEntry)

    fun space(): RemoteSpace?

    /**
     * L'anteprima che fa il servizio di [entry], un'immagine con circa [side] punti di lato, da chiudere; null se il servizio non ne fa, o non per
     * questa voce. Chi non ne fa non la sovrascrive: l'anteprima la fa il telefono, se può.
     */
    fun thumbnail(entry: RemoteEntry, side: Int): InputStream? = null

    companion object {
        /** La cartella, che nel servizio non c'è, con i posti condivisi di [RemotePage.shared]. Ci si entra ma non ci si scrive. */
        const val SHARED = "shared-drives"
    }
}
