package net.maxeo.casadoc.ui.files

import androidx.annotation.StringRes
import net.maxeo.casadoc.R
import net.maxeo.casadoc.cloud.RemoteEntry
import net.maxeo.casadoc.cloud.RemoteStore
import net.maxeo.casadoc.files.Category
import net.maxeo.casadoc.files.FileEntry
import java.io.File

/** Dove ci si trova dentro «Telefono». */
sealed interface Place {
    data object Home : Place
    data class Folder(val file: File) : Place

    /** La ricerca in [root] e sotto; null è in tutte le memorie. */
    data class Search(val root: File?) : Place
    data class Kind(val category: Category) : Place
    data object Recent : Place

    /** Download senza l'accesso ai file: nel selettore ci si salva, ma non si vede che cosa c'è. */
    data object Downloads : Place
    data object Largest : Place
    data object Same : Place
    data object Similar : Place
    data object Bin : Place
    data object Cleanup : Place
    data class Old(val kind: OldFiles) : Place

    /** Una cartella di un collegamento, con quelle che ci portano: la prima è la sua cima. */
    data class Remote(val account: String, val steps: List<Step>) : Place {
        /** L'elenco dei posti condivisi: ci si entra, ma non ci si mette niente. */
        val isShared get() = steps.last().id == RemoteStore.SHARED
    }

    /** Il modulo di un collegamento, nuovo o ([id]) da modificare. */
    data class Connect(val id: String?) : Place
}

/** Una cartella di un collegamento: il nome da mostrare non basta a ritrovarla. */
data class Step(val id: String, val name: String)

/** File che di solito non servono più. */
enum class OldFiles(@StringRes val label: Int, @StringRes val detail: Int, val days: Int) {
    DOWNLOADS(R.string.files_old_downloads, R.string.files_old_downloads_detail, 90),
    SCREENSHOTS(R.string.files_old_screenshots, R.string.files_old_screenshots_detail, 30),
    INSTALLERS(R.string.files_installers, R.string.files_installers_detail, 0),
}

/** Quanti sono e quanto occupano. */
class Amount(val count: Int, val size: Long)

/** Quello che «Pulizia» propone, con quanto si libera. */
class CleanupHome(val bin: Amount, val old: Map<OldFiles, Amount>, val used: Long, val system: SystemSpace)

/** Quello che Android tiene per sé: [reserved] è dentro la memoria usata, [outside] fuori, nelle sue partizioni. */
class SystemSpace(val reserved: Long, val outside: Long)

/** Quello che si legge per la pagina iniziale. */
class PhoneHome(val volumes: List<Volume>, val shortcuts: List<Shortcut>, val favorites: List<FileEntry>, val recent: List<FileEntry>, val trashed: Int)

enum class PasteMode { COPY, MOVE, EXTRACT }

/** File scelti che aspettano la cartella d'arrivo. Quelli di un collegamento sono in [from], e di [files] contano solo i nomi. */
class Clipboard(val files: List<File>, val mode: PasteMode, val from: RemotePick? = null)

/** Voci scelte in un collegamento. */
class RemotePick(val account: String, val entries: List<RemoteEntry>)

/** Un archivio che chiede la password per estrarsi in [folder]. */
class Locked(val archive: File, val folder: File, val wrong: Boolean)
