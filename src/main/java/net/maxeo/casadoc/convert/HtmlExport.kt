package net.maxeo.casadoc.convert

import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.Layout
import net.maxeo.casadoc.view.PageInfo
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.book.Entities
import java.io.File
import java.io.Writer
import java.util.Base64

/** Le parti di un file come le disegna il visore, in una pagina sola che si apre ovunque: stili, immagini e caratteri stanno dentro, script nessuno. */
internal class HtmlExport(private val info: PageInfo, private val css: String, private val resource: (String) -> PageResource?) {
    /** I fondi e i loghi che tornano in ogni pagina si scrivono una volta sola, come variabili. */
    private val shared = LinkedHashMap<String, String?>()

    fun write(file: File, title: String, language: String, part: (Int) -> String) {
        // le parti si scrivono da un lato: le variabili comuni si sanno solo alla fine, ma vanno bene anche in fondo
        file.bufferedWriter().use { out ->
            out.write("<!doctype html>\n<html lang=\"${Html.attribute(language)}\" class=\"${info.layout.name.lowercase()} ${info.style}\">\n<head>\n<meta charset=\"utf-8\">\n")
            out.write("<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; style-src 'unsafe-inline'; img-src data:; font-src data:\">\n")
            out.write("<meta name=\"viewport\" content=\"width=${if (info.width > 0) Html.number(info.width + 16) else "device-width"}\">\n<title>${Html.text(title)}</title>\n<style>\n")
            out.write(css.replace("\uFEFF", ""))
            out.write(OWN)
            out.write("</style>\n</head>\n<body>\n<main id=\"root\">\n")
            for (i in info.parts.indices) {
                val slide = info.layout == Layout.SLIDES
                out.write("<section id=\"part-$i\" class=\"${if (slide) "slide" else "part"}\"")
                if (slide) out.write(" style=\"width:${Html.number(info.width)}px;height:${Html.number(info.height)}px\"")
                out.write(">")
                inline(part(i), out)
                out.write("</section>\n")
            }
            out.write("</main>\n")
            shared.values.filterNotNull().let { if (it.isNotEmpty()) out.write("<style>:root{${it.joinToString("")}}</style>\n") }
            out.write("</body>\n</html>\n")
        }
    }

    private fun inline(html: String, out: Writer) {
        val s = html.replace(" loading=\"lazy\"", "").replace(SLIDE, " href=\"#part-$1\"")
        var at = 0
        for (m in ADDRESS.findAll(s)) {
            val name = name(m.groupValues[3])
            val open = m.groupValues[1]
            // nei caratteri incorporati le variabili non valgono
            val variable = open.isNotEmpty() && s.lastIndexOf("<style", m.range.first) <= s.lastIndexOf("</style", m.range.first)
            out.write(s, at, m.range.first - at)
            // quello che non c'è, o che era solo testo, resta com'è
            out.write((if (variable) variable(name) else data(name)?.let { open + m.groupValues[2] + it + m.groupValues[4] }) ?: m.value)
            at = m.range.last + 1
        }
        out.write(s, at, s.length - at)
    }

    private fun variable(name: String): String? {
        if (name !in shared) shared[name] = data(name)?.let { "--r${shared.size}:url($it);" }
        return shared[name]?.let { "var(${it.substringBefore(':')})" }
    }

    private fun data(name: String): String? = resource(name)?.let { "data:${it.type.substringBefore(';')};base64,${Base64.getEncoder().encodeToString(it.bytes)}" }

    private fun name(written: String): String = Entities.decode(written).let { if ('%' in it) java.net.URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") else it }

    private companion object {
        // un indirizzo da solo in un attributo, o dentro url(…)
        val ADDRESS = Regex("(url\\()?((?<=\\()[\"']?|&quot;|&#39;|[\"'])res/([^\"')<>\\s]+?)((?:&quot;|&#39;|[\"'])\\)?|\\))")
        val SLIDE = Regex(" data-slide=\"(\\d+)\"")

        // quello che nel visore dipende dallo schermo del telefono
        const val OWN = """
html, body { background: #e8eaed; }
.workbook body { background: #fff; }
.slide { box-shadow: 0 1px 6px #0004; }
.slide .notes, .slide .warning, .sky-pptx-picture .media { font-size: 16px; }
"""
    }
}
