package net.maxeo.casadoc.books

import net.maxeo.casadoc.audio.PageSpeech
import net.maxeo.casadoc.audio.Paragraph
import net.maxeo.casadoc.audio.SpokenDocument
import net.maxeo.casadoc.audio.SpokenUnit
import net.maxeo.casadoc.view.book.BookPage
import java.io.File

/**
 * Il testo di un libro per la voce del telefono, letto dallo stesso [page] del lettore: così ogni capitolo dà anche le sue lettere
 * ([text]) e il segno della voce si ritrova nella pagina. Il libro lo chiude chi l'ha aperto, non la voce.
 */
class SpokenBook(override val file: File, private val page: BookPage, override val key: String) : SpokenDocument() {
    override val unit get() = SpokenUnit.CHAPTER
    override val titles: List<String> = page.info.parts
    override val sections get() = titles.size

    @Volatile override var language: String? = null
        private set

    // gli ultimi capitoli letti: la voce va avanti, il lettore torna di rado indietro
    private val texts = object : LinkedHashMap<Int, ChapterText>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<Int, ChapterText>) = size > 4
    }

    @Synchronized override fun read(section: Int): List<Paragraph> = text(section).paragraphs

    /** Il capitolo [section] con le sue lettere. Può metterci un po': mai dal thread principale. */
    @Synchronized fun text(section: Int): ChapterText = texts[section] ?: run {
        val html = page.html(section)
        val spoken = PageSpeech.read(html, section) { address -> page.resource(address.removePrefix("res/"))?.let { String(it.bytes) } }
        if (language == null) language = spoken.language
        ChapterText(Letters.of(html), spoken.paragraphs).also { texts[section] = it }
    }

    /** Il capitolo [section], se è già pronto. */
    @Synchronized fun ready(section: Int): ChapterText? = texts[section]

    /** L'HTML del capitolo, come lo riceve la pagina. */
    @Synchronized fun html(section: Int): String? = runCatching { page.html(section) }.getOrNull()

    // lo chiude la sessione del libro
    override fun close() {}
}
