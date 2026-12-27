package net.maxeo.casadoc.view.book

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.ooxml.OfficePackage
import net.maxeo.casadoc.view.ooxml.PackageImages
import net.maxeo.casadoc.view.ooxml.XmlNode
import java.io.File

/** Libri EPUB, versione 2 e 3. */
object EpubReader {
    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource {
        val pack = OfficePackage.open(file) { it.substringAfterLast('.').lowercase() in AUDIO }
        try {
            return BookPage(EpubBook(pack).read(name))
        } catch (e: Throwable) {
            pack.close()
            throw e
        }
    }

    private val AUDIO = setOf("mp3", "m4a", "m4b", "mp4", "aac", "ogg", "oga", "opus", "wav")
}

private class EpubBook(private val pack: OfficePackage) {
    private class Item(val name: String, val type: String, val properties: String, val overlay: String?)

    private val images = PackageImages(pack)
    private val sheets = HashMap<String, BookStyles>()
    private val warnings = ArrayList<String>()
    private lateinit var parts: Map<String, Int>

    fun read(fileName: String): Book {
        val opfName = pack.takeIf { it.has(CONTAINER) }?.xml(CONTAINER)?.descendants()?.firstOrNull { it.name == "rootfile" }?.get("full-path")?.let { OfficePackage.resolve("", decoded(it)) }?.takeIf(pack::has)
            ?: pack.names.firstOrNull { it.endsWith(".opf", true) } ?: throw UnreadableException(tr(R.string.book_not_a_book))
        val opf = pack.xml(opfName)!!
        val folder = opfName.substringBeforeLast('/', "")
        val items = LinkedHashMap<String, Item>()
        for (n in opf.child("manifest")?.children("item").orEmpty()) items[n["id"].orEmpty()] = Item(OfficePackage.resolve(folder, decoded(n["href"].orEmpty())), n["media-type"].orEmpty(), n["properties"].orEmpty(), n["media-overlay"])

        val spine = opf.child("spine")
        val listed = spine?.children("itemref").orEmpty().mapNotNull { items[it["idref"]] }.distinctBy { it.name }
        val chapters = listed.filter { pack.has(it.name) }.take(MAX_CHAPTERS)
        checkProtection(chapters)
        if (chapters.isEmpty()) throw UnreadableException(tr(R.string.book_nothing_to_read))
        if (chapters.size < listed.size) warnings += tr(R.string.book_chapters_missing)
        if (chapters.any { pack.size(it.name) > MAX_CHAPTER }) warnings += tr(R.string.book_chapters_cut)
        parts = chapters.withIndex().associate { (i, c) -> c.name.lowercase() to i }

        val contents = contents(items, spine?.get("toc"))
        val titles = Book.titles(contents, chapters.size)
        val metadata = opf.child("metadata")
        // nei vecchi epub titolo e autore stanno un livello più sotto
        val data = metadata?.descendants().orEmpty().toList()
        fun first(name: String) = data.firstOrNull { it.name == name && it.text.isNotBlank() }?.text?.let(Book::oneLine).orEmpty()
        val title = first("title").ifEmpty { fileName.substringBeforeLast('.') }
        val identifier = data.firstOrNull { it.name == "identifier" && it["id"] == opf["unique-identifier"] }?.text?.trim().orEmpty().ifEmpty { first("identifier") }
        return Book(
            id = "epub:$identifier:$title",
            title = title,
            author = data.filter { it.name == "creator" && it.text.isNotBlank() }.take(4).joinToString(", ") { Book.oneLine(it.text) },
            language = first("language"),
            cover = (items.values.firstOrNull { "cover-image" in it.properties } ?: data.firstOrNull { it.name == "meta" && it["name"] == "cover" }?.get("content")?.let(items::get))?.let { images.address(it.name) },
            chapters = chapters.mapIndexed { i, c -> Chapter(titles[i], pack.size(c.name)) { chapter(i, c) } },
            contents = contents,
            resources = object : BookResources {
                override fun resource(name: String): PageResource? = images.resource(name)
                override fun close() = pack.close()
            },
            warnings = warnings,
            narration = narration(chapters, items),
        )
    }

    // ---------------------------------------------------------------- audio

    // ogni capitolo letto dice qual è il suo documento SMIL; lì ogni pezzo di testo ha il suo pezzo d'audio
    private fun narration(chapters: List<Item>, items: Map<String, Item>): BookNarration? {
        val overlays = chapters.mapNotNull { items[it.overlay]?.name }.distinct().filter(pack::has)
        if (overlays.isEmpty()) return null
        return object : BookNarration {
            override fun texts(): List<NarratedText> {
                val pairs = overlays.flatMap { o ->
                    val folder = o.substringBeforeLast('/', "")
                    Smil.read(text(o, MAX_CHAPTER)).mapNotNull { p -> parts[name(folder, p.text).lowercase()]?.let { Triple(it, name(folder, p.audio), p) } }
                }
                fun id(p: Smil.Pair) = decoded(p.text.substringAfter('#', ""))
                val said = pairs.groupBy { it.first }.mapValues { (part, all) -> TextById.read(text(chapters[part].name, MAX_CHAPTER), all.mapTo(HashSet()) { id(it.third) }) }
                return pairs.map { (part, audio, p) -> NarratedText(part, audio, p.start, p.end, said[part]?.get(id(p)).orEmpty()) }
            }

            override fun size(audio: String) = pack.size(audio)
            override fun open(audio: String) = pack.open(audio)
        }
    }

    private fun chapter(part: Int, item: Item): String {
        if (item.type.startsWith("image/") && !item.type.contains("svg")) return images.address(item.name)?.let { "<img src=\"$it\" alt=\"\">" }.orEmpty()
        return BookHtml.clean(text(item.name, MAX_CHAPTER), part, Addresses(item.name.substringBeforeLast('/', ""), part))
    }

