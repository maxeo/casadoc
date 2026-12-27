package net.maxeo.casadoc.view.book

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.ooxml.OfficePackage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.Base64

/** Libri FictionBook, anche dentro uno zip (fbz). */
object Fb2Reader {
    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource {
        if (file.size == 0L) throw UnreadableException(tr(R.string.common_file_empty))
        val zipped = file.stream().use { it.read() == 'P'.code && it.read() == 'K'.code }
        if (!zipped) return BookPage(Fb2Book({ file.stream() }, {}).read(name))
        val pack = OfficePackage.open(file)
        try {
            val entry = pack.names.firstOrNull { it.endsWith(".fb2", true) } ?: throw UnreadableException(tr(R.string.book_none_in_file))
            return BookPage(Fb2Book({ pack.open(entry)!! }, pack::close).read(name))
        } catch (e: Throwable) {
            pack.close()
            throw e
        }
    }
}

/**
 * Il testo si tiene in memoria, le immagini no: stanno in fondo, in base64, e di ognuna si ricorda solo dove comincia. I capitoli
 * sono pezzi del testo, dall'inizio di una sezione a quello della successiva, e li riscrive [BookHtml] con la sua traduzione.
 */
private class Fb2Book(private val source: () -> InputStream, private val onClose: () -> Unit) {
    private class Picture(val offset: Long, val length: Long)

    /** Un punto dove può cominciare un capitolo. */
    private class Cut(val start: Int, val depth: Int, val notes: Boolean) {
        val title = StringBuilder()
    }

    private val pictures = ArrayList<Picture>()
    private val pictureIds = HashMap<String, Int>()
    private val cuts = ArrayList<Cut>()
    private val ids = HashMap<String, Int>()
    private var end = 0
    private lateinit var starts: List<Int>

    // descrizione del libro
    private var title = ""
    private var author = ""
    private var language = ""
    private var identifier = ""
    private var coverId: String? = null

    fun read(fileName: String): Book {
        val text = BookText.decode(source().buffered(65536).use(::withoutPictures))
        val scan = Scan()
        Markup.read(text, scan)
        if (!scan.recognized || cuts.isEmpty()) throw UnreadableException(tr(R.string.book_not_fictionbook))
        if (end == 0) end = text.length

        // le sezioni dentro le sezioni fanno capitolo a sé, finché non sono troppe
        val depth = (MAX_DEPTH downTo 1).firstOrNull { d -> cuts.count { it.depth <= d } <= MAX_CHAPTERS } ?: 1
        val candidates = cuts.filter { it.depth <= depth }
        val step = (candidates.size + MAX_CHAPTERS - 1) / MAX_CHAPTERS
        val grouped = candidates.filterIndexed { i, _ -> i % step == 0 }
        val chosen = grouped.filterIndexed { i, c -> hasContent(text, c.start, grouped.getOrNull(i + 1)?.start ?: end) }
        if (chosen.isEmpty()) throw UnreadableException(tr(R.string.book_nothing_to_read))
        starts = chosen.map { it.start }

        val contents = chosen.mapIndexedNotNull { i, c -> Book.oneLine(c.title.toString()).takeIf { it.isNotEmpty() }?.let { TocEntry(it, maxOf(0, c.depth - 1), Target(i)) } }.take(Book.MAX_CONTENTS)
        val name = title.ifEmpty { fileName.substringBeforeLast('.') }
        return Book(
            id = "fb2:$identifier:$name",
            title = name,
            author = author,
            language = language,
            cover = coverId?.let(::address),
            chapters = chosen.mapIndexed { i, c ->
                val to = starts.getOrElse(i + 1) { end }
                Chapter(Book.oneLine(c.title.toString()), (to - c.start).toLong()) { BookHtml.clean(text.substring(c.start, to), i, addresses, ELEMENTS) }
            },
            contents = contents,
            resources = object : BookResources {
                override fun resource(name: String): PageResource? = picture(name)
                override fun close() = onClose()
            },
            warnings = if (scan.complete) emptyList() else listOf(tr(R.string.book_end_missing)),
        )
    }

    /** Raccoglie descrizione, inizio delle sezioni e posizione degli id. */
    private inner class Scan : Markup.Handler {
        var recognized = false
        var complete = false
        private val path = ArrayList<String>()
        private var depth = 0
        private var inBody = false
        private var notes = false
        private var titled: Cut? = null
        private var named = false
        private val people = ArrayList<String>()

        override fun open(tag: Tag) {
            when (tag.name) {
                "fictionbook" -> recognized = true
                "body" -> {
                    inBody = true
                    recognized = true
                    notes = tag["name"]?.lowercase() in NOTES
                    depth = 0
                    cuts += Cut(tag.start, 0, notes)
                }
                "section" -> if (inBody) {
                    depth++
                    // le note di un libro stanno in un capitolo solo
                    if (!notes) cuts += Cut(tag.start, depth, false)
                }
                "title" -> if (inBody && (!notes || depth == 0)) titled = cuts.last().takeIf { it.title.isEmpty() }
                "author" -> if ("title-info" in path && people.size < 50) people += ""
                "image" -> if ("coverpage" in path && coverId == null) coverId = tag["href"]?.removePrefix("#")
            }
            if (inBody) tag["id"]?.let { ids.putIfAbsent(it, tag.start) }
            if (!tag.empty && !inBody && path.size < 50) path += tag.name
        }

        override fun text(s: String) {
            titled?.title?.let { if (it.length < 1_000) it.append(s).append(' ') }
            if (inBody || s.isBlank()) return
            val inside = path.lastOrNull() ?: return
            val value = Book.oneLine(s)
            when {
                "title-info" in path && inside == "book-title" -> if (!named && title.length < MAX_NAME) title = "$title $value".trim().take(MAX_NAME)
                "title-info" in path && inside == "lang" -> language = value
                "title-info" in path && "author" in path && inside in NAMES && people.isNotEmpty() -> people[people.size - 1] = "${people.last()} $value".trim().take(MAX_NAME)
                "document-info" in path && inside == "id" -> identifier = value
            }
            author = people.filter { it.isNotEmpty() }.take(4).joinToString(", ")
        }

        override fun close(name: String, start: Int) {
            when (name) {
                "title" -> titled = null
                "book-title" -> named = true
                "section" -> depth = maxOf(0, depth - 1)
                "body" -> {
                    inBody = false
                    end = start
                }
                "fictionbook" -> complete = true
            }
            val at = path.lastIndexOf(name)
            if (at >= 0) while (path.size > at) path.removeAt(path.size - 1)
        }
    }

