package net.maxeo.casadoc.view.text

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.PageSource

/** Le voci di una scaletta m3u o pls. */
internal object PlaylistReader {
    class Entry(val title: String, val address: String, val seconds: Int)

    private const val MAX_ENTRIES = 20_000
    private val EXTINF = Regex("^#EXTINF:\\s*(-?\\d{1,9})[^,]{0,2000},(.*)$")
    private val PLS = Regex("^(File|Title|Length)(\\d{1,9})\\s*=(.*)$", RegexOption.IGNORE_CASE)

    fun open(file: TextFile): PageSource {
        val entries = parse(file)
        if (entries.isEmpty()) return TextSource(file)
        val pages = entries.take(MAX_ENTRIES).chunked(500)
        val warnings = if (entries.size > MAX_ENTRIES) listOf(tr(R.string.text_playlist_long, MAX_ENTRIES)) else emptyList()
        return HtmlSource(pages.size, warnings) { part ->
            pages[part].withIndex().joinToString("", "<ol class=\"playlist\" start=\"${part * 500 + 1}\">", "</ol>") { (_, e) ->
                val address = Html.link(e.address)?.let { "<a href=\"$it\">${Html.text(e.address)}</a>" } ?: Html.text(e.address)
                val length = if (e.seconds > 0) " <u>%d:%02d</u>".format(e.seconds / 60, e.seconds % 60) else ""
                "<li><b>${Html.text(e.title.ifEmpty { e.address.substringAfterLast('/').substringAfterLast('\\') })}</b>$length<br><small>$address</small></li>"
            }
        }
    }

    fun parse(file: TextFile): List<Entry> = file.reader().useLines { lines ->
        val out = ArrayList<Entry>()
        val numbered = sortedMapOf<Int, Array<String>>()
        var title = ""
        var seconds = 0
        for (raw in lines) {
            val line = raw.trim().take(4000)
            val pls = PLS.find(line)
            when {
                out.size > MAX_ENTRIES || numbered.size > MAX_ENTRIES -> break
                pls != null -> numbered.getOrPut(pls.groupValues[2].toInt()) { Array(3) { "" } }[when (pls.groupValues[1].lowercase()) { "file" -> 0; "title" -> 1; else -> 2 }] = pls.groupValues[3].trim()
                line.startsWith("#EXTINF") -> EXTINF.find(line)?.let {
                    seconds = it.groupValues[1].toInt()
                    title = it.groupValues[2].trim()
                }
                line.isEmpty() || line[0] == '#' || line[0] == '[' || numbered.isNotEmpty() || line.startsWith("NumberOfEntries", true) || line.startsWith("Version=", true) -> Unit
                else -> {
                    out += Entry(title, line, seconds)
                    title = ""
                    seconds = 0
                }
            }
        }
        out + numbered.values.filter { it[0].isNotEmpty() }.map { Entry(it[1], it[0], it[2].toIntOrNull() ?: 0) }
    }
}
