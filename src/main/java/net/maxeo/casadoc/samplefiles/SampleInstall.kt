package net.maxeo.casadoc.samplefiles

import net.maxeo.casadoc.archive.ZipArchive
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.library.ImportResult
import net.maxeo.casadoc.library.Library
import java.io.File

/**
 * Mette i file di un pacchetto già controllato in una cartella nuova di Documenti, [name] in cima: i casadoc come documenti, il resto
 * come file. Si estrae con l'estrazione degli archivi, che non esce mai da [work]; se qualcosa va storto non resta niente, né in
 * Documenti né in [work]. Dà l'id della cartella.
 */
object SampleInstall {
    fun install(library: Library, zip: File, work: File, name: String, progress: Progress): String {
        try {
            val archive = ZipArchive.open(zip.content()) ?: throw SampleException(SampleProblem.MISMATCH, "non è uno zip")
            archive.use { it.extractAll("", work, progress) }
            val files = work.walkTopDown().filter { it.isFile }.sortedBy { it.name }.toList()
            if (files.isEmpty()) throw SampleException(SampleProblem.MISMATCH, "pacchetto vuoto")
            return place(library, files, name)
        } finally {
            work.deleteRecursively()
        }
    }

    private fun place(library: Library, files: List<File>, name: String): String {
        val folder = library.createFolder(name, null)
        val made = ArrayList<String>()
        try {
            for (f in files) {
                if (f.extension.equals("casadoc", ignoreCase = true)) {
                    val id = when (val r = f.inputStream().use(library::import)) {
                        is ImportResult.Added -> r.id
                        is ImportResult.Conflict -> library.keepBoth(r.pending)
                        // c'è già, magari spostato altrove: resta dov'è
                        is ImportResult.Existing -> null
                    } ?: continue
                    made += id
                    library.moveTo(folder, listOf(id))
                } else made += library.createFile(f, f.name, folder)
            }
            return folder
        } catch (e: Throwable) {
            made.forEach(library::delete)
            library.atomically { library.writeFolders(library.readFolders().all.filter { it.id != folder }) }
            throw e
        }
    }
}
