package net.maxeo.casadoc.books

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.MutableSharedFlow
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.audio.WindowSound
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.UiText
import java.io.File
import kotlin.concurrent.thread

/**
 * I libri dell'app: lo scaffale, il libro aperto nel lettore e il suo ascolto. Sta nell'app e non in una schermata, così la notifica
 * dell'ascolto riporta al lettore anche se Android ha rifatto la schermata. Dal thread principale.
 */
class Books(private val app: CasadocApp, sound: WindowSound, val shelf: ShelfScan = ShelfScan(app, app.bookStore)) {
    val store = app.bookStore

    /** Gli avvisi da mostrare in basso. */
    val messages = MutableSharedFlow<UiText>(extraBufferCapacity = 8)
    val listening = BookListening(app, sound) { messages.tryEmit(it) }

    var shelfOpen by mutableStateOf(false)
        private set

    /** Il libro aperto nel lettore. */
    var session by mutableStateOf<BookSession?>(null)
        private set

    /** Appena aperto si comincia ad ascoltare. */
    var listenOnOpen = false
        private set

    fun openShelf() {
        shelfOpen = true
        shelf.refresh()
    }

    fun closeShelf() {
        shelfOpen = false
    }

    /** Apre nel lettore il libro in [path], o l'audiolibro (con [key] se viene dallo scaffale); con [listen] parte anche l'ascolto. */
    fun read(path: String, title: String, key: String? = null, listen: Boolean = false, narrator: Boolean = false) {
        narratorOnOpen = narrator
        if (session?.path == path) return
        close()
        val opened = BookSession(app, this, path, key, title)
        listenOnOpen = listen
        session = opened
        thread { opened.open() }
    }

    fun listened() {
        listenOnOpen = false
    }

    /** Si apre il libro per collegargli un audiolibro: il lettore mostra subito «Chi legge». */
    var narratorOnOpen by mutableStateOf(false)

    /** Chiude il libro: l'ascolto si ferma e il punto si scrive. */
    fun close() {
        val s = session ?: return
        if (listening.session === s) listening.stop()
        s.close()
        session = null
        app.traces.released()
        shelf.changed()
    }

    /** Lascia libri e scaffale, per quello che si apre da un'altra app: stanno sopra tutto e lo coprirebbero. */
    fun leave() {
        close()
        closeShelf()
    }

    companion object {
        /** I libri di testo che entrano nello scaffale e nel lettore; i fumetti restano al loro visore. */
        val TEXT = setOf("epub", "fb2", "fbz", "mobi", "azw", "azw3")

        fun isText(name: String) = FileTypes.extensionOf(name) in TEXT

        /** Come si riconosce un audiolibro: un file da nome e misura, più file dalla loro cartella. */
        fun audioKey(files: List<File>): String = if (files.size == 1) audioKey(files[0].name, files[0].length())
        else BookStore.keyOf("audio-folder:${files[0].parent}")

        fun audioKey(name: String, size: Long) = BookStore.keyOf("audio:$name|$size")
    }
}
