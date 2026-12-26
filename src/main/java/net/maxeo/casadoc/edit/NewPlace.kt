package net.maxeo.casadoc.edit

import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Renames
import net.maxeo.casadoc.files.Trash
import java.io.File
import java.util.UUID
import net.maxeo.casadoc.l10n.UiText

/** Dove nasce quello che si crea con «Nuovo». */
sealed interface NewPlace {
    /** Fra i documenti, nella cartella della libreria con quell'id, o in cima. */
    data class Documents(val folder: String?) : NewPlace

    /** In una cartella del telefono; [volume] è la cima della sua memoria. Tutto bloccante. */
    data class Phone(val folder: File, val volume: File) : NewPlace {
        /** Un file nuovo di [size] byte scritto da [write]: compare solo quando è intero, e se il nome è preso ne prende uno libero. */
        fun create(name: String, size: Long, write: (File) -> Unit): File = create(name, size, FileOperations({ volume }), write)

        /** Come l'altra, con le operazioni di [operations]. */
        fun create(name: String, size: Long, operations: FileOperations, write: (File) -> Unit): File {
            FileNames.problem(name)?.let { throw FileProblem(it) }
            if (!folder.isDirectory && !folder.mkdirs()) throw FileProblem(UiText(R.string.files_target_gone))
            return operations.run {
                requireSpace(folder, size)
                create(folder, name, isFolder = false, write = write)
            }
        }

        /** Un file di questa memoria in cui può scrivere un'altra app, da mettere poi al suo posto con [land]. */
        fun shot(extension: String): File {
            val work = File(volume, "${Trash.FOLDER}/temp")
            if (!work.isDirectory && !work.mkdirs()) throw FileProblem(UiText(R.string.files_cannot_write_here))
            // il nome non è di quelli che FileOperations.clean butta: la fotocamera può essere ancora aperta
            return File(work, "shot-${UUID.randomUUID()}.$extension")
        }

        /** Mette [shot] nella cartella senza copiarlo, col nome [name] o uno libero. */
        fun land(shot: File, name: String): File {
            if (!folder.isDirectory && !folder.mkdirs()) throw FileProblem(UiText(R.string.files_target_gone))
            return synchronized(Renames) { FileNames.free(folder, name, false).takeIf { Renames.rename(shot, it) } } ?: throw FileProblem(UiText(R.string.files_cannot_write_here))
        }
    }

    /** Da tenere mentre Android chiude l'app. */
    fun encoded(): ArrayList<String> = when (this) {
        is Documents -> arrayListOf(folder.orEmpty())
        is Phone -> arrayListOf(folder.path, volume.path)
    }

    companion object {
        fun decode(x: List<String>): NewPlace = if (x.size == 2) Phone(File(x[0]), File(x[1])) else Documents(x[0].ifEmpty { null })
    }
}
