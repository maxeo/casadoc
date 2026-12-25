package net.maxeo.casadoc.convert.book

import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.book.Book
import net.maxeo.casadoc.view.book.BookImages
import net.maxeo.casadoc.view.ooxml.Xml
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.IllformedLocaleException
import java.util.Locale
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Scrive un libro come EPUB 3, un capitolo alla volta. [toPng] converte le immagini che gli epub non ammettono; null se non ci riesce. */
internal class EpubWriter(private val book: Book, private val progress: Progress, private val toPng: (ByteArray) -> ByteArray?) {
    private class Item(val name: String, val type: String, val properties: String = "")

    private val items = ArrayList<Item>()
    private val images = HashMap<String, String?>()
    private lateinit var zip: ZipOutputStream
    private val language = language()

    fun write(file: File) {
        // un collegamento a un punto che non c'è è un errore: prima si guarda quali ci sono
        val ids = book.chapters.mapIndexed { i, c ->
            progress.step(i.toLong(), book.chapters.size * 2L, c.title)
            HashSet<String>().also { found -> each(Node.parse(html(i))) { n -> n.attributes["id"]?.let { found += Xhtml.idOf(it) } } }
        }
        fun link(id: String): String? {
            val part = id.drop(1).takeWhile(Char::isDigit).toIntOrNull()?.takeIf { it in book.chapters.indices } ?: return null
            val anchor = Xhtml.idOf(id)
            return if (anchor in ids[part]) "${page(part)}#$anchor" else page(part)
        }
        ZipOutputStream(file.outputStream().buffered()).use { z ->
            zip = z
            val type = "application/epub+zip".toByteArray()
            z.putNextEntry(ZipEntry("mimetype").apply {
                method = ZipEntry.STORED
                size = type.size.toLong()
                compressedSize = size
                crc = CRC32().apply { update(type) }.value
            })
            z.write(type)
            put("META-INF/container.xml", "$XML<container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles><rootfile full-path=\"book/book.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>")
            put("book/book.css", CSS)
            val spine = ArrayList<String>()
            val cover = book.cover?.let(::image)
            if (cover != null && book.cover !in html(0)) {
                chapter("cover.xhtml", book.title, "<p class=\"cover\"><img src=\"$cover\" alt=\"${Xhtml.escape(book.title)}\"/></p>", false)
                spine += "cover.xhtml"
            }
            book.chapters.forEachIndexed { i, c ->
                progress.step(book.chapters.size.toLong() + i, book.chapters.size * 2L, c.title)
                val writer = Xhtml(::link, ::image)
                val body = writer.write(html(i))
                chapter(page(i), c.title.ifBlank { book.title }, body, writer.hasMath)
                spine += page(i)
            }
            put("book/nav.xhtml", document(tr(R.string.convert_epub_contents), "<nav epub:type=\"toc\" id=\"toc\"><h1>${Xhtml.escape(tr(R.string.convert_epub_contents))}</h1>${contents(::link)}</nav>"))
            put("book/book.opf", description(spine, cover))
        }
    }

    private fun html(part: Int): String = try {
        book.chapters[part].html()
    } catch (e: IOException) {
        if (book.chapters.size == 1) throw UnreadableException(tr(R.string.book_chapter_damaged), e)
        "<p>${Xhtml.escape(tr(R.string.book_chapter_damaged))}</p>"
    }

    private fun each(n: Node, action: (Node) -> Unit) {
        action(n)
        n.children.forEach { each(it, action) }
    }

    private fun page(part: Int) = "c%04d.xhtml".format(Locale.ROOT, part + 1)

    private fun chapter(name: String, title: String, body: String, math: Boolean) {
        put("book/$name", document(title.ifBlank { "-" }, body))
        items += Item(name, "application/xhtml+xml", if (math) "mathml" else "")
    }

    private fun document(title: String, body: String) = "$XML<!DOCTYPE html>\n<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\" lang=\"$language\" xml:lang=\"$language\">" +
        "<head><meta charset=\"utf-8\"/><title>${Xhtml.escape(title)}</title><link rel=\"stylesheet\" type=\"text/css\" href=\"book.css\"/></head>\n<body>$body</body></html>\n"

    private fun put(name: String, text: String) = put(name, text.toByteArray())

    private fun put(name: String, bytes: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
    }

    /** L'indirizzo dell'immagine nel libro nuovo, dove si copia la prima volta che serve; null se manca o non si può mettere. */
    private fun image(address: String): String? = images.getOrPut(address) {
        var bytes = when {
            address.startsWith(SVG) -> Base64.getDecoder().decode(address.drop(SVG.length))
            address.startsWith("res/") -> try {
                book.resources.resource(address.drop(4))?.bytes
            } catch (_: IOException) {
                null
            }
            else -> null
        } ?: return@getOrPut null
        var type = BookImages.typeOf(bytes)
        if (type == "image/svg+xml" && !isPlain(bytes)) return@getOrPut null
        if (type == null || type == "image/bmp") {
            bytes = toPng(bytes) ?: return@getOrPut null
            type = "image/png"
        }
        val name = "i%04d.%s".format(Locale.ROOT, images.size + 1, type.substringAfter('/').substringBefore('+').replace("jpeg", "jpg"))
        // l'immagine va nello zip prima della pagina che la chiama
        put("book/$name", bytes)
        items += Item(name, type, if (address == book.cover) "cover-image" else "")
        name
    }

