package net.maxeo.casadoc

import java.io.File
import java.util.UUID
import net.maxeo.casadoc.developer.roomLeft
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.library.CopyName
import net.maxeo.casadoc.library.Library

/** Dove va, e come si chiama, una copia fatta da un editor: accanto al suo originale, o in Documenti. Tutto bloccante. */
internal class CopyPlaces(private val app: CasadocApp) {
    private val library = app.library

    /**
     * Mette una copia accanto all'originale, che è [file] del telefono, la voce [item] di Documenti o l'allegato [item] di [document]; con [documents]
     * quella di un file del telefono va in Documenti. Dà il file del telefono, o l'id nella libreria o fra gli allegati.
     */
    fun place(file: File?, item: String?, document: String?, volume: File?, title: String, word: String, extension: String, mime: String, size: Long, documents: Boolean = false, home: () -> String? = { null }, write: (File) -> Unit): Any {
        fun free(taken: (String) -> Boolean) = CopyName.free(copyTitle(title, word), word, taken)
        if (document == null && item == null && !documents) {
            val folder = file!!.parentFile!!
            return NewPlace.Phone(folder, volume!!).create(Library.fileName(free(onPhone(folder, extension)), ".$extension"), size, write)
        }
        val work = Retouching.folder()
        // un allegato si copia dentro il suo documento: per un momento ce ne sono due
        if (app.cacheDir.roomLeft() < size * (if (document != null) 2 else 1) + FileOperations.RESERVE) throw FileProblem(FileOperations.NO_SPACE)
        val temp = File(work, UUID.randomUUID().toString())
        try {
            if (!work.isDirectory && !work.mkdirs()) throw FileProblem(FileOperations.NO_SPACE)
            write(temp)
            if (document != null) {
                val all = library.open(document).manifest.attachments
                val inside = all.firstOrNull { it.id == item }?.folder
                return temp.inputStream().use { library.addAttachment(document, it, free(attached(document)) + ".$extension", mime, inside) }
            }
            val place = if (item != null) library.folderOf(item) else home()
            return library.createFile(temp, free(inLibrary(place, extension)) + ".$extension", place)
        } finally {
            temp.delete()
        }
    }

    /** Il nome, senza estensione, del file che [place] farebbe adesso con le stesse scelte. */
    fun placeName(file: File?, item: String?, document: String?, title: String, word: String, extension: String, documents: Boolean, home: () -> String? = { null }): String {
        val phone = document == null && item == null && !documents
        val taken = when {
            phone -> onPhone(file!!.parentFile!!, extension)
            document != null -> attached(document)
            else -> inLibrary(if (item != null) library.folderOf(item) else home(), extension)
        }
        val name = CopyName.free(copyTitle(title, word), word, taken)
        return if (document != null) name else Library.fileName(name, "")
    }

    // un nome scelto a mano resta com'è scritto
    private fun copyTitle(title: String, word: String) = (if (word.isEmpty()) title else CopyName.base(title)).take(CasadocFormat.MAX_TITLE - 25)

    private fun onPhone(folder: File, extension: String): (String) -> Boolean = { File(folder, Library.fileName(it, ".$extension")).exists() }

    private fun attached(document: String): (String) -> Boolean = library.open(document).manifest.attachments.map { it.title }.toSet()::contains

    private fun inLibrary(folder: String?, extension: String): (String) -> Boolean {
        val taken = library.list().filter { it.folder == folder }.mapNotNull { it.file?.name }.toSet()
        return { "$it.$extension" in taken }
    }
}
