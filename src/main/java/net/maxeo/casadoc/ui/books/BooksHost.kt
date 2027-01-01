package net.maxeo.casadoc.ui.books

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.books.AudioBook
import net.maxeo.casadoc.books.Books
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.files.rememberFilePicker
import java.io.File

/** Lo scaffale e il lettore, sopra il resto dell'app quando sono aperti, e la scelta dei file dell'audiolibro. */
@Composable
fun BooksHost(model: AppViewModel) {
    val books = model.sound.books
    LaunchedEffect(books) { books.messages.collect(model::say) }
    // per chi si sceglie l'audio: un audiolibro nuovo dello scaffale, o quello del libro aperto
    var forShelf by rememberSaveable { mutableStateOf(false) }
    val pick = rememberFilePicker(PickKind.AUDIO, multiple = true) { uris ->
        val files = uris.mapNotNull { it.path?.let(::File) }
        if (files.isEmpty()) return@rememberFilePicker
        model.viewModelScope.launch {
            val chosen = withContext(Dispatchers.IO) { AudioBook.chosen(files) }
            if (chosen.isEmpty()) return@launch model.say(UiText(R.string.books_choose_audio))
            val link = withContext(Dispatchers.IO) { AudioBook.link(chosen) }
            if (forShelf) addAudiobook(books, chosen, link)
            else books.session?.let {
                it.askMatch = true
                it.link(link)
            }
        }
    }
    if (books.shelfOpen) ShelfScreen(model, books) {
        forShelf = true
        pick()
    }
    books.session?.let {
        ReaderScreen(model, books, it) {
            forShelf = false
            pick()
        }
    }
}

// un audiolibro scelto a mano entra nello scaffale e si apre
private suspend fun addAudiobook(books: Books, files: List<File>, link: net.maxeo.casadoc.books.AudioLink) {
    val key = Books.audioKey(files)
    withContext(Dispatchers.IO) { books.store.change(key) { it.copy(audio = link, own = true) } }
    val title = if (files.size == 1) files[0].nameWithoutExtension else files[0].parentFile?.name ?: files[0].nameWithoutExtension
    books.shelf.refresh()
    books.read(files[0].path, title, key, listen = true)
}
