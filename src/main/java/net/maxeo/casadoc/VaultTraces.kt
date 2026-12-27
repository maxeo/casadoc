package net.maxeo.casadoc

import java.io.File
import java.io.IOException
import net.maxeo.casadoc.audio.SeekableAudio
import net.maxeo.casadoc.books.ShelfScan
import net.maxeo.casadoc.ocr.OcrStore
import net.maxeo.casadoc.photo.Thumbnails
import net.maxeo.casadoc.ui.ReadingPlaces
import net.maxeo.casadoc.ui.forgetPictures

/**
 * Toglie quello che l'app ricorda dei file che entrano in cassaforte. Lavora solo su file e su oggetti che nascono da soli: la chiama anche
 * `Vault.start`, all'avvio, quando il resto dell'app non c'è ancora. Si può chiamare due volte, prima e dopo aver tolto gli originali.
 */
class VaultTraces(private val app: CasadocApp) {
    fun forget(files: List<File>) {
        if (files.isEmpty()) return
        // una traccia che non si riesce a togliere non ferma lo spostamento
        for (f in files) {
            attempt { Thumbnails.forget(app, f) }
            attempt { forgetPictures(f) }
            attempt { ReadingPlaces.forget(f) }
            attempt { SeekableAudio.forget(f, File(app.cacheDir, "audio")) }
            if (!f.isFile) continue
            attempt { app.positions.forget(f) }
            // queste si riconoscono dal contenuto: solo finché l'originale c'è
            attempt { app.ocr.forget(f) }
            attempt { app.bookmarks[OcrStore.key(f)] = null }
        }
        attempt { ShelfScan.forget(File(app.cacheDir, "books"), app.bookStore, files) }
        attempt { shared(files) }
    }

    /** Le copie già preparate per un'altra app: si buttano comunque al prossimo avvio. */
    private fun shared(files: List<File>) {
        val sizes = files.map { it.name to it.length() }.toSet()
        for (f in app.shareFolder().walkBottomUp()) if (f.isFile && (f.name to f.length()) in sizes) f.delete()
    }

    private inline fun attempt(block: () -> Unit) = try {
        block()
    } catch (e: IOException) {
        // resta quella traccia: di queste cose si perde la cache, non un documento
    } catch (e: RuntimeException) {
    }
}
