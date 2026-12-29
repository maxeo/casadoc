package net.maxeo.casadoc.video

import net.maxeo.casadoc.files.entries
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonException
import net.maxeo.casadoc.photoedit.Drafts
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** Un progetto com'è sul disco. */
internal class SavedProject(val file: File, val bytes: ByteArray, val project: VideoProject)

/** Di che cosa è un file che un progetto usa. */
internal sealed interface Spot {
    /** Del telefono: sta dov'è. */
    data object Phone : Spot

    /** Uno dei progetti e di nessun altro: in una copia va con loro. [path] parte dalla cartella dei file dell'app. */
    sealed interface Own : Spot {
        val name: String
        val path: String
    }

    /** Una voce registrata nell'editor e rimasta nell'app. */
    class Voice(override val name: String) : Own {
        override val path get() = "${ProjectPlace.VOICES}/$name"
    }

    /** Un'immagine fatta dall'editor (vedi `library/MadeFiles.kt`). */
    class Made(override val name: String) : Own {
        override val path get() = "${ProjectPlace.MADE}/$name"
    }

    /** Di un documento della libreria: [rest] parte dalla sua cartella. */
    class Document(val id: String, val rest: String) : Spot

    /** Un file che mancava già aprendo il progetto di un altro programma: [rest] ne ha il nome, per cercarlo. */
    class Missing(val rest: String) : Spot

    /** Un posto dell'app da cui un progetto non può prendere niente. */
    data object Nowhere : Spot
}

/** Dove l'app tiene i progetti dell'editor video e quello che è solo loro; [files] è la cartella dei suoi file. Senza dipendenze da Android. */
class ProjectPlace(files: File) {
    internal val files: File = files.absoluteFile.normalize()
    internal val folder = File(this.files, "video-projects")
    internal val voices = File(this.files, VOICES)
    internal val made = File(this.files, MADE)
    private val drafts = File(this.files, Drafts.FOLDER)
    internal val base: String = this.files.invariantSeparatorsPath

    /** Quelli che l'editor mostra. Uno che non è un progetto si salta, uno che il disco non dà ferma tutto: chi copia lo crederebbe eliminato. */
    internal fun all(): List<SavedProject> = if (Files.notExists(folder.toPath())) emptyList()
        else folder.entries().filter { it.isFile && it.extension == "json" }.sortedBy { it.name }.mapNotNull(::read)

    private fun read(file: File): SavedProject? {
        val bytes = try {
            file.readBytes()
        } catch (e: IOException) {
            // eliminato intanto
            if (Files.notExists(file.toPath())) return null else throw e
        }
        return parse(bytes, file.nameWithoutExtension)?.let { SavedProject(file, bytes, it) }
    }

    /** Quali dei [names] di `shots/made` sono citati da un progetto. In uno che non si legge, rovinato o più nuovo, basta che ci sia scritto il nome. */
    internal fun citing(names: Set<String>): Set<String> {
        val found = HashSet<String>()
        if (Files.notExists(folder.toPath())) return found
        for (file in folder.entries()) if (file.isFile && file.extension == "json") {
            val bytes = try {
                file.readBytes()
            } catch (e: IOException) {
                if (Files.notExists(file.toPath())) continue else throw e
            }
            val text = String(bytes)
            names.filterTo(found) { it in text }
            parse(bytes, file.nameWithoutExtension)?.files?.mapNotNullTo(found) { f -> (spot(f, base) as? Spot.Made)?.name?.takeIf { it in names } }
        }
        return found
    }

    /**
     * Quali dei [names] di `shots/made` sono scritti nelle bozze dell'editor di foto: una modifica finita ma non ancora entrata nel montaggio sta solo lì, e ci resta
     * anche se l'app si chiude.
     */
    internal fun drafted(names: Set<String>): Set<String> {
        val found = HashSet<String>()
        if (Files.notExists(drafts.toPath())) return found
        for (folder in drafts.entries()) {
            val draft = File(folder, Drafts.FILE)
            val text = try {
                draft.readText()
            } catch (e: IOException) {
                if (Files.notExists(draft.toPath())) continue else throw e
            }
            names.filterTo(found) { it in text }
        }
        return found
    }

    private var readers = 0

    /** Mentre [block] legge i progetti e i loro file, [changing] non fa niente. */
    internal fun <T> reading(block: () -> T): T {
        synchronized(this) { readers++ }
        try {
            return block()
        } finally {
            synchronized(this) { readers-- }
        }
    }

    /** Fa [block], che toglie dei file, solo se nessuno li sta leggendo. */
    @Synchronized internal fun changing(block: () -> Unit) {
        if (readers == 0) block()
    }

    /** Il file [rest] del documento [id]. */
    internal fun inDocument(id: String, rest: String) = File(files, "$DOCUMENTS$id/$rest")

    internal fun missing(name: String) = File(files, MISSING + name)

    /** [p] coi file che dà [to]; per quelli che non dà resta un posto vuoto, senza nemmeno il nome. */
    internal fun move(p: VideoProject, to: (File) -> File?): VideoProject {
        val places = p.files.withIndex().associate { (i, f) -> f to (to(f) ?: missing("${i + 1}")) }
        return p.withFiles(places::getValue)
    }

    internal companion object {
        const val VOICES = "shots/voice"
        const val MADE = "shots/made"
        private const val DOCUMENTS = "library/documents/"
        private const val MISSING = "video-projects/missing/"

        fun parse(bytes: ByteArray, id: String): VideoProject? = try {
            VideoProjects.read(Json.parse(String(bytes))).takeIf { it.id == id && VideoProjects.validId(id) }
        } catch (e: JsonException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }

        /** Di quale cartella dei progetti è [path], che parte da quella dei file dell'app; null se non è di nessuna. */
        fun own(path: String): Spot.Own? {
            fun name(folder: String) = path.removePrefix("$folder/").takeIf { path.startsWith("$folder/") && it.isNotEmpty() && '/' !in it }
            return name(VOICES)?.let(Spot::Voice) ?: name(MADE)?.let(Spot::Made)
        }

        /** Dove porta [file], scritto da un'app che aveva i suoi file in [base]. */
        fun spot(file: File, base: String): Spot {
            val path = file.normalize().invariantSeparatorsPath
            // lo spazio delle app: di lì un progetto usa solo quello che è suo o di un documento
            if (!path.startsWith("$base/")) return if (path.startsWith("/data/")) Spot.Nowhere else Spot.Phone
            val inner = path.removePrefix("$base/")
            fun after(prefix: String) = inner.removePrefix(prefix).takeIf { inner.startsWith(prefix) && it.isNotEmpty() }
            own(inner)?.let { return it }
            after(DOCUMENTS)?.let { return if ('/' in it) Spot.Document(it.substringBefore('/'), it.substringAfter('/')) else Spot.Nowhere }
            return after(MISSING)?.takeIf { '/' in it }?.let(Spot::Missing) ?: Spot.Nowhere
        }
    }
}
