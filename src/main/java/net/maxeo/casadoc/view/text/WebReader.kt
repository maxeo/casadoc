package net.maxeo.casadoc.view.text

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.readBytes
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.PageSource
import java.io.File

/** Pagine web salvate, senza script e senza rete. */
object WebReader {
    private const val MAX_BYTES = 20_000_000L

    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource {
        if (FileTypes.extensionOf(name).let { it == "mht" || it == "mhtml" }) return archive(Mhtml(file))
        if (file.size > MAX_BYTES) return TextSource(TextFile(file), Languages.MARKUP, warnings = listOf(tr(R.string.text_web_too_large)))
        val html = WebPage.decode(file.readBytes())
        return Source(html, WebPage.warnings(html)) { if (it == "page.html") page(html) else null }
    }

    private fun page(html: String) = PageResource("text/html", WebPage.prepare(html).toByteArray())

    private class Source(html: String, warnings: List<String>, private val resources: (String) -> PageResource?) : TextSource(
        TextFile(html.toByteArray()), Languages.MARKUP, warnings = warnings,
        head = Switches.bar(Switches.views("page" to tr(R.string.text_view_page), "text" to tr(R.string.text_view_source)), Switches.WRAP) + "<div class=\"head foreign\">" + WebPage.frame("res/page.html") + "</div>",
    ) {
        override fun resource(name: String) = resources(name)
    }

    // ---------------------------------------------------------------- mhtml

    private fun archive(web: Mhtml): PageSource {
        val html = web.text(web.page)
        val inside = page(web, html)
        return Source(html, WebPage.warnings(inside)) { name ->
            if (name == "page.html") page(inside)
            else name.removePrefix("m").toIntOrNull()?.let(web::part)?.let { p ->
                val type = p.type.takeIf(TYPE::matches) ?: "application/octet-stream"
                if (type == "text/css") PageResource(type, WebPage.heights(styles(web, p, web.text(p))).toByteArray())
                else PageResource(type, web.bytes(p))
            }
        }
    }

    private val TYPE = Regex("(?:image|font|text|audio|video|application)/[\\w.+-]{1,80}")
    private val ADDRESS = Regex("(\\s(?:src|href|background|poster)\\s*=\\s*)(?:\"([^\"]{1,4000})\"|'([^']{1,4000})')", RegexOption.IGNORE_CASE)
    private val SRCSET = Regex("\\ssrcset(?=\\s*=)", RegexOption.IGNORE_CASE)
    private val URL = Regex("url\\(\\s*(?:\"([^\"]{1,4000})\"|'([^']{1,4000})'|&quot;(.{1,4000}?)&quot;|([^\"'()\\s]{1,4000}))\\s*\\)", RegexOption.IGNORE_CASE)
    private val IMPORT = Regex("(@import\\s+)(?:\"([^\"]{1,4000})\"|'([^']{1,4000})')", RegexOption.IGNORE_CASE)

    // gli indirizzi dei pezzi che stanno nell'archivio diventano quelli delle risorse: m0, m1…
    private fun page(web: Mhtml, html: String): String {
        val linked = ADDRESS.replace(SRCSET.replace(html, " data-srcset")) { m ->
            web.find((m.groupValues[2] + m.groupValues[3]).replace("&amp;", "&"), web.page)?.let { "${m.groupValues[1]}\"m$it\"" } ?: m.value
        }
        return styles(web, web.page, linked)
    }

    private fun styles(web: Mhtml, from: Mhtml.Part, css: String): String {
        val urls = URL.replace(css) { m -> web.find(m.groupValues.drop(1).joinToString("").replace("&amp;", "&"), from)?.let { "url(m$it)" } ?: m.value }
        return IMPORT.replace(urls) { m -> web.find(m.groupValues[2] + m.groupValues[3], from)?.let { "${m.groupValues[1]}url(m$it)" } ?: m.value }
    }
}
