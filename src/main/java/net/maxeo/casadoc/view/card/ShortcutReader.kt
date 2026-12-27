package net.maxeo.casadoc.view.card

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.l10n.trCount
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.ooxml.Xml
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Collegamenti a pagine web (.url di Windows, .webloc di Apple) e torrent. */
object ShortcutReader {
    private const val MAX_LINK = 1L shl 20
    private const val MAX_TORRENT = 32L shl 20
    private const val MAX_FILES = 2000

    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource = when (FileTypes.extensionOf(name)) {
        "torrent" -> torrent(Cards.bytes(file, MAX_TORRENT), name)
        "webloc" -> page(webloc(Cards.bytes(file, MAX_LINK)), name)
        else -> Cards.bytes(file, MAX_LINK).let { b -> page(if (isPlist(b)) webloc(b) else windows(Cards.decode(b)), name) }
    }

    private fun page(address: String?, name: String): PageSource {
        if (address.isNullOrBlank()) throw UnreadableException(tr(R.string.card_no_address))
        // si mostra per intero: chi tocca deve vedere dove va
        val site = Html.link(address)?.let { SITE.find(address)?.groupValues?.get(1) }.orEmpty()
        val note = if (Html.link(address) == null) "<p class=\"subtitle\">${tr(R.string.card_not_web)}</p>" else ""
        return CardPage(Cards.title(name), Cards.card(Cards.title(name), site, Cards.rows(tr(R.string.common_address) to Cards.link(address, address)) + note))
    }

