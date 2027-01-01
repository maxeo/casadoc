package net.maxeo.casadoc

import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.library.CoverMaker
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.library.saveVideo
import net.maxeo.casadoc.library.tidyVideo
import net.maxeo.casadoc.library.video
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * I progetti dell'editor e i Video CasaDoc di Documenti, che si aprono e si salvano con il loro id come gli altri progetti: chi monta o
 * aggiunge una ripresa non deve sapere quale dei due ha davanti.
 */
class StudioProjects(folder: File, private val library: Library, private val cover: CoverMaker, /** A che punto è la copia di un file nuovo dentro un documento; null se non se ne copia. */ @Volatile var copying: (Float?) -> Unit = {}) : VideoProjects(folder) {
    /** Per ogni documento cambiato, dove sono finiti i file che ci sono entrati. */
    private val changed = ConcurrentHashMap<String, Map<File, File>>()

    fun isDocument(id: String) = library.exists(id)

    override fun load(id: String): VideoProject? = if (isDocument(id)) library.video(id) else super.load(id)

    override fun save(project: VideoProject): VideoProject = if (isDocument(project.id)) saveDocument(project) else super.save(project)

    @Synchronized private fun saveDocument(project: VideoProject): VideoProject = try {
        val moved = library.saveVideo(project, moved(project.id), Progress { done, total, _ -> if (total > 0) copying(done.toFloat() / total) })
        changed[project.id] = moved
        project.withFiles { moved[it] ?: it }
    } finally {
        copying(null)
    }

    /** I file che erano fuori dal documento [id], e dove sono adesso. */
    fun moved(id: String): Map<File, File> = changed[id].orEmpty()

    /** I file di un documento si chiamano col loro id: qui c'è il titolo che hanno fra gli allegati. */
    fun names(id: String): Map<File, String> = if (!isDocument(id)) emptyMap()
        else runCatching { library.open(id).let { d -> d.manifest.attachments.associate { d.file(it.file) to it.title } } }.getOrDefault(emptyMap())

    /** L'editor si chiude: se il documento è cambiato si toglie quello che non serve più e si rifà l'immagine. */
    fun finish(id: String) {
        if (isDocument(id)) library.tidyVideo(id, cover.takeIf { changed.remove(id) != null })
    }
}
