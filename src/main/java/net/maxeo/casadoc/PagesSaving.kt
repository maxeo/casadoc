package net.maxeo.casadoc

import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.edit.PagesGoal
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.library.Library
import java.io.File

/** Mette al loro posto le pagine preparate; se qualcosa va storto, o si annulla, restano dove sono e si può riprovare. */
class PagesSaving(private val model: AppViewModel) {
    private val app = model.app
    private val library = app.library
    private val making get() = model.photoPdf

    /** Salva col nome [typed]: un PDF, o un JPEG per ogni foto o scansione se [images]. */
    fun save(typed: String = making.name.orEmpty(), images: Boolean = false) {
        val goal = making.goal
        val pages = making.photos.toList()
        if (pages.isEmpty() || making.adding) return
        model.runWork(UiText(if (images) R.string.scan_saving_images else if (pages.any { it.result.scan }) R.string.scan_saving else R.string.library_preparing_pdf)) { progress ->
            // le misure dei caratteri del testo sotto le pagine
            PDFBoxResourceLoader.init(app)
            if (goal is PagesGoal.Append) {
                append(goal, progress)
                return@runWork null
            }
            val name = Library.cleanTitle(typed)
            if (!images) making.make(pages, progress) { listOf(put(goal, it, "$name.pdf")) }.let { show(goal, it) }
            else making.images(pages, progress) { files -> putAll(goal, files, name) }.let { show(goal, it) }
        }
    }

    // l'id nella libreria o fra gli allegati, o il file del telefono
    private fun put(goal: PagesGoal, file: File, name: String): Any = when (goal) {
        is PagesGoal.New -> when (val place = goal.place) {
            is NewPlace.Documents -> library.createFile(file, name, place.folder)
            is NewPlace.Phone -> name.substringAfterLast('.').let { x -> place.create(Library.fileName(name.dropLast(x.length + 1), ".$x"), file.length()) { file.copyTo(it) } }
        }
        is PagesGoal.Attach -> file.inputStream().use { library.addAttachment(goal.document, it, name, if (name.endsWith(".pdf")) "application/pdf" else "image/jpeg") }
        is PagesGoal.Append -> error("append")
    }

    private fun putAll(goal: PagesGoal, files: List<File>, name: String): List<Any> {
        val done = mutableListOf<Any>()
        try {
            files.forEachIndexed { i, file -> done += put(goal, file, if (files.size == 1) "$name.jpg" else "$name ${"${i + 1}".padStart("${files.size}".length, '0')}.jpg") }
        } catch (e: Exception) {
            // tutte o nessuna: riprovando non devono venire doppie
            for (x in done) runCatching {
                when {
                    x is File -> x.delete()
                    goal is PagesGoal.Attach -> library.deleteItem(goal.document, Library.Collection.ATTACHMENTS, x as String)
                    else -> library.delete(x as String)
                }
            }
            throw e
        }
        return done
    }

    private suspend fun show(goal: PagesGoal, made: List<Any>): UiText? = withContext(Dispatchers.Main) {
        making.close()
        for (x in made) if (x is File) model.editing.changed(x)
        val one = made.singleOrNull()
        when {
            goal is PagesGoal.Attach -> {
                if (one != null) model.pendingView = one as String
                UiText.plural(R.plurals.library_files_attached, made.size, made.size)
            }
            one == null -> UiText.plural(R.plurals.scan_images_saved, made.size, made.size)
            else -> {
                if (one is File) model.openFile(one) else model.openEntry(one as String)
                null
            }
        }
    }

    private suspend fun append(goal: PagesGoal.Append, progress: Progress) {
        val document = goal.document?.let(library::open)
        val item = if (document == null) model.itemOf(File(goal.item)) else document.manifest.attachments.firstOrNull { it.id == goal.item }
        val file = if (item == null) null else document?.file(item.file) ?: File(goal.item)
        if (item == null || file?.isFile != true) throw CasadocException(UiText(R.string.common_file_gone))
        val whole = WorkFiles.file("photo-pdf", "pdf")
        try {
            making.make(making.photos.toList(), progress, file, model.locks.of(file)?.open?.password.orEmpty()) { it.copyTo(whole) }
            withContext(Dispatchers.Main) { model.saveCopy(document, item, file, tr(R.string.library_suffix_edited), making::close) { target, _ -> whole.copyTo(target, true) }.join() }
        } finally {
            whole.delete()
        }
    }
}
