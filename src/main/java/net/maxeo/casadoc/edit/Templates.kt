package net.maxeo.casadoc.edit

import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.FileEntry
import net.maxeo.casadoc.files.FileList
import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.SortOrder
import net.maxeo.casadoc.files.present
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.library.Library
import java.io.File
import java.io.InputStream

/** Un file da cui partire, o una cartella che ne contiene. */
class Template(val entry: FileEntry, private val source: () -> InputStream) {
    val name get() = entry.name
    fun open(): InputStream = source()

    /** Il nome scritto da chi usa l'app, con l'estensione del modello se l'ha tolta o cambiata. */
    fun fileName(typed: String): String {
        val extension = FileNames.split(name, entry.folder).second
        val clean = typed.trim().trimEnd('.', ' ')
        return if (clean.endsWith(extension, ignoreCase = true)) clean else clean + extension
    }

    val isCasadoc: Boolean by lazy { FileTypes.extensionOf(name) == "casadoc" || open().use { s -> CasadocFormat.isCasadoc(ByteArray(8).also { s.read(it) }) } }

    /** Il titolo di un casadoc nato da qui. */
    private fun title(fileName: String) = FileNames.split(fileName, false).first.ifBlank { fileName }

    /** Una copia identica in una cartella del telefono; un casadoc prende un'identità sua, se no aprendolo si direbbe che c'è già. */
    fun copyTo(place: NewPlace.Phone, typed: String, library: Library): File {
        val name = fileName(typed)
        if (File(place.folder, name).present()) throw FileProblem(UiText(R.string.files_name_taken, name))
        return place.create(name, entry.size) { target ->
            open().use { input -> if (isCasadoc) library.writeFrom(input, title(name), target) else target.outputStream().use { input.copyTo(it, 256 * 1024) } }
        }
    }

    /** Una copia fra i documenti, e ne dà l'id: un file com'è, o un casadoc se il modello lo è. */
    fun copyTo(place: NewPlace.Documents, typed: String, library: Library): String {
        val name = fileName(typed)
        return open().use { if (isCasadoc) library.createFrom(it, title(name), place.folder) else library.createFile(it, name, place.folder) }
    }
}

/** I modelli che l'app ha con sé, una cartella per lingua. */
interface BaseTemplates {
    /** Quello che c'è in [path]: le lingue se è vuoto, i modelli di una lingua se è il suo codice. */
    fun list(path: String): List<String>
    fun open(path: String): InputStream
}

/**
 * I modelli: i file che stanno in una cartella vera del telefono, [PATH], nella memoria [volume]. Quelli di base ci si copiano una volta
 * sola, e [done] è il segno che è già successo: chi li cancella non se li ritrova. Tutto bloccante.
 */
class Templates(volume: File, private val base: BaseTemplates, private val done: File) {
    val folder = File(volume, PATH)
    private val place = NewPlace.Phone(folder, volume)

    // la lingua chiesta, se no l'inglese, se no l'italiano, se no quella che c'è
    private fun paths(language: String): List<String> {
        val chosen = (listOf(language, "en", "it") + base.list("").sorted()).firstOrNull { base.list(it).isNotEmpty() } ?: return emptyList()
        return base.list(chosen).map { "$chosen/$it" }
    }

    /** Fa la cartella, e la prima volta ci mette i modelli di base; dà i file nuovi. */
    @Synchronized
    fun prepare(language: String): List<File> {
        if (!folder.isDirectory && !folder.mkdirs()) throw FileProblem(UiText(R.string.edit_templates_folder_failed))
        if (done.exists()) return emptyList()
        return restore(language).also {
            done.parentFile?.mkdirs()
            done.createNewFile()
        }
    }

    /** Rimette i modelli di base che mancano; quelli che ci sono non si toccano, anche se cambiati. Dà i file nuovi. */
    @Synchronized
    fun restore(language: String): List<File> = paths(language).filter { !File(folder, it.substringAfter('/')).present() }.map { path ->
        place.create(path.substringAfter('/'), 0) { target -> base.open(path).use { input -> target.outputStream().use { input.copyTo(it) } } }
    }

    /** I modelli e le cartelle in [at], in ordine di nome e senza quelli nascosti; null se non si legge. */
    fun list(at: File = folder): List<Template>? = FileList.list(at, SortOrder(), hidden = false)?.map { e -> Template(e) { e.file.inputStream() } }

    /** I modelli di base presi dall'app, per chi non le ha dato l'accesso ai file. */
    fun builtIn(language: String): List<Template> {
        val all = paths(language).associateBy { it.substringAfter('/') }
        val entries = all.map { (name, path) -> FileEntry(File(name), false, base.open(path).use { it.readBytes().size.toLong() }, 0) }
        return FileList.sort(entries, SortOrder()).map { e -> Template(e) { base.open(all.getValue(e.name)) } }
    }

    /**
     * Quanti modelli si vedono, anche nelle sottocartelle. Senza l'accesso ai file ([granted] falso) si vedono solo quelli di base; prima
     * della prima apertura contano anche quelli di base che arriveranno.
     */
    fun count(language: String, granted: Boolean): Int {
        if (!granted) return paths(language).size
        val own = folder.walkTopDown().onEnter { it == folder || !it.name.startsWith('.') }.count { it.isFile && !it.name.startsWith('.') }
        return own + if (done.exists()) 0 else paths(language).count { !File(folder, it.substringAfter('/')).present() }
    }

    /** Vero se c'è almeno un modello messo da chi usa l'app, anche in una sottocartella. */
    fun hasOwn(): Boolean {
        val known = base.list("").flatMap(base::list).toSet()
        return folder.walkTopDown().onEnter { it == folder || !it.name.startsWith('.') }
            .any { it.isFile && !it.name.startsWith('.') && (it.parentFile != folder || it.name !in known) }
    }

    companion object {
        /** La cartella dei modelli, dentro la memoria interna. */
        const val PATH = "Documents/Casadoc/Modelli"
    }
}
