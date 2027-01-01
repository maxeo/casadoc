package net.maxeo.casadoc

import java.io.File
import java.io.IOException
import kotlinx.coroutines.launch
import net.maxeo.casadoc.audio.SeekableAudio
import net.maxeo.casadoc.books.NarratedBook
import net.maxeo.casadoc.books.ShelfScan
import net.maxeo.casadoc.edit.Draft
import net.maxeo.casadoc.edit.EditTarget
import net.maxeo.casadoc.edit.office.OfficeDraft
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.ocr.OcrStore
import net.maxeo.casadoc.photo.Thumbnails
import net.maxeo.casadoc.ui.ReadingPlaces
import net.maxeo.casadoc.ui.forgetPictures
import net.maxeo.casadoc.widget.Widgets

/**
 * Toglie quello che l'app ricorda dei file che entrano in cassaforte. Lavora solo su file e su oggetti che nascono da soli: la chiama anche
 * `Vault.start`, all'avvio, quando il resto dell'app non c'è ancora. Si può chiamare due volte, prima e dopo aver tolto gli originali.
 */
class VaultTraces(private val app: CasadocApp) {
    fun forget(moving: List<File>) {
        if (moving.isEmpty()) return
        // le versioni di prima, nel Cestino, sono in chiaro come lui: se ne vanno anche loro, con quello che se ne ricorda
        val old = ArrayList<File>()
        attempt { moving.mapNotNull(::documentOf).distinct().flatMapTo(old, app.library::copiesOf) }
        val files = moving + old.flatMap { home -> home.walkTopDown().filter { it.isFile } }
        // prima di tutto: quello che sta uscendo dal browser si ferma
        attempt { app.webOrNull?.forget(files) }
        // una traccia che non si riesce a togliere non ferma lo spostamento
        for (f in files.distinctBy { Library.ownerIn(it.path) }) attempt { Thumbnails.forget(app, f) }
        for (f in files) {
            attempt { forgetPictures(f) }
            attempt { ReadingPlaces.forget(f) }
            attempt { SeekableAudio.forget(f, File(app.cacheDir, "audio")) }
            if (!f.isFile) continue
            attempt { app.positions.forget(f) }
            attempt { NarratedBook.forget(f, File(app.cacheDir, "books-audio")) }
            // queste si riconoscono dal contenuto: solo finché l'originale c'è
            attempt { app.ocr.forget(f) }
            attempt { app.bookmarks[OcrStore.key(f)] = null }
        }
        attempt { app.soundDesk.forget(files) }
        attempt { ShelfScan.forget(File(app.cacheDir, "books"), app.bookStore, files) }
        attempt { shared(files) }
        attempt { drafts(moving) }
        attempt { app.recents.forget(files, files.mapNotNullTo(HashSet(), ::documentOf)) }
        // le copie di un'app morta a metà non dicono di chi sono: se ne vanno tutte, tranne quelle in uso
        attempt { WorkFiles.clear() }
        attempt { CameraMaking.tidy(app) }
        val paths = files.map { it.path }.toSet()
        attempt { Widgets.forget(app, paths) }
        // non si aspetta: qui si tiene ferma la libreria, e il thread principale può volerla
        app.scope.launch { attempt { app.forgetListening(paths) } }
        for (home in old) attempt { app.library.deleteTrashed(home.name) }
    }

    /** Le bozze dei file che non ci sono più, con dentro il loro testo. Finché l'originale c'è restano: lo spostamento può non riuscire. */
    private fun drafts(moving: List<File>) {
        val gone = moving.filterNot { it.exists() }.mapNotNullTo(HashSet(), ::documentOf)
        if (gone.isEmpty()) return
        fun left(t: EditTarget) = when (t) {
            is EditTarget.LibraryFile -> t.id
            is EditTarget.Attachment -> t.document
            is EditTarget.Phone -> documentOf(File(t.path))
            is EditTarget.Shared, is EditTarget.Remote -> null
        } in gone
        for (f in WindowDrafts.both(app, WindowDrafts.TEXT)) if (Draft.read(f)?.let { left(it.target) } == true) f.delete()
        for (d in WindowDrafts.both(app, WindowDrafts.OFFICE)) if (OfficeDraft.read(File(d, OfficeDraft.FILE))?.let { left(it.target) } == true) d.deleteRecursively()
        // le foto copiate per un PDF o un collage: di quelle che non dicono da dove vengono non ci si può fidare
        for (name in listOf(WindowDrafts.PAGES, WindowDrafts.COLLAGE)) for (d in WindowDrafts.both(app, name)) {
            d.listFiles { f -> WindowDrafts.originOf(f).let { it == null || it in gone } }?.forEach { it.delete() }
        }
    }

    /** Le copie già preparate per un'altra app: si buttano comunque al prossimo avvio. */
    private fun shared(files: List<File>) {
        val sizes = files.groupBy { it.length() }
        for (f in app.shareFolder().walkBottomUp()) if (f.isFile) {
            val like = sizes[f.length()] ?: continue
            // il documento può aver cambiato nome da quando se n'è fatta la copia
            if (like.any { it.name == f.name }) f.delete()
            else attempt { if (like.any { it.isFile } && OcrStore.key(f).let { key -> like.any { it.isFile && OcrStore.key(it) == key } }) f.delete() }
        }
        // il casadoc intero, i suoi testi e quello che si è aperto da dentro hanno altri nomi e altre misure: la loro cartella comincia col documento
        val documents = files.mapNotNull(::documentOf).toSet()
        app.shareFolder().listFiles { f -> f.name.substringBefore('_') in documents }?.forEach { it.deleteRecursively() }
    }

    // anche dal cestino: uno spostamento a metà si può finire da lì
    private fun documentOf(file: File) = app.library.ownerOf(file) ?: app.library.trash.let { t -> if (file.startsWith(t)) file.relativeTo(t).invariantSeparatorsPath.substringBefore('/') else null }

    private inline fun attempt(block: () -> Unit) = try {
        block()
    } catch (e: IOException) {
        // resta quella traccia: di queste cose si perde la cache, non un documento
    } catch (e: RuntimeException) {
    }
}
