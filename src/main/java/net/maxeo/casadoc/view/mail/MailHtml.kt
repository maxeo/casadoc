package net.maxeo.casadoc.view.mail

import net.maxeo.casadoc.view.Html

/**
 * Il corpo di un'email scritto come pagina web, preparato per la sua cornice: via gli script e quello che chiama la rete, le immagini
 * `cid:` prese dall'email, i collegamenti solo verso fuori. È una pulizia per vederlo bene: a bloccare script e rete pensano comunque
 * la cornice e la CSP di PageServer.
 */
class MailHtml private constructor(private val source: String, private val image: (String) -> String?) {
    private val out = StringBuilder(source.length + 256)

    /** Se c'erano immagini da scaricare da internet. */
    private var blocked = false
    private var at = 0

    private fun run() {
        while (at < source.length) {
            val open = source.indexOf('<', at)
            if (open < 0) break
            out.append(source, at, open)
            at = open
            val next = source.getOrElse(open + 1) { ' ' }
            when {
                source.startsWith("<!--", open) -> after("-->")
                next == '!' || next == '?' -> after(">")
                next == '/' -> {
                    after(">")
                    val name = source.substring(open + 2, at).takeWhile { it.isLetterOrDigit() || it == ':' || it == '-' }
                    if (name.isNotEmpty() && name.lowercase() !in DROPPED) out.append("</").append(name).append('>')
                }
                next in 'a'..'z' || next in 'A'..'Z' -> tag()
                else -> {
                    out.append("&lt;")
                    at++
                }
            }
        }
        if (at < source.length) out.append(source, at, source.length)
    }

    private fun after(end: String) {
        val i = source.indexOf(end, at)
        at = if (i < 0) source.length else i + end.length
    }

    private fun tag() {
        val start = ++at
        while (at < source.length && source[at] !in SPACE && source[at] != '>' && source[at] != '/') at++
        val name = source.substring(start, at)
        val lower = name.lowercase()
        val attributes = attributes()
        if (lower in RAW) {
            val from = at
            val end = source.indexOf("</$lower", at, ignoreCase = true).let { if (it < 0) source.length else it }
            at = end
            if (lower == "style") out.append("<style>").append(css(source.substring(from, end))).append("</style>")
            after(">")
            return
        }
        if (lower in DROPPED) return
        val open = out.length
        var shown = false
        out.append('<').append(name)
        // le immagini di un punto servono a sapere chi legge: non mancano a nessuno
        val tiny = attributes.any { (key, value) -> (key == "width" || key == "height") && value.trim().removeSuffix("px") in TINY }
        for ((key, value) in attributes) {
            val kept = when {
                key.startsWith("on") || key.startsWith("data-") || key in NEVER -> null
                key in SOURCES -> address(value, tiny)
                key == "href" || key == "xlink:href" -> if (value.trim().startsWith('#') || Html.link(value) != null) value.trim() else null
                key == "style" -> css(value)
                else -> value
            } ?: continue
            if (key == "src") shown = true
            out.append(' ').append(key).append("=\"").append(kept.replace("\"", "&quot;")).append('"')
            // un collegamento dentro l'email resta nella sua cornice
            if (key == "href" && kept.startsWith('#')) out.append(" target=\"_self\"")
        }
        out.append('>')
        // al posto di un'immagine che manca si legge la sua descrizione, senza l'icona di quelle rotte
        if (lower == "img" && !shown) {
            out.setLength(open)
            out.append("<span>").append(attributes.firstOrNull { it.first == "alt" }?.second.orEmpty().replace("<", "&lt;")).append("</span>")
        }
    }

