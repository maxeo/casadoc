package net.maxeo.casadoc.view.book

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.UnreadableException

/**
 * KF8 (azw3): il testo è un seguito di «scheletri», uno per capitolo, ognuno seguito dai pezzi da infilargli dentro; fogli di stile
 * e disegni stanno in fondo allo stesso testo, divisi dalla tabella FDST.
 */
internal class Kf8Book(db: PalmDatabase, private val header: MobiHeader, private val images: MobiImages) : MobiContent {
    private class Piece(val insertAt: Int, val length: Int)

    /** [start]: la posizione del capitolo contando i pezzi già al loro posto; [length] è quella del solo scheletro. */
    private class Skeleton(val start: Int, val length: Int, val pieces: List<Piece>) {
        val size = length + pieces.sumOf { it.length }
    }

    private val all = header.text()
    private val flows = flows(db)
    private val pieces: List<Piece>
    private val skeletons: List<Skeleton>
    private val positions: IntArray
    private val styles = HashMap<Int, BookStyles>()
    override val contents: List<TocEntry>
    override val chapters: List<Chapter>

    init {
        val end = flows[0].last + 1
        pieces = table(db, header.fragments).map { Piece(it.name.trim().toIntOrNull() ?: -1, it.value(6, 1)) }
        val rows = table(db, header.skeletons)
        var next = 0
        val list = ArrayList<Skeleton>()
        for (r in rows.take(MAX_CHAPTERS)) {
            val count = r.value(1).coerceIn(0, pieces.size - next)
            val s = Skeleton(r.value(6, 0), r.value(6, 1), pieces.subList(next, next + count))
            next += count
            if (s.start < 0 || s.length < 0 || s.pieces.any { it.length < 0 } || s.pieces.sumOf { it.length.toLong() } + s.length > end - s.start) throw broken()
            list += s
        }
        skeletons = list.ifEmpty { listOf(Skeleton(0, end, emptyList())) }

        val index = MobiPositions.contents(db, header)
        // «kindle:pos:fid:0001:off:0000000A»: pezzo e distanza dal suo inizio, in base 32
        val linked = MobiPositions.find(all, LINK).mapNotNull { at -> position(String(all, at, minOf(all.size - at, LINK_LENGTH), Charsets.ISO_8859_1)) }
        val listed = index?.entries.orEmpty().map { position(it.value(6, 0), it.value(6, 1)) ?: it.value(1) }
        positions = (linked + listed).filter { it >= 0 }.distinct().sorted().toIntArray()
        contents = index?.entries.orEmpty().mapIndexedNotNull { i, e ->
            val title = Book.oneLine(Entities.decode(index!!.text(e.value(3))))
            target(listed[i])?.takeIf { title.isNotEmpty() }?.let { TocEntry(title, e.value(4).coerceIn(0, 8), it) }
        }.take(Book.MAX_CONTENTS)
        val titles = Book.titles(contents, skeletons.size)
        chapters = skeletons.mapIndexed { i, s -> Chapter(titles[i], s.size.toLong()) { chapter(i, s) } }
    }

    private fun chapter(part: Int, s: Skeleton): String {
        val text = StringBuilder(String(all, s.start, s.length, Charsets.ISO_8859_1))
        var from = s.start + s.length
        for (p in s.pieces) {
            // un carattere per byte: le posizioni sono in byte
            text.insert((p.insertAt - s.start).coerceIn(0, text.length), String(all, from, p.length, Charsets.ISO_8859_1))
            from += p.length
        }
        val bytes = text.toString().toByteArray(Charsets.ISO_8859_1)
        val here = positions.filter { it in s.start until s.start + s.size }.map { it - s.start }.toIntArray()
        return BookHtml.clean(String(MobiPositions.marked(bytes, 0, bytes.size, here), header.charset), part, addresses)
    }