    private fun hasContent(text: String, from: Int, to: Int): Boolean {
        var inTag = false
        for (i in from until to) when (text[i]) {
            '<' -> if (text.startsWith("<image", i, true)) return true else inTag = true
            '>' -> inTag = false
            else -> if (!inTag && text[i].isLetterOrDigit()) return true
        }
        return false
    }

    private val addresses = object : BookAddresses {
        override fun image(tag: Tag): String? = tag["href"]?.removePrefix("#")?.let(::address)

        override fun target(tag: Tag): Target? {
            val id = tag["href"]?.takeIf { it.startsWith("#") }?.drop(1) ?: return null
            val at = ids[id] ?: return null
            val i = starts.binarySearch(at)
            return Target(if (i >= 0) i else maxOf(0, -i - 2), id)
        }
    }

    // ---------------------------------------------------------------- immagini

    // nell'indirizzo va il numero e non il nome, che può contenere di tutto
    private fun address(id: String): String? = pictureIds[id]?.let { "res/picture/$it" }

    private fun picture(name: String): PageResource? {
        val p = pictures.getOrNull(name.removePrefix("picture/").toIntOrNull() ?: return null) ?: return null
        if (p.length > MAX_PICTURE) return null
        val text = source().use { input ->
            var left = p.offset
            while (left > 0) left -= input.skip(left).also { if (it <= 0) return null }
            BookText.read(input, p.length.toInt())
        }
        val bytes = try {
            Base64.getMimeDecoder().decode(text)
        } catch (e: IllegalArgumentException) {
            return null
        }
        return PageResource(BookImages.typeOf(bytes) ?: return null, bytes)
    }

    /** Il file senza il contenuto dei `<binary>`, di cui annota la posizione. */
    private fun withoutPictures(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        var at = 0L
        var matched = 0
        while (true) {
            val b = input.read()
            if (b < 0) return out.toByteArray()
            at++
            out.write(b)
            if (out.size() > MAX_TEXT) throw UnreadableException(tr(R.string.common_file_too_large_here))
            matched = if (b == BINARY[matched].code) matched + 1 else if (b == '<'.code) 1 else 0
            if (matched < BINARY.length) continue
            matched = 0
            val head = StringBuilder(BINARY)
            while (head.length < 1000) {
                val c = input.read()
                if (c < 0) break
                at++
                head.append(c.toChar())
                if (c == '>'.code) break
            }
            val from = at
            var c = input.read()
            while (c >= 0 && c != '<'.code) {
                at++
                c = input.read()
            }
            val length = at - from
            out.write("/>".toByteArray())
            if (c >= 0) {
                at++
                out.write(c)
                matched = 1
            }
            Markup.read(head.toString(), object : Markup.Handler {
                override fun open(tag: Tag) {
                    val id = tag["id"] ?: return
                    if (pictures.size < MAX_PICTURES && pictureIds.putIfAbsent(id, pictures.size) == null) pictures += Picture(from, length)
                }
            })
        }
    }

    private companion object {
        const val BINARY = "<binary"
        const val MAX_TEXT = 40 shl 20
        const val MAX_PICTURE = 40L shl 20
        const val MAX_PICTURES = 5000
        const val MAX_CHAPTERS = 600
        const val MAX_DEPTH = 3

        /** Per titoli e autori, che finiscono anche nello scaffale. */
        const val MAX_NAME = 300
        val NOTES = setOf("notes", "comments", "footnotes")
        val NAMES = setOf("first-name", "middle-name", "last-name", "nickname")

        val ELEMENTS = mapOf(
            "p" to Element("p"), "strong" to Element("strong"), "emphasis" to Element("em"), "strikethrough" to Element("s"), "sub" to Element("sub"), "sup" to Element("sup"), "code" to Element("code"), "a" to Element("a"),
            "section" to Element("div"), "title" to Element("div", "title"), "subtitle" to Element("p", "subtitle"), "epigraph" to Element("blockquote", "epigraph"), "annotation" to Element("blockquote"),
            "cite" to Element("blockquote"), "poem" to Element("div", "poem"), "stanza" to Element("div", "stanza"), "v" to Element("p", "verse"), "text-author" to Element("p", "text-author"), "date" to Element("p", "text-author"),
            "empty-line" to Element("br"), "table" to Element("table"), "tr" to Element("tr"), "td" to Element("td"), "th" to Element("th"),
        )
    }
}