    // un disegno con script, o che chiama altri file, un epub non lo ammette
    private fun isPlain(svg: ByteArray): Boolean = try {
        Xml.parse(svg.inputStream()).let { it.name == "svg" && it.descendants().none { n -> n.name == "script" || n.name == "foreignObject" || (n["xlink:href"] ?: n["href"]).orEmpty().let { a -> a.isNotEmpty() && !a.startsWith("#") && !a.startsWith("data:image/") } } }
    } catch (_: UnreadableException) {
        false
    }

    private fun contents(link: (String) -> String?): String {
        val entries = book.contents.mapNotNull { e -> link(e.target.id)?.let { Triple(e.level, e.title, it) } }
            .ifEmpty { book.chapters.mapIndexed { i, c -> Triple(0, c.title.ifBlank { "${i + 1}" }, page(i)) } }
        val out = StringBuilder("<ol>")
        var depth = 0
        entries.forEachIndexed { i, (level, title, address) ->
            // un livello si apre solo dentro una voce, e mai due insieme
            val to = if (i == 0) 0 else minOf(level, depth + 1)
            if (i > 0) if (to > depth) out.append("<ol>") else {
                out.append("</li>")
                repeat(depth - to) { out.append("</ol></li>") }
            }
            depth = to
            out.append("<li><a href=\"").append(address).append("\">").append(Xhtml.escape(title.ifBlank { "-" })).append("</a>")
        }
        out.append("</li>")
        repeat(depth) { out.append("</ol></li>") }
        return out.append("</ol>").toString()
    }

    private fun description(spine: List<String>, cover: String?) = buildString {
        append(XML).append("<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"id\" xml:lang=\"").append(language).append("\"><metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">")
        append("<dc:identifier id=\"id\">urn:uuid:").append(UUID.nameUUIDFromBytes(book.id.toByteArray())).append("</dc:identifier>")
        append("<dc:title>").append(Xhtml.escape(book.title.ifBlank { "-" })).append("</dc:title><dc:language>").append(language).append("</dc:language>")
        if (book.author.isNotBlank()) append("<dc:creator>").append(Xhtml.escape(book.author)).append("</dc:creator>")
        append("<meta property=\"dcterms:modified\">").append(Instant.now().truncatedTo(ChronoUnit.SECONDS)).append("</meta>")
        // i lettori più vecchi cercano la copertina qui
        if (cover != null) append("<meta name=\"cover\" content=\"").append(cover.substringBefore('.')).append("\"/>")
        append("</metadata><manifest><item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/><item id=\"css\" href=\"book.css\" media-type=\"text/css\"/>")
        for (i in items) append("<item id=\"").append(i.name.substringBefore('.')).append("\" href=\"").append(i.name).append("\" media-type=\"").append(i.type).append('"')
            .append(if (i.properties.isEmpty()) "" else " properties=\"${i.properties}\"").append("/>")
        append("</manifest><spine>")
        for (s in spine) append("<itemref idref=\"").append(s.substringBefore('.')).append("\"/>")
        append("</spine></package>\n")
    }

    private fun language(): String = try {
        Locale.Builder().setLanguageTag(book.language.orEmpty().trim().replace('_', '-')).build().toLanguageTag()
    } catch (_: IllformedLocaleException) {
        "und"
    }

    private companion object {
        const val XML = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
        const val SVG = "data:image/svg+xml;base64,"
        const val CSS = """p { margin: 0 0 .7em; }
h1, h2, h3, h4, h5, h6 { line-height: 1.25; }
img { max-width: 100%; }
blockquote { margin: 1em 0 1em 1.3em; }
td, th { padding: .3em .6em .3em 0; vertical-align: top; }
.cover { text-align: center; }
.line { display: block; }
.mono { font-family: monospace; }
.italic { font-style: italic; }
.bold { font-weight: bold; }
.center { text-align: center; }
.right { text-align: right; }
.larger { font-size: 1.35em; font-weight: bold; }
.large { font-size: 1.15em; font-weight: bold; }
.small { font-size: .88em; }
.small-caps { font-variant: small-caps; }
.underline { text-decoration: underline; }
.strike { text-decoration: line-through; }
.super, .noteref { font-size: .75em; vertical-align: super; }
.sub { font-size: .75em; vertical-align: sub; }
.hidden { display: none; }
.missing { font-style: italic; }
.title { margin: .6em 0 1.4em; font-size: 1.3em; font-weight: bold; text-align: center; }
.subtitle { margin: 1.4em 0 .8em; font-weight: bold; text-align: center; }
.epigraph { margin: 1em 0 1.4em 28%; font-style: italic; }
.poem { margin: 1em 0 1em 1.4em; }
.stanza { margin-bottom: 1em; }
.verse { margin: 0; }
.text-author { text-align: right; }
"""
    }
}