    private fun windows(s: String): String? {
        // [InternetShortcut], poi URL=…; altre sezioni possono avere una URL loro
        val section = s.substringAfter("[InternetShortcut]", s)
        return section.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("URL=", true) }?.drop(4)?.trim()
    }

    // ---------------------------------------------------------------- plist di Apple

    private fun isPlist(b: ByteArray) = b.size > 40 && String(b, 0, 6, Charsets.ISO_8859_1) == "bplist"

    private fun webloc(b: ByteArray): String? {
        if (isPlist(b)) return binary(b)
        val nodes = Xml.parse(b.inputStream()).descendants().toList()
        val key = nodes.indexOfFirst { it.name == "key" && it.text.trim() == "URL" }
        return if (key < 0) null else nodes.getOrNull(key + 1)?.takeIf { it.name == "string" }?.text?.trim()
    }

    // in fondo c'è dove stanno gli oggetti; quello principale è un dizionario con la voce «URL»
    private fun binary(b: ByteArray): String? {
        fun broken() = UnreadableException(tr(R.string.common_file_damaged))
        fun number(at: Int, size: Int): Int {
            if (at < 0 || size !in 1..8 || at + size > b.size) throw broken()
            val n = (0 until size).fold(0L) { n, i -> n shl 8 or (b[at + i].toLong() and 0xff) }
            return if (n in 0..b.size) n.toInt() else throw broken()
        }
        // il primo byte di un oggetto: tipo e misura
        fun mark(at: Int) = b.getOrNull(at)?.let { it.toInt() and 0xff } ?: throw broken()
        val end = b.size - 32
        val offsetSize = b[end + 6].toInt()
        val referenceSize = b[end + 7].toInt()
        val count = number(end + 8, 8)
        val table = number(end + 24, 8)
        fun position(i: Int) = if (i < count) number(table + i * offsetSize, offsetSize) else throw broken()

        // quanti elementi ha un oggetto, e dove cominciano: da 15 in su il numero sta in un intero a parte
        fun size(at: Int): Pair<Int, Int> {
            val low = mark(at) and 0x0f
            if (low < 15) return low to at + 1
            val bytes = 1 shl (mark(at + 1) and 0x0f)
            return number(at + 2, bytes) to at + 2 + bytes
        }
        fun string(at: Int): String? {
            val kind = mark(at) shr 4
            if (kind != 5 && kind != 6) return null
            val (length, from) = size(at)
            val bytes = if (kind == 6) length * 2 else length
            if (from + bytes > b.size) throw broken()
            return String(b, from, bytes, if (kind == 6) Charsets.UTF_16BE else Charsets.US_ASCII)
        }
        val top = position(number(end + 16, 8))
        if (mark(top) shr 4 != 0xd) return null
        val (entries, from) = size(top)
        val i = (0 until entries).firstOrNull { string(position(number(from + it * referenceSize, referenceSize))) == "URL" } ?: return null
        return string(position(number(from + (entries + i) * referenceSize, referenceSize)))
    }

    // ---------------------------------------------------------------- torrent

    private fun torrent(b: ByteArray, name: String): PageSource {
        val root = Bencode(b).read() as? Map<*, *> ?: throw UnreadableException(tr(R.string.card_torrent_damaged))
        val info = root["info"] as? Map<*, *> ?: throw UnreadableException(tr(R.string.card_torrent_damaged))
        val title = text(info["name.utf-8"]) ?: text(info["name"]) ?: Cards.title(name)
        val files = files(info, title)
        val trackers = (listOfNotNull(text(root["announce"])) + (root["announce-list"] as? List<*>).orEmpty().flatMap { (it as? List<*>).orEmpty() }.mapNotNull(::text)).distinct().take(200)
        val created = (root["creation date"] as? Long)?.takeIf { it in 1..32_503_680_000 }?.let { LocalDateTime.ofEpochSecond(it, 0, ZoneOffset.UTC) }
        val head = Cards.card(title, tr(R.string.card_torrent_what), Cards.rows(
            tr(R.string.card_content) to trCount(R.plurals.card_files_and_size, files.size, Formats.number(files.size.toLong()), Formats.fineSize(files.sumOf { it.second })),
            tr(R.string.card_comment) to (text(root["comment.utf-8"]) ?: text(root["comment"]))?.let(Cards::prose),
            tr(R.string.card_created_on) to created?.let { Formats.writtenDate(it.toLocalDate()) },
            tr(R.string.card_created_with) to text(root["created by"])?.let(Html::text),
            tr(R.string.card_private) to if (info["private"] == 1L) tr(R.string.card_yes) else null,
        ))
        val list = files.take(MAX_FILES).joinToString("") { (path, size) -> "<tr><td>${Html.text(path)}</td><td class=\"n\">${Formats.fineSize(size)}</td></tr>" }
        val warnings = if (files.size > MAX_FILES) listOf(tr(R.string.card_torrent_cut, Formats.number(files.size.toLong()), Formats.number(MAX_FILES.toLong()))) else emptyList()
        val servers = if (trackers.isEmpty()) "" else Cards.heading(tr(R.string.card_trackers)) + Cards.card("", "", trackers.joinToString("", "<ul>", "</ul>") { "<li>${Html.text(it)}</li>" })
        return CardPage(title, head + Cards.heading(tr(R.string.card_files)) + Cards.card("", "", "<table>$list</table>") + servers, warnings)
    }

    /** Nome e misura di ogni file: uno solo, un elenco (versione 1) o un albero di cartelle (versione 2). */
    private fun files(info: Map<*, *>, title: String): List<Pair<String, Long>> {
        (info["files"] as? List<*>)?.let { all ->
            return all.filterIsInstance<Map<*, *>>().filter { f -> "p" !in text(f["attr"]).orEmpty() }.map { f -> ((f["path.utf-8"] ?: f["path"]) as? List<*>).orEmpty().mapNotNull(::text).joinToString("/") to size(f["length"]) }
        }
        val tree = info["file tree"] as? Map<*, *> ?: return listOf(title to size(info["length"]))
        val out = ArrayList<Pair<String, Long>>()
        fun visit(folder: Map<*, *>, path: String) {
            for ((name, x) in folder) if (x is Map<*, *>) {
                val leaf = x[""] as? Map<*, *>
                if (leaf != null) out += "$path$name" to size(leaf["length"]) else visit(x, "$path$name/")
            }
        }
        visit(tree, "")
        return out
    }

    private fun size(v: Any?) = (v as? Long)?.takeIf { it in 0..(1L shl 50) } ?: 0L

    private fun text(v: Any?): String? = (v as? ByteArray)?.let(Cards::decode)?.ifBlank { null }

    private val SITE = Regex("""^https?://(?:[^/?#]*@)?([^/?#:]+)""", RegexOption.IGNORE_CASE)
}
