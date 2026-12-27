package net.maxeo.casadoc.view.book

import net.maxeo.casadoc.R
import net.maxeo.casadoc.archive.Archive
import net.maxeo.casadoc.archive.ArchiveEntry
import net.maxeo.casadoc.archive.Archives
import net.maxeo.casadoc.archive.PasswordException
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.Layout
import net.maxeo.casadoc.view.PageInfo
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import java.io.File

/** Fumetti: archivi di immagini, una per pagina. */
object ComicReader {
    // quelle che la WebView sa disegnare
    private val IMAGES = setOf("jpg", "jpeg", "jpe", "jfif", "png", "gif", "webp", "avif", "bmp")

    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource {
        val archive = try {
            Archives.open(file)
        } catch (e: CasadocException) {
            throw UnreadableException(e.message!!, e)
        } catch (e: PasswordException) {
            throw UnreadableException(LOCKED, e)
        }
        try {
            val pages = archive.files().filter { FileTypes.extensionOf(it.name) in IMAGES }.sortedWith { a, b -> NaturalOrder.compare(a.path, b.path) }
            if (pages.isEmpty()) throw UnreadableException(tr(R.string.book_comic_empty))
            return Comic(archive, pages)
        } catch (e: Throwable) {
            archive.close()
            throw e
        }
    }

    internal val LOCKED get() = tr(R.string.book_comic_locked)
}

private class Comic(private val archive: Archive, private val pages: List<ArchiveEntry>) : PageSource() {
    // la prima si legge comunque subito: dà la misura a tutte
    private var first: ByteArray? = page(0)

    override val info: PageInfo = run {
        val size = ImageSize.of(first!!)?.takeIf { (w, h) -> w in 1..50_000 && h in 1..50_000 } ?: (1000 to 1500)
        PageInfo(Layout.SLIDES, "comic", List(pages.size) { tr(R.string.common_page_number, "${it + 1}") }, size.first.toDouble(), size.second.toDouble())
    }

    override fun html(part: Int) = "<img src=\"res/$part\" alt=\"${Html.attribute(tr(R.string.common_page_number, "${part + 1}"))}\">"

    override fun resource(name: String): PageResource? {
        val i = name.toIntOrNull()?.takeIf { it in pages.indices } ?: return null
        val bytes = first?.takeIf { i == 0 } ?: try {
            page(i)
        } catch (e: UnreadableException) {
            // manca solo questa pagina
            return null
        }
        first = null
        return PageResource(FileTypes.mimeOf(pages[i].name) ?: "image/jpeg", bytes)
    }

    private fun page(i: Int) = try {
        archive.read(pages[i], MAX_PAGE)
    } catch (e: CasadocException) {
        throw UnreadableException(e.message!!, e)
    } catch (e: PasswordException) {
        throw UnreadableException(ComicReader.LOCKED, e)
    }

    override fun close() = archive.close()

    private companion object {
        const val MAX_PAGE = 64 * 1024 * 1024
    }
}

/** L'ordine in cui le persone contano: «pagina 2» prima di «pagina 10». */
internal object NaturalOrder : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            if (a[i] in '0'..'9' && b[j] in '0'..'9') {
                val x = digits(a, i)
                val y = digits(b, j)
                i += x.length
                j += y.length
                val (m, n) = x.trimStart('0') to y.trimStart('0')
                val c = if (m.length != n.length) m.length - n.length else m.compareTo(n)
                if (c != 0) return c
            } else {
                val c = a[i].lowercaseChar().compareTo(b[j].lowercaseChar())
                if (c != 0) return c
                i++
                j++
            }
        }
        return (a.length - i).compareTo(b.length - j).takeIf { it != 0 } ?: a.compareTo(b)
    }

    private fun digits(s: String, from: Int): String {
        var end = from
        while (end < s.length && s[end] in '0'..'9') end++
        return s.substring(from, end)
    }
}

/** Larghezza e altezza di un'immagine dai suoi primi byte, senza disegnarla. */
internal object ImageSize {
    fun of(b: ByteArray): Pair<Int, Int>? = try {
        when {
            b.text(1, "PNG") -> b.big(18) to b.big(22)
            b.text(0, "GIF8") -> b.little(6) to b.little(8)
            b.text(0, "BM") -> b.little(18) to kotlin.math.abs(b.little(22).toShort().toInt())
            b.text(0, "RIFF") && b.text(8, "WEBP") -> when {
                b.text(12, "VP8X") -> (b.little(24) or (b.at(26) shl 16)) + 1 to (b.little(27) or (b.at(29) shl 16)) + 1
                b.text(12, "VP8L") -> (b.little(21) and 0x3fff) + 1 to ((b.little(23) shl 2 or (b.at(22) shr 6)) and 0x3fff) + 1
                else -> (b.little(26) and 0x3fff) to (b.little(28) and 0x3fff)
            }
            b.at(0) == 0xff && b.at(1) == 0xd8 -> jpeg(b)
            else -> null
        }
    } catch (e: IndexOutOfBoundsException) {
        null
    }

    private fun jpeg(b: ByteArray): Pair<Int, Int>? {
        var at = 2
        while (true) {
            while (b.at(at) != 0xff) at++
            while (b.at(at) == 0xff) at++
            val marker = b.at(at++)
            if (marker in 0xc0..0xcf && marker != 0xc4 && marker != 0xc8 && marker != 0xcc) return b.big(at + 5) to b.big(at + 3)
            if (marker == 0xd9 || marker == 0xda) return null
            if (marker !in 0xd0..0xd8 && marker != 1) at += maxOf(2, b.big(at))
        }
    }

    // le misure più grandi di 65.535 qui non servono
    private fun ByteArray.at(i: Int) = this[i].toInt() and 255
    private fun ByteArray.big(i: Int) = at(i) shl 8 or at(i + 1)
    private fun ByteArray.little(i: Int) = at(i + 1) shl 8 or at(i)
    private fun ByteArray.text(at: Int, s: String) = size >= at + s.length && s.indices.all { this[at + it] == s[it].code.toByte() }
}
