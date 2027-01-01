package net.maxeo.casadoc

import java.time.LocalDate
import kotlinx.coroutines.launch
import net.maxeo.casadoc.archive.ArchiveFormat
import net.maxeo.casadoc.archive.CompressionLevel
import net.maxeo.casadoc.format.longDay
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.library.DocumentSummary
import net.maxeo.casadoc.library.attachFrom
import net.maxeo.casadoc.library.compress
import net.maxeo.casadoc.library.copyOut
import net.maxeo.casadoc.library.putInCasadoc
import net.maxeo.casadoc.library.unpackCasadoc
import net.maxeo.casadoc.ui.Notice

/** Mettere più documenti in un casadoc o in un archivio, e tirarli fuori. Le operazioni lunghe vanno avanti anche a schermo spento, come in «Telefono». */
class Bundling(private val model: AppViewModel) {
    private val app = model.app
    private val library = app.library

    // il nome dell'unica cosa scelta, o della cartella che si guarda
    private fun proposal(documents: List<String>, folders: List<String>): String? {
        if (documents.size + folders.size != 1) return model.folders[model.folder]?.name
        val d: DocumentSummary? = model.documents.orEmpty().firstOrNull { it.id in documents }
        return d?.file?.nameWithoutExtension?.ifEmpty { null } ?: d?.title ?: model.folders[folders.firstOrNull()]?.name
    }

    fun title(documents: List<String>, folders: List<String>) = proposal(documents, folders) ?: tr(R.string.library_bundle_title, longDay(LocalDate.now().toString()))
    fun archiveName(documents: List<String>, folders: List<String>) = proposal(documents, folders) ?: tr(R.string.archive_default_name)

    fun putInCasadoc(documents: List<String>, folders: List<String>, title: String) {
        if (model.taping(documents, folders)) return
        val into = model.folder
        app.files.start(UiText(R.string.library_making_casadoc, title.take(40)), app.lock.on) { progress ->
            val id = library.putInCasadoc(documents, folders, title, into, progress)
            app.changed()
            // intanto si può essere passati ad altro
            if (free) {
                app.scope.launch { model.show(id) }
                null
            } else Notice(UiText(R.string.library_made_casadoc, title.take(40)))
        }
    }

    private val free get() = model.session == null && model.inner.isEmpty() && model.editing.session == null && model.office.session == null

    fun compress(documents: List<String>, folders: List<String>, name: String, format: ArchiveFormat, level: CompressionLevel = CompressionLevel.NORMAL, password: String? = null) {
        if (model.taping(documents, folders)) return
        val into = model.folder
        app.files.start(UiText(R.string.files_creating, "${name.take(50)}.${format.extension}"), app.lock.on) { progress ->
            val id = library.compress(documents, folders, name, into, format, level, password, progress)
            app.changed()
            Notice(UiText(R.string.files_created, library.file(id)?.name.orEmpty().take(50)))
        }
    }

    /** Gli allegati di un casadoc in una cartella nuova accanto a lui. */
    fun unpack(document: String) {
        if (app.files.state.value != null) return model.say(UiText(R.string.files_busy))
        // l'avanzamento si vede nell'elenco
        if (model.session?.id == document) model.closeDocument()
        app.files.start(UiText(R.string.library_unpacking), app.lock.on) { progress ->
            val folder = library.unpackCasadoc(document, progress)
            app.changed()
            Notice(UiText(R.string.files_extracted, library.folders().path(folder)))
        }
    }

    fun copyOut(document: String, item: String) = model.runWork(UiText(R.string.library_copying_out)) { progress ->
        val id = library.copyOut(document, item, progress)
        model.say(Notice(UiText(R.string.library_copied_out), document = id))
        null
    }

    /** Copia fra gli allegati dei file di Documenti. */
    fun attach(document: String, ids: List<String>) = model.runWork(UiText.plural(R.plurals.library_attaching_files, ids.size, ids.size)) { progress ->
        library.attachFrom(document, ids, progress)
        UiText.plural(R.plurals.library_files_attached, ids.size, ids.size)
    }
}
