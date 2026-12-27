package net.maxeo.casadoc.view.book

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import java.io.File

/** Libri Mobipocket e Kindle senza protezione (mobi, azw, azw3, pdb), e i testi PalmDOC dei vecchi palmari. */
object MobiReader {
    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource {
        val head = file.stream().use { BookText.read(it, 8) }
        if (head.startsWith("CONT") || head.startsWith("\u00eaDRMION")) throw UnreadableException(tr(R.string.book_kfx))
        if (head.startsWith("TPZ")) throw UnreadableException(tr(R.string.book_topaz))
        val db = PalmDatabase.open(file)
        try {
            if (db.kind != "BOOKMOBI" && db.kind != "TEXtREAd") throw UnreadableException(tr(R.string.book_palm_not_a_book))
            return BookPage(book(db, name))
        } catch (e: Throwable) {
            db.close()
            throw e
        }
    }

    private fun book(db: PalmDatabase, fileName: String): Book {
        val first = MobiHeader(db, 0)
        if (first.encrypted) throw UnreadableException(Book.PROTECTED)
        // di un file misto si legge la metà più recente, che è fatta meglio; le immagini però stanno nella prima
        val second = first.boundary.takeIf { it in 1 until db.size && db.recordOrNull(it - 1)?.startsWith("BOUNDARY") == true }?.let { MobiHeader(db, it) }
        val header = second ?: first
        if (header.encrypted) throw UnreadableException(Book.PROTECTED)
        val images = MobiImages(db, if (first.firstImage > 0) first.firstImage else header.firstImage + header.base)
        val text = when {
            header.version >= 8 -> Kf8Book(db, header, images)
            header.isMobi -> Mobi6Book(db, header, images)
            else -> PlainBook(header)
        }
        if (text.chapters.isEmpty()) throw UnreadableException(tr(R.string.book_nothing_to_read))
        val title = header.title.ifEmpty { fileName.substringBeforeLast('.') }
        return Book(
            id = "mobi:${header.uid}:$title",
            title = title,
            author = header.author,
            language = header.language,
            cover = header.cover.takeIf { it >= 0 }?.let { images.address(it + 1) },
            chapters = text.chapters,
            contents = text.contents,
            resources = object : BookResources {
                override fun resource(name: String): PageResource? = images.resource(name) ?: text.resource(name)
                override fun close() = db.close()
            },
        )
    }
}

/** Il testo di un libro in una delle versioni del formato. */
internal interface MobiContent {
    val chapters: List<Chapter>
    val contents: List<TocEntry>

    fun resource(name: String): PageResource? = null
}

/** Le immagini, che il testo richiama per numero contando da 1. */
internal class MobiImages(private val db: PalmDatabase, private val first: Int) {
    fun address(number: Int): String? = if (number >= 1 && first > 0 && first + number - 1 < db.size) "res/image/$number" else null

    fun resource(name: String): PageResource? {
        val number = name.takeIf { it.startsWith("image/") }?.drop(6)?.toIntOrNull()?.takeIf { address(it) != null } ?: return null
        val bytes = db.recordOrNull(first + number - 1) ?: return null
        return PageResource(BookImages.typeOf(bytes) ?: return null, bytes)
    }
}

/** I testi PalmDOC non hanno né capitoli né stili: si dividono in pezzi perché il telefono non li disegni tutti insieme. */
private class PlainBook(header: MobiHeader) : MobiContent {
    override val contents = emptyList<TocEntry>()
    override val chapters: List<Chapter>

    init {
        val text = String(header.text(), header.charset).replace("\r\n", "\n").replace('\r', '\n').replace("\u0000", "").trim()
        val lines = text.split('\n')
        // con le righe vuote fra i capoversi, gli a capo semplici sono solo la fine della riga
        val spaced = lines.count { it.isBlank() } * 12 > lines.size
        val paragraphs = if (spaced) ArrayList<String>().also { out ->
            val one = StringBuilder()
            for (l in lines + "") if (l.isNotBlank()) one.append(l.trim()).append(' ') else if (one.isNotEmpty()) {
                out += one.toString()
                one.clear()
            }
        } else lines.filter { it.isNotBlank() }
        val out = ArrayList<Chapter>()
        var from = 0
        var size = 0
        for (i in paragraphs.indices) {
            size += paragraphs[i].length
            if (size < PIECE && i < paragraphs.size - 1) continue
            val piece = paragraphs.subList(from, i + 1)
            out += Chapter("", size.toLong()) { piece.joinToString("") { "<p>${Html.text(it.trim())}</p>" } }
            from = i + 1
            size = 0
        }
        chapters = out
    }

