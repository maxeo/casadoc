package net.maxeo.casadoc.archive

import androidx.annotation.StringRes
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText
import java.io.Closeable
import java.io.File
import java.io.IOException

/** Una riga di una cartella dell'archivio; di una cartella [size] e [count] sono di tutto quello che contiene. Una misura che l'archivio non dice è 0. */
class ArchiveEntry(val path: String, val folder: Boolean, val size: Long, val count: Int, val modified: Long = 0) {
    val name get() = path.substringAfterLast('/')
}

/** L'archivio, o un file dentro, chiede una password: quella data manca o è sbagliata. */
class PasswordException(val wrong: Boolean) : Exception(), ShownProblem {
    override val text = UiText(if (wrong) R.string.archive_password_wrong else R.string.archive_password_needed)
    override val message get() = text.toString()
}

/** Dei file estratti qualcuno, [names], era rovinato e manca: gli altri sono al loro posto. */
class DamagedException(val names: List<String>, val all: Boolean) : IOException(), ShownProblem {
    override val text = when {
        all -> UiText(R.string.archive_all_damaged)
        names.size == 1 -> UiText(R.string.archive_one_damaged, names[0].take(60))
        else -> UiText.plural(R.plurals.archive_some_damaged, names.size, names.size)
    }
    override val message get() = text.toString()
}

/**
 * Un archivio da sfogliare a cartelle. I nomi scritti dentro servono solo a mostrarlo: non decidono mai dove si scrive.
 * Chi legge può ricevere [PasswordException] (si riapre con quella giusta), StorageException se finisce lo spazio, CasadocException per il resto.
 */
interface Archive : Closeable {
    /** Le cartelle e poi i file dentro [path] («a/b», vuoto per la radice), in ordine di nome. */
    fun list(path: String): List<ArchiveEntry>

    /** Tutti i file, di ogni cartella, nell'ordine in cui stanno nell'archivio. */
    fun files(): List<ArchiveEntry>

    /** Vero se dentro ci sono più file di quanti se ne mostrano. */
    val truncated: Boolean get() = false

    /** L'archivio finisce a metà: dopo le voci che ci sono ce n'erano forse altre. */
    val cut: Boolean get() = false

    /** Vero se ogni file si legge da solo; se no bisogna ripartire ogni volta dall'inizio. */
    val direct: Boolean get() = false

    /** Il nome che [entry] ha sul disco dopo l'estrazione. */
    fun diskName(entry: ArchiveEntry): String = Names.forDisk(entry.name)

    /** Il contenuto di un file, se non supera [limit] byte. */
    fun read(entry: ArchiveEntry, limit: Int): ByteArray

    /** Scrive un file dell'archivio in [target]. */
    fun extract(entry: ArchiveEntry, target: File)

    /**
     * Estrae in [folder] tutto quello che sta sotto [path], senza mai uscirne e senza sostituire quello che c'è già. Dalla radice escono anche
     * i file oltre quelli che si mostrano. Falso se qualcosa può essere rimasto fuori.
     */
    fun extractAll(path: String, folder: File, progress: Progress): Boolean

    /**
     * Come [extractAll], per dei file e delle cartelle scelti tutti nella stessa cartella dell'archivio; ma delle cartelle escono solo i file che
     * si mostrano, e se potrebbero essercene altri dà falso.
     */
    fun extract(entries: List<ArchiveEntry>, folder: File, progress: Progress): Boolean
}

/** Gli archivi che si possono creare; [about] dice a che cosa va bene ognuno. */
enum class ArchiveFormat(val extension: String, @StringRes val about: Int) {
    ZIP("zip", R.string.archive_zip_detail),
    SEVEN_ZIP("7z", R.string.archive_7z_detail),
    TAR_GZ("tar.gz", R.string.archive_tar_gz_detail),
    TAR_XZ("tar.xz", R.string.archive_tar_xz_detail),
    TAR("tar", R.string.archive_tar_detail),
}

/** Quanto comprimere: più piccolo vuol dire più lento. */
enum class CompressionLevel(@StringRes val label: Int) { STORE(R.string.archive_level_store), FAST(R.string.archive_level_fast), NORMAL(R.string.archive_level_normal), BEST(R.string.archive_level_best) }