    private fun target(position: Int): Target? {
        val i = skeletons.indexOfFirst { position in it.start until it.start + it.size }
        return if (i < 0) null else Target(i, "p${position - skeletons[i].start}")
    }

    private fun position(piece: Int, offset: Int): Int? = pieces.getOrNull(piece)?.takeIf { it.insertAt >= 0 && offset >= 0 }?.let { it.insertAt + offset }

    private fun position(link: String): Int? {
        val piece = link.removePrefix(LINK).substringBefore(':').toIntOrNull(32) ?: return null
        return position(piece, link.substringAfter(":off:", "").take(10).takeWhile { it.isLetterOrDigit() }.toIntOrNull(32) ?: return null)
    }

    private val addresses = object : BookAddresses {
        override fun image(tag: Tag): String? {
            val address = tag["src"] ?: tag["href"] ?: return null
            number(address, "kindle:embed:")?.let { return images.address(it) }
            return number(address, "kindle:flow:")?.takeIf { it in flows.indices }?.let { wrapped(it) ?: "res/flow/$it" }
        }

        override fun target(tag: Tag): Target? = tag["href"]?.takeIf { it.startsWith(LINK) }?.let(::position)?.let(::target)

        override fun styles(tag: Tag): BookStyles? = number(tag["href"].orEmpty(), "kindle:flow:")?.takeIf { it in 1 until flows.size }?.let { n ->
            styles.getOrPut(n) { BookStyles().apply { add(String(flow(n), header.charset)) } }
        }
    }

    /** La foto dentro un disegno che le fa solo da cornice, come quasi tutte le copertine: da sola la pagina non la troverebbe. */
    private fun wrapped(flow: Int): String? {
        val bytes = flow(flow)
        if (bytes.size > MAX_FRAME) return null
        var inside: String? = null
        Markup.read(String(bytes, header.charset), object : Markup.Handler {
            override fun open(tag: Tag) {
                if (tag.name == "image" && inside == null) inside = tag["href"]?.let { number(it, "kindle:embed:") }?.let(images::address)
            }
        })
        return inside
    }

    private fun number(address: String, prefix: String): Int? = if (address.startsWith(prefix)) address.drop(prefix.length).takeWhile { it.isLetterOrDigit() }.toIntOrNull(32) else null

    /** I disegni SVG, che stanno nel testo e non fra le immagini. */
    override fun resource(name: String): PageResource? {
        val n = name.takeIf { it.startsWith("flow/") }?.drop(5)?.toIntOrNull()?.takeIf { it in 1 until flows.size } ?: return null
        val bytes = flow(n)
        return if (BookImages.typeOf(bytes) == "image/svg+xml") PageResource("image/svg+xml", bytes) else null
    }

    private fun flow(n: Int) = all.copyOfRange(flows[n].first, flows[n].last + 1)

    private fun flows(db: PalmDatabase): List<IntRange> {
        val whole = listOf(all.indices)
        val b = (if (header.fdst > 0) db.recordOrNull(header.base + header.fdst) else null)?.takeIf { it.startsWith("FDST") } ?: return whole
        val out = (0 until minOf(b.u32(8).toInt(), (b.size - 12) / 8)).map { b.u32(12 + it * 8).toInt() until minOf(all.size.toLong(), b.u32(16 + it * 8)).toInt() }
        return if (out.isEmpty() || out.any { it.first < 0 || it.first > it.last + 1 } || out[0].first != 0) whole else out
    }

    private fun table(db: PalmDatabase, at: Int): List<MobiIndex.Entry> = if (at < 1) emptyList() else MobiIndex(db, header.base + at, header.charset).entries

    private fun broken() = UnreadableException(tr(R.string.common_file_damaged))

    private companion object {
        const val LINK = "kindle:pos:fid:"
        // il prefisso, quattro cifre, «:off:» e dieci cifre
        const val LINK_LENGTH = 34
        const val MAX_CHAPTERS = 3000
        const val MAX_FRAME = 4000
    }
}
