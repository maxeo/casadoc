package net.maxeo.casadoc.view.text

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Html
import java.nio.charset.Charset

/** Prepara una pagina scritta da altri per stare in una cornice: senza script (li ferma la cornice) e coi collegamenti che si aprono fuori. */
internal object WebPage {
    private val CHARSET = Regex("charset\\s*=\\s*[\"']?([\\w-]{2,30})", RegexOption.IGNORE_CASE)
    private val HEAD = Regex("<head(?:\\s[^<>]{0,2000})?>", RegexOption.IGNORE_CASE)
    private val START = Regex("^\\s*(?:<\\?xml[^>]{0,500}>\\s*)?(?:<!doctype[^>]{0,500}>\\s*)?(?:<html[^>]{0,2000}>)?", RegexOption.IGNORE_CASE)
    private val BASE = Regex("<base(?=[\\s>/])", RegexOption.IGNORE_CASE)
    private val INNER_LINK = Regex("<a(?=\\s(?:[^<>]{0,2000}\\s)?href\\s*=\\s*[\"']?#)", RegexOption.IGNORE_CASE)
    // l'altezza della cornice è quella del contenuto: una misura legata alla cornice la farebbe crescere senza fine
    private val SCREEN_HEIGHT = Regex("(?<=[:\\s(,])(\\d{1,4}(?:\\.\\d{1,4})?|\\.\\d{1,4})[dsl]?vh(?=[\\s;)\\}\"'!,])")
    private val OUTSIDE = Regex("<(?:img|link|iframe|source|video|frame)\\s[^<>]{0,2000}?(?:src|href|srcset)\\s*=\\s*[\"']?(?!data:|#|m\\d+[\"'])[^\\s\"'>]", RegexOption.IGNORE_CASE)
    private val HIDDEN = listOf("script", "style", "head", "noscript", "template")

    /** UTF-8 se lo è, altrimenti quello che la pagina dice di sé. */
    fun decode(b: ByteArray): String {
        val file = TextFile(b)
        if (file.charset != TextFile.WINDOWS) return file.whole()
        val said = CHARSET.find(String(b, 0, minOf(b.size, 4096), Charsets.ISO_8859_1))?.groupValues?.get(1)
        return String(b, said?.let { runCatching { Charset.forName(it) }.getOrNull() }?.takeIf { it != Charsets.UTF_8 } ?: TextFile.WINDOWS)
    }

    /** La pagina pronta per la cornice. */
    fun prepare(html: String): String {
        val body = heights(INNER_LINK.replace(BASE.replace(html, "<x-base"), "<a target=\"_self\""))
        val at = (HEAD.find(body.take(100_000)) ?: START.find(body))!!.range.last + 1
        return StringBuilder(body.length + 100).append(body, 0, at).append("<base target=\"_top\">").append(body, at, body.length).toString()
    }

    fun heights(css: String) = SCREEN_HEIGHT.replace(css) { Html.number(it.groupValues[1].toDouble() * 8) + "px" }

    /** Che cosa manca alla pagina senza rete e senza script. */
    fun warnings(html: String): List<String> = buildList {
        val shown = html.take(2_000_000)
        if (shown.contains("<script", true) && lettersIn(shown) < 40)
            add(tr(R.string.text_web_built_by_script, tr(R.string.text_view_source)))
        else if (OUTSIDE.containsMatchIn(shown)) add(tr(R.string.text_web_no_network))
    }

    /** Quante lettere si leggono nella pagina, tolti i tag e quello che non si vede. */
    private fun lettersIn(html: String): Int {
        var n = 0
        var i = 0
        while (i < html.length) {
            if (html[i] != '<') {
                if (!html[i++].isWhitespace()) n++
                continue
            }
            val hidden = HIDDEN.firstOrNull { html.startsWith(it, i + 1, true) && html.getOrNull(i + 1 + it.length)?.isLetter() != true }
            val end = when {
                html.startsWith("<!--", i) -> html.indexOf("-->", i + 4)
                hidden != null -> html.indexOf("</$hidden", i + 1, true)
                else -> html.indexOf('>', i)
            }
            if (end < 0) break
            i = end + 1
        }
        return n
    }

    /** La cornice con la pagina [address]. */
    fun frame(address: String) = "<iframe data-foreign sandbox=\"allow-same-origin allow-top-navigation-by-user-activation\" src=\"$address\"></iframe>"
}
