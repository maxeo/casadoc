package net.maxeo.casadoc.view.word

import net.maxeo.casadoc.view.PageSource
import java.io.File

/** Quello che si legge in una pagina già scritta, per le prove dei lettori che la fanno uguale a quella dei docx. */
class PageText(val html: String) {
    /** Il testo di ogni paragrafo, tabelle e caselle comprese; le tabulazioni e gli a capo sono scritti con `→` e `↵`. */
    val paragraphs: List<String> = html.replace("<span class=\"sky-docx-tab\"></span>", "→").replace("<br></div>", "</div>").replace("<br>", "↵")
        .split(START).drop(1).map { p -> p.substringAfter('>').replace(Regex("<[^>]*>"), "").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"") }

    /** Lo stile di un paragrafo che comincia con [text]. */
    fun paragraphCss(text: String): String = html.split(START).drop(1).single { it.substringAfter('>').replace(Regex("<[^>]*>"), "").startsWith(text) }.substringAfter("style=\"").substringBefore('"')

    /** Lo stile del pezzo di testo [text]; vuoto se è quello del paragrafo. */
    fun runCss(text: String): String = Regex("<(?:span|a) class=\"sky-docx-t[^\"]*\"( style=\"([^\"]*)\")?[^>]*>" + Regex.escape(text) + "</").find(html)?.groupValues?.get(2) ?: throw AssertionError("«$text» non c'è: $html")

    /** Le celle di tutte le tabelle: «colonne×righe testo». */
    val cells: List<String> = Regex("<td[^>]*colspan=\"(\\d+)\" rowspan=\"(\\d+)\">(.*?)</td>").findAll(html).map { m -> "${m.groupValues[1]}×${m.groupValues[2]} " + m.groupValues[3].replace(Regex("<[^>]*>"), "") }.toList()

    fun count(piece: String) = html.windowed(piece.length).count { it == piece }

    companion object {
        private val START = Regex("<div class=\"sky-docx-p(?=[ \"])")

        fun of(source: PageSource) = source.use { PageText(it.html(0)) }

        fun resource(name: String): ByteArray = PageText::class.java.getResourceAsStream("/text/$name")!!.use { it.readBytes() }

        fun file(name: String, bytes: ByteArray): File = File.createTempFile("prova", name).apply {
            deleteOnExit()
            writeBytes(bytes)
        }
    }
}