    private companion object {
        const val PIECE = 30_000
    }
}

/** Mobipocket: un solo grande HTML, con i salti pagina fra i capitoli e i collegamenti scritti come posizioni in byte. */
private class Mobi6Book(db: PalmDatabase, private val header: MobiHeader, private val images: MobiImages) : MobiContent {
    private val text = header.text()
    private val positions: IntArray
    private val starts: IntArray
    override val contents: List<TocEntry>
    override val chapters: List<Chapter>

    init {
        val index = MobiPositions.contents(db, header)
        val listed = index?.entries.orEmpty().map { it.value(1) }.filter { it in 1 until text.size }
        positions = (MobiPositions.numbers(text, "filepos=", 10) + listed).filter { it in text.indices }.distinct().sorted().toIntArray()
        starts = split(listed)
        contents = index?.let { i -> i.entries.mapNotNull { e -> entry(i.text(e.value(3)), e.value(4), e.value(1)) } }?.ifEmpty { null } ?: written()
        val titles = Book.titles(contents, starts.size)
        chapters = starts.indices.map { i ->
            val to = starts.getOrElse(i + 1) { text.size }
            Chapter(titles[i], (to - starts[i]).toLong()) { BookHtml.clean(String(MobiPositions.marked(text, starts[i], to, positions), header.charset), i, addresses) }
        }
    }

    private fun entry(title: String, level: Int, at: Int): TocEntry? {
        val name = Book.oneLine(Entities.decode(title))
        return if (name.isEmpty() || at !in text.indices) null else TocEntry(name, level.coerceIn(0, 8), target(at))
    }

    private fun target(at: Int): Target = starts.binarySearch(at).let { Target(if (it >= 0) it else -it - 2, "p$at") }

    // si divide ai salti pagina; un libro senza, dove comincia ogni voce dell'indice
    private fun split(listed: List<Int>): IntArray {
        val breaks = MobiPositions.find(text, "<mbp:pagebreak").toMutableList()
        if (breaks.size < 2) breaks += listed.map { MobiPositions.outsideTag(text, it) }
        val out = ArrayList<Int>()
        out += 0
        var content = MobiPositions.Content(text, 0)
        for (b in breaks.distinct().sorted()) if (out.size < MAX_CHAPTERS && b > out.last() && content.until(b)) {
            out += b
            content = MobiPositions.Content(text, b)
        }
        if (out.size > 1 && !content.until(text.size)) out.removeAt(out.size - 1)
        return out.toIntArray()
    }

    /** L'indice scritto nel libro come pagina di collegamenti, quando manca quello vero. */
    private fun written(): List<TocEntry> {
        val head = String(text, 0, minOf(text.size, 20_000), header.charset)
        var at = -1
        Markup.read(head, object : Markup.Handler {
            override fun open(tag: Tag) {
                if (tag.name == "reference" && tag["type"].equals("toc", true) && at < 0) at = tag["filepos"]?.trim()?.toIntOrNull() ?: -1
            }
        })
        if (at !in text.indices) return emptyList()
        val part = target(at).part
        val out = ArrayList<TocEntry>()
        Markup.read(String(text, at, starts.getOrElse(part + 1) { text.size } - at, header.charset), object : Markup.Handler {
            var to = -1
            val title = StringBuilder()

            override fun open(tag: Tag) {
                if (tag.name != "a") return
                to = tag["filepos"]?.trim()?.toIntOrNull() ?: -1
                title.clear()
            }

            override fun text(s: String) {
                if (to >= 0) title.append(s)
            }

            override fun close(name: String, start: Int) {
                if (name != "a" || to < 0) return
                if (out.size < Book.MAX_CONTENTS) entry(title.toString(), 0, to)?.let(out::add)
                to = -1
            }
        })
        return out
    }

    private val addresses = object : BookAddresses {
        override fun image(tag: Tag): String? = tag["recindex"]?.trim()?.toIntOrNull()?.let(images::address)

        override fun target(tag: Tag): Target? = tag["filepos"]?.trim()?.toIntOrNull()?.takeIf { it in text.indices }?.let(::target)
    }

    private companion object {
        const val MAX_CHAPTERS = 3000
    }
}
