package net.maxeo.casadoc.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.audio.Mark
import net.maxeo.casadoc.audio.Paragraph
import net.maxeo.casadoc.audio.SpeechReader
import net.maxeo.casadoc.audio.SpokenDocument
import net.maxeo.casadoc.books.ChapterText
import net.maxeo.casadoc.books.Letters

/**
 * Legge [document] sulla pagina che lo mostra: i paragrafi della voce si ritrovano fra le lettere della pagina, come nei libri, e read.js
 * segna quello che si sente e lo tiene in vista. Si comincia da quello che si guarda; con [there] si va invece dove si è già arrivati.
 * [onUnplaced] se del testo sulla pagina non si trova niente.
 */
@Composable
fun ReadOnPage(page: ViewerPage, document: SpokenDocument, speech: SpeechReader, there: Boolean, onUnplaced: () -> Unit) {
    val scope = rememberCoroutineScope()
    DisposableEffect(page, document) {
        var asked: Job? = null
        page.onReading = { part, letter ->
            // di due tocchi vicini vale l'ultimo
            asked?.cancel()
            asked = scope.launch {
                val shown = speech.paragraphs.takeIf { part == speech.section } ?: withContext(Dispatchers.IO) { runCatching { document.read(part) }.getOrNull() } ?: return@launch
                placed(page, part, shown).sentenceAt(letter)?.let { speech.playFrom(Mark(it, part)) }
            }
        }
        onDispose {
            page.onReading = { _, _ -> }
            page.stopReading()
        }
    }
    LaunchedEffect(page, document) {
        var found = false
        snapshotFlow { speech.paragraphs }.collectLatest { paragraphs ->
            if (paragraphs == null) return@collectLatest
            val part = speech.section
            val letters = page.letters(part)
            val text = withContext(Dispatchers.Default) { ChapterText(Letters.plain(letters.text), paragraphs) }
            if (!text.placed && !found) return@collectLatest onUnplaced()
            if (!found && letters.top >= 0) text.sentenceAt(letters.top)?.let(speech::aim)
            page.unmark()
            var arriving = there && !found
            found = true
            combine(snapshotFlow { Triple(speech.paragraph, speech.word, speech.started) }, speech.state.map { it.playing }.distinctUntilChanged()) { at, playing -> at to playing }.conflate().collect { (at, playing) ->
                val (paragraph, word, started) = at
                // un paragrafo che sulla pagina non c'è: resta segnato quello di prima
                val range = text.range(paragraph) ?: return@collect
                if (!started) return@collect page.unmark()
                page.mark(part, range, word?.let { text.range(paragraph, it) }, playing)
                if (arriving) page.backToReading()
                arriving = false
            }
        }
    }
}

private suspend fun placed(page: ViewerPage, part: Int, paragraphs: List<Paragraph>): ChapterText {
    val letters = page.letters(part)
    return withContext(Dispatchers.Default) { ChapterText(Letters.plain(letters.text), paragraphs) }
}
