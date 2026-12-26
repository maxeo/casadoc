package net.maxeo.casadoc.view.book

import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.Layout
import net.maxeo.casadoc.view.PageInfo
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.PageSource
import java.io.Closeable
import java.io.IOException

/** Un capitolo: l'HTML, già ripulito da [BookHtml], si prepara solo quando serve. [size] dice quanto è lungo rispetto agli altri. */
class Chapter(val title: String, val size: Long, val html: () -> String)

/** Una riga dell'indice; [level] parte da 0. */
class TocEntry(val title: String, val level: Int, val target: Target)

/** Le immagini del libro, lette dal file una alla volta. */
interface BookResources : Closeable {
    fun resource(name: String): PageResource?
}

/** Un libro, di qualunque formato fosse il file. */
class Book(
    /** Con questo si ritrova il punto dove si era arrivati, anche se il file cambia nome. */
    val id: String,
    val title: String,
    val author: String,
    val language: String?,
    /** L'indirizzo dell'immagine di copertina, come quelli dentro i capitoli. */
    val cover: String?,
    val chapters: List<Chapter>,
    val contents: List<TocEntry>,
    val resources: BookResources,
    val warnings: List<String> = emptyList(),
    /** L'audio che sta dentro il libro, se c'è. */
    val narration: BookNarration? = null,
) {
    companion object {
        val PROTECTED get() = tr(R.string.book_protected)
        const val MAX_CONTENTS = 3000

        /** I titoli dei capitoli presi dall'indice: per ognuno la prima riga che ci porta. */
        fun titles(contents: List<TocEntry>, count: Int): List<String> {
            val out = arrayOfNulls<String>(count)
            for (e in contents) if (out[e.target.part] == null) out[e.target.part] = e.title
            return out.map { it.orEmpty() }
        }

        fun oneLine(s: String, max: Int = 200): String = s.split(' ', '\n', '\r', '\t', '\u00a0').filter { it.isNotEmpty() }.joinToString(" ").take(max)
    }
}

/** Un libro nella pagina del visore: una parte per capitolo; indice e lunghezze vanno a book.js con `res/book.json`. */
class BookPage(internal val book: Book) : PageSource() {
    override val info = PageInfo(Layout.FLOW, "book", book.chapters.map { it.title }, warnings = book.warnings, script = true, ownReading = true)

    override fun html(part: Int): String {
        val html = try {
            book.chapters[part].html()
        } catch (e: IOException) {
            // un capitolo rovinato non toglie gli altri
            "<p class=\"note\">${tr(R.string.book_chapter_damaged)}</p>"
        }
        val language = book.language?.takeIf(BookHtml::isLanguage)?.let { " lang=\"$it\"" }.orEmpty()
        return "${if (part == 0) front(html) else ""}<div class=\"chapter\" id=\"${Target(part).id}\"$language>$html</div>"
    }

    // copertina e titolo, se il libro non comincia già così
    private fun front(first: String): String {
        val opening = beforeText(first)
        val covered = book.cover != null && book.cover in opening || "<img" in opening && opening.length == first.length
        val cover = if (covered || book.cover == null) "" else "<img src=\"${book.cover}\" alt=\"${tr(R.string.book_cover)}\">"
        val named = covered || book.title.isBlank() || first.take(6000).contains(Html.text(book.title), true)
        val title = if (named) "" else "<p class=\"book-title\">${Html.text(book.title)}</p>" + if (book.author.isBlank()) "" else "<p class=\"book-author\">${Html.text(book.author)}</p>"
        return if (cover.isEmpty() && title.isEmpty()) "" else "<header class=\"front\">$cover$title</header>"
    }

    private fun beforeText(html: String): String {
        var letters = 0
        var inTag = false
        for ((i, c) in html.withIndex()) if (c == '<') inTag = true else if (c == '>') inTag = false else if (!inTag && c.isLetterOrDigit() && ++letters > 15) return html.substring(0, i)
        return html
    }

    override fun resource(name: String): PageResource? = if (name == "book.json") PageResource("application/json", Json.compact(description()).toByteArray()) else book.resources.resource(name)

    private fun description() = JsonObject(
        "id" to JsonText(book.id),
        "sizes" to JsonArray(book.chapters.map { JsonNumber(maxOf(1, it.size)) }),
        "contents" to JsonArray(book.contents.map {
            JsonObject("title" to JsonText(it.title), "level" to JsonNumber(it.level.toLong()), "part" to JsonNumber(it.target.part.toLong()), "id" to JsonText(it.target.id))
        }),
    )

    override fun close() = book.resources.close()
}