    private fun attributes(): List<Pair<String, String>> {
        val found = ArrayList<Pair<String, String>>()
        while (at < source.length) {
            val c = source[at]
            if (c == '>') {
                at++
                break
            }
            if (c in SPACE || c == '/') {
                at++
                continue
            }
            val start = at++
            while (at < source.length && source[at] !in SPACE && source[at] != '>' && source[at] != '=' && source[at] != '/') at++
            val key = source.substring(start, at).lowercase()
            while (at < source.length && source[at] in SPACE) at++
            var value = ""
            if (at < source.length && source[at] == '=') {
                at++
                while (at < source.length && source[at] in SPACE) at++
                val quote = source.getOrElse(at) { ' ' }
                val from: Int
                if (quote == '"' || quote == '\'') {
                    from = ++at
                    at = source.indexOf(quote, at).let { if (it < 0) source.length else it }
                    value = source.substring(from, at)
                    at = minOf(at + 1, source.length)
                } else {
                    from = at
                    while (at < source.length && source[at] !in SPACE && source[at] != '>') at++
                    value = source.substring(from, at)
                }
            }
            if (key.all { it.isLetterOrDigit() || it == '-' || it == ':' || it == '_' }) found += key to value
        }
        return found
    }

    /** L'indirizzo di un'immagine: resta se è nell'email, sparisce se è altrove. */
    private fun address(value: String, tiny: Boolean = false): String? {
        val v = value.trim()
        return when {
            v.startsWith("cid:", ignoreCase = true) -> image(contentId(v.substring(4)))
            v.startsWith("data:image/", ignoreCase = true) -> v
            else -> {
                if (!tiny && (v.startsWith("http", ignoreCase = true) || v.startsWith("//"))) blocked = true
                null
            }
        }
    }

    private fun css(text: String): String {
        if (!text.contains("url(", ignoreCase = true)) return text
        val css = StringBuilder()
        var i = 0
        while (true) {
            val open = text.indexOf("url(", i, ignoreCase = true)
            val close = if (open < 0) -1 else text.indexOf(')', open)
            if (close < 0) break
            css.append(text, i, open)
            val value = text.substring(open + 4, close).replace("&quot;", "\"").replace("&#39;", "'").trim().trim('"', '\'')
            // le lettere della pagina arrivano spesso da internet, ma senza si legge lo stesso
            css.append("url(").append(address(value, tiny = text.lastIndexOf("@font-face", open).let { it >= 0 && '}' !in text.substring(it, open) }).orEmpty()).append(')')
            i = close + 1
        }
        return css.append(text, i, text.length).toString()
    }

    class Clean(val html: String, val blocked: Boolean)

    companion object {
        private const val SPACE = " \t\r\n\u000c"
        private val RAW = setOf("script", "style", "title", "iframe", "object", "noembed", "noframes", "xmp")
        private val DROPPED = setOf("base", "meta", "link", "embed", "frame", "frameset", "applet", "script", "style", "title", "iframe", "object", "noembed", "noframes", "xmp")
        private val NEVER = setOf("target", "srcset", "action", "formaction", "ping", "srcdoc", "autofocus")
        private val SOURCES = setOf("src", "background", "poster", "lowsrc", "dynsrc")
        private val TINY = setOf("0", "1", "2")
        private val CHARSET = Regex("<meta[^>]{0,200}charset\\s*=\\s*[\"']?([\\w:.-]+)", RegexOption.IGNORE_CASE)

        /** Prepara la pagina; [image] dà il nome con cui chiedere un'immagine dell'email, o null se non c'è. */
        fun clean(html: String, image: (String) -> String?): Clean = MailHtml(html, image).run {
            run()
            Clean(out.toString(), blocked)
        }

        /** La codifica scritta nella pagina. */
        fun charset(bytes: ByteArray) = CHARSET.find(String(bytes, 0, minOf(bytes.size, 4096), Charsets.ISO_8859_1))?.let { MailCharsets.find(it.groupValues[1]) }

        /** Gli identificativi delle parti che la pagina richiama con `cid:`. */
        fun contentIds(html: String): Set<String> {
            val found = HashSet<String>()
            var i = html.indexOf("cid:", ignoreCase = true)
            while (i >= 0) {
                val from = i + 4
                var end = from
                while (end < html.length && end - from < 1000 && html[end] !in "\"'<>)" && html[end] !in SPACE) end++
                found += contentId(html.substring(from, end).substringBefore("&quot;"))
                i = html.indexOf("cid:", end, ignoreCase = true)
            }
            return found
        }

        private fun contentId(s: String): String = String(MimeHeaders.percent(s.trim().replace("&amp;", "&")), Charsets.UTF_8)
    }
}
