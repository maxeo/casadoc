package net.maxeo.casadoc.video.exchange

import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.FileTree
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import java.io.File

/** Com'è andata: [folder] è dove stanno i file usciti dallo ZIP, null se non ce n'erano; [unreadable] quelli fra loro che il telefono non sa leggere. */
class Arrived(val project: VideoProject, val notes: List<Note>, val missing: List<String>, val unreadable: List<String>, val folder: File?)

/**
 * Un progetto di un altro programma diventa un montaggio con i suoi file in una cartella sua dentro [parent], fra quelli del telefono come le riprese: li condivide
 * chi duplica il progetto, e restano se lo si elimina. La cartella compare solo quando è intera; se qualcosa va storto, o si annulla, non resta niente.
 */
class ProjectArrival(
    private val parent: File, private val operations: FileOperations, private val info: (File) -> MediaInfo?,
    /** Una cartella che non esiste: i file che mancano si cercano lì, mai nei percorsi scritti nel progetto. */
    private val nowhere: File,
) {
    /** [save] scrive il montaggio. Bloccante; [progress] conta i byte copiati. */
    fun bring(from: ProjectImport, name: String, progress: Progress, save: (VideoProject) -> VideoProject): Arrived {
        if (!parent.isDirectory && !parent.mkdirs()) throw FileProblem(UiText(R.string.files_cannot_write_here))
        val inside = from.files.filter { it.inside }
        val total = from.bytes
        operations.requireSpace(parent, total)
        val folderName = MediaNames.clean(name)
        val home = if (inside.isEmpty()) FileNames.free(parent, folderName, true).also { if (!it.mkdir()) throw FileProblem(UiText(R.string.files_cannot_write_here)) }
        else operations.create(parent, folderName, isFolder = true) { temp ->
            var before = 0L
            for (f in inside) {
                progress.step(before, total, f.name)
                File(temp, f.name).outputStream().use { out -> from.extract(f, out) { progress.step(before + it, total, f.name) } }
                before += f.bytes
            }
        }
        var done = false
        try {
            val infos = inside.associate { f ->
                progress.step(total, total, f.name)
                val file = File(home, f.name)
                file to info(file)
            }
            val id = VideoProjects.newId()
            val lost = File(nowhere, id)
            // quello che il telefono non legge si dà per mancante: così nell'editor si può sostituire
            val made = from.build(name, FileNames.free(home, "black.png", false), id, at = { f -> File(home, f.name).takeIf { infos[it] != null } ?: File(lost, f.name) }, info = infos::get)
            progress.step(total, total, name)
            val saved = save(made.project)
            done = true
            val (here, away) = made.missing.map { it.name }.partition { File(home, it) in infos }
            return Arrived(saved, made.notes, away, here, home.takeIf { inside.isNotEmpty() })
        } finally {
            if (!done || home.list().isNullOrEmpty()) runCatching { FileTree.delete(home) }
        }
    }
}