    private inner class Addresses(val folder: String, val part: Int) : BookAddresses {
        override fun image(tag: Tag): String? = (tag["src"] ?: tag["href"])?.takeIf { ':' !in it }?.let { images.address(name(folder, it)) }

        override fun target(tag: Tag): Target? = tag["href"]?.let { target(folder, it, part) }

        override fun styles(tag: Tag): BookStyles? {
            val name = name(folder, tag["href"] ?: return null)
            if (!pack.has(name)) return null
            return sheets.getOrPut(name) { BookStyles().apply { add(text(name, MAX_STYLES)) } }
        }
    }

    private fun name(folder: String, address: String) = OfficePackage.resolve(folder, decoded(address.substringBefore('#').substringBefore('?')))

    private fun target(folder: String, address: String, here: Int?): Target? {
        val anchor = address.substringAfter('#', "").let(::decoded).ifEmpty { null }
        if (address.startsWith("#")) return here?.let { Target(it, anchor) }
        if (':' in address.substringBefore('#')) return null
        return parts[name(folder, address).lowercase()]?.let { Target(it, anchor) }
    }

    // ---------------------------------------------------------------- indice

    private fun contents(items: Map<String, Item>, ncxId: String?): List<TocEntry> {
        val nav = items.values.firstOrNull { "nav" in it.properties.split(' ') && pack.has(it.name) }
        val out = nav?.let { fromNav(it.name) }.orEmpty()
        if (out.isNotEmpty()) return out
        val ncx = items[ncxId]?.takeIf { pack.has(it.name) } ?: items.values.firstOrNull { it.type == "application/x-dtbncx+xml" && pack.has(it.name) } ?: return emptyList()
        return try {
            ArrayList<TocEntry>().also { list -> pack.xml(ncx.name)?.child("navMap")?.let { fromNcx(it, ncx.name.substringBeforeLast('/', ""), 0, list) } }
        } catch (e: UnreadableException) {
            // un indice rovinato non impedisce di leggere il libro
            emptyList()
        }
    }

    private fun fromNcx(node: XmlNode, folder: String, level: Int, out: MutableList<TocEntry>) {
        for (p in node.children("navPoint")) {
            if (out.size >= Book.MAX_CONTENTS || level > MAX_LEVEL) return
            val title = Book.oneLine(p.path("navLabel", "text")?.text.orEmpty())
            val target = p.child("content")?.get("src")?.let { target(folder, it, null) }
            if (target != null && title.isNotEmpty()) out += TocEntry(title, level, target)
            fromNcx(p, folder, level + 1, out)
        }
    }

    private fun fromNav(name: String): List<TocEntry> {
        val folder = name.substringBeforeLast('/', "")
        val out = ArrayList<TocEntry>()
        Markup.read(text(name, MAX_CHAPTER), object : Markup.Handler {
            var inside = false
            var level = -1
            var target: Target? = null
            val title = StringBuilder()

            override fun open(tag: Tag) {
                if (tag.name == "nav") inside = "toc" in tag["epub:type"].orEmpty().split(' ') || tag["role"] == "doc-toc"
                if (!inside) return
                if (tag.name == "ol") level++
                if (tag.name == "a") {
                    target = tag["href"]?.let { target(folder, it, parts[name.lowercase()]) }
                    title.clear()
                }
            }

            override fun text(s: String) {
                if (target != null) title.append(s)
            }

            override fun close(name: String, start: Int) {
                if (name == "nav") inside = false
                if (name == "ol") level--
                val t = target
                if (name != "a" || t == null) return
                if (out.size < Book.MAX_CONTENTS && title.isNotBlank()) out += TocEntry(Book.oneLine(title.toString()), level.coerceIn(0, MAX_LEVEL), t)
                target = null
            }
        })
        return out
    }

    // ---------------------------------------------------------------- protezione

    // anche i caratteri incorporati si dichiarano «cifrati», ma con un metodo pubblico: conta solo se lo sono i capitoli
    private fun checkProtection(chapters: List<Item>) {
        val names = chapters.mapTo(HashSet()) { it.name.lowercase() }
        val locked = pack.takeIf { it.has(ENCRYPTION) }?.xml(ENCRYPTION)?.descendants().orEmpty()
            .filter { it.name == "CipherReference" }.any { OfficePackage.resolve("", decoded(it["URI"].orEmpty())).lowercase() in names }
        // con rights.xml alcuni negozi non dicono che cosa è cifrato: si vede dal primo capitolo
        val garbled = chapters.isNotEmpty() && pack.has(RIGHTS) && text(chapters[0].name, 2000).let { t -> '<' !in t.trimStart('\uFEFF', ' ', '\n', '\r', '\t').take(1) }
        if (locked || garbled) throw UnreadableException(Book.PROTECTED)
    }

    // ---------------------------------------------------------------- testi

    private fun text(name: String, max: Int): String {
        return BookText.decode(pack.open(name)?.use { BookText.read(it, max) } ?: return "")
    }

    private fun decoded(address: String): String = if ('%' !in address) address.trim() else try {
        java.net.URLDecoder.decode(address.trim().replace("+", "%2B"), "UTF-8")
    } catch (e: IllegalArgumentException) {
        address
    }

    private companion object {
        const val CONTAINER = "META-INF/container.xml"
        const val ENCRYPTION = "META-INF/encryption.xml"
        const val RIGHTS = "META-INF/rights.xml"
        const val MAX_CHAPTERS = 3000
        const val MAX_CHAPTER = 8 shl 20
        const val MAX_STYLES = 1 shl 20
        const val MAX_LEVEL = 8
    }
}
