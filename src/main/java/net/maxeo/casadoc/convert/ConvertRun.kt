package net.maxeo.casadoc.convert

import android.os.Environment
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.ui.files.PhoneStorage
import net.maxeo.casadoc.view.UnreadableException
import java.io.File
import java.io.IOException
import java.util.UUID

/** Com'è andata con un file: quelli che ne sono usciti, già al loro posto, e che cosa c'è da sapere; se non è uscito niente [problem] dice perché. */
class Converted(val source: File, val files: List<File>, val notes: List<UiText>, val problem: UiText? = null)

/** Converte un file e mette il risultato accanto all'originale: in Documenti se sta lì, se no nella sua cartella del telefono. Tutto bloccante. */
class ConvertRun(private val app: CasadocApp) {
    private val storage = PhoneStorage(app)

    fun convert(source: File, target: Target, options: ConvertOptions, progress: Progress): Converted {
        if (!source.isFile) throw FileProblem(UiText(R.string.common_named_file_gone, source.name))
        val converter = Converters.find(app, source.extension.lowercase(), target) ?: throw UnreadableException(tr(R.string.convert_impossible))
        var notes = emptyList<UiText>()
        val write = { folder: File -> notes = converter.convert(app, source, target, options, folder, progress) }
        val name = FileNames.split(source.name, false).first
        val id = app.library.idOf(source)
        val files = when {
            id != null -> inLibrary(app.library.folderOf(id), name, write)
            // tirato fuori da un archivio o arrivato da un'altra app: una cartella sua non ce l'ha
            source.startsWith(app.cacheDir) -> if (storage.granted()) onPhone(downloads(), name, source, write) else inLibrary(null, name, write)
            else -> onPhone(source.parentFile!!, name, source, write)
        }
        return Converted(source, files, notes)
    }

    @Suppress("DEPRECATION")
    private fun downloads() = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).also { it.mkdirs() }

    private fun onPhone(folder: File, name: String, source: File, write: (File) -> Unit): List<File> {
        val roots = storage.volumes().map { it.root }
        val operations = FileOperations({ f -> roots.filter { f.startsWith(it) }.maxByOrNull { it.path.length } ?: storage.primary })
        operations.requireSpace(folder, source.length())
        return operations.createAll(folder, name, write).also(storage::scan)
    }

    private fun inLibrary(folder: String?, name: String, write: (File) -> Unit): List<File> {
        val all = File(app.cacheDir, "convert")
        // quello che ha lasciato un'app chiusa a metà: di conversioni ce n'è una per volta
        all.deleteRecursively()
        val work = File(all, "${UUID.randomUUID()}")
        try {
            if (!work.mkdirs()) throw IOException("mkdir")
            write(work)
            val files = work.listFiles().orEmpty().sortedBy { it.name }
            if (files.isEmpty()) throw IOException("empty")
            val to = if (files.size > 1) app.library.createFolder(name, folder) else folder
            return files.map { app.library.file(app.library.createFile(it, it.name, to))!! }.also { app.changed() }
        } catch (e: IOException) {
            if (app.cacheDir.usableSpace < FileOperations.RESERVE / 2) throw FileProblem(FileOperations.NO_SPACE) else throw e
        } finally {
            all.deleteRecursively()
        }
    }
}
