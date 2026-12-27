package net.maxeo.casadoc.view.book

/** Un'apertura di elemento: [name] e gli attributi sono in minuscolo e senza prefisso, tranne `epub:type`. */
class Tag(val name: String, val attributes: Map<String, String>, val empty: Boolean, val start: Int, val end: Int) {
    operator fun get(attribute: String): String? = attributes[attribute]
}

/**
 * Legge HTML e XML scritti come capita (i mobi, ma anche tanti epub): non si ferma mai per un errore e il tempo cresce solo con la
 * lunghezza del testo. Chi ascolta decide che cosa farne: qui non c'è nessuna regola su quale elemento sta dentro quale.
 */
object Markup {
    interface Handler {
        fun open(tag: Tag)
        fun close(name: String, start: Int) {}
        fun text(s: String) {}

        /** Il contenuto di uno `<style>`; quello degli script si butta. */
        fun style(css: String) {}
    }

    private const val MAX_ATTRIBUTES = 60

    fun read(s: String, handler: Handler) = Reading(s, handler).run()

    private class Reading(val s: String, val handler: Handler) {
        var at = 0
        // quello che si è già cercato fino in fondo senza trovarlo: senza questo un file apposta costerebbe il quadrato
        val missing = HashSet<String>()

        fun find(what: String, from: Int): Int {
            if (what in missing) return -1
            return s.indexOf(what, from, ignoreCase = what[0] == '<').also { if (it < 0) missing += what }
        }

        fun run() {
            while (at < s.length) {
                val open = s.indexOf('<', at)
                if (open < 0) return text(s.length)
                val next = s.getOrElse(open + 1) { ' ' }
                if (!next.isLetter() && next != '/' && next != '!' && next != '?') {
                    text(open + 1)
                    continue
                }
                text(open)
                when {
                    next.isLetter() -> element(open)
                    next == '/' -> {
                        var end = open + 2
                        while (end < s.length && nameChar(s[end])) end++
                        if (end > open + 2) handler.close(local(s.substring(open + 2, end)), open)
                        at = after(s.indexOf('>', end))
                    }
                    s.startsWith("<!--", open) -> at = find("-->", open + 4).let { if (it < 0) after(s.indexOf('>', open)) else it + 3 }
                    s.startsWith("<![CDATA[", open) -> {
                        val end = find("]]>", open).let { if (it < 0) s.length else it }
                        handler.text(s.substring(open + 9, end))
                        at = minOf(s.length, end + 3)
                    }
                    next == '!' -> {
                        val close = s.indexOf('>', open)
                        val inner = (open until maxOf(open, close)).firstOrNull { s[it] == '[' }
                        at = if (inner != null) after(find("]>", inner).let { if (it < 0) close else it + 1 }) else after(close)
                    }
                    else -> at = after(s.indexOf('>', open))
                }
            }
        }

        fun after(i: Int) = if (i < 0) s.length else i + 1

        fun text(until: Int) {
            if (until > at) handler.text(Entities.decode(s.substring(at, until)))
            at = until
        }

        fun element(open: Int) {
            var i = open + 1
            while (i < s.length && nameChar(s[i])) i++
            val name = local(s.substring(open + 1, i))
            val attributes = LinkedHashMap<String, String>()
            var empty = false
            while (i < s.length && s[i] != '>') {
                val c = s[i]
                if (c == '/' || c.isWhitespace() || c == '=' || c == '"' || c == '\'') {
                    empty = c == '/'
                    i++
                    continue
                }
                // un nuovo elemento cominciato senza chiudere questo
                if (c == '<') break
                empty = false
                val from = i
                while (i < s.length && s[i] != '=' && s[i] != '>' && s[i] != '/' && !s[i].isWhitespace()) i++
                val key = s.substring(from, i).lowercase()
                while (i < s.length && s[i].isWhitespace()) i++
                var value = ""
                if (i < s.length && s[i] == '=') {
                    i++
                    while (i < s.length && s[i].isWhitespace()) i++
                    val quote = s.getOrElse(i) { ' ' }
                    val end = if (quote == '"' || quote == '\'') find(quote.toString(), i + 1) else -1
                    if (end >= 0) {
                        value = s.substring(i + 1, end)
                        i = end + 1
                    } else {
                        val start = i
                        while (i < s.length && s[i] != '>' && !s[i].isWhitespace()) i++
                        value = s.substring(start, i).trim('"', '\'')
                        // <br clear=all/>
                        if (value.endsWith("/") && s.getOrElse(i) { ' ' } == '>' && "://" !in value) {
                            value = value.dropLast(1)
                            empty = true
                        }
                    }
                }
                if (attributes.size < MAX_ATTRIBUTES) attributes.putIfAbsent(if (key == "epub:type") key else local(key), Entities.decode(value))
            }
            at = if (i < s.length && s[i] == '>') i + 1 else i
            handler.open(Tag(name, attributes, empty, open, at))
            if (empty || name != "script" && name != "style") return
            val end = find("</$name", at)
            if (end < 0) return
            if (name == "style") handler.style(s.substring(at, end))
            at = end
        }

        fun nameChar(c: Char) = c.isLetterOrDigit() || c == ':' || c == '-' || c == '_' || c == '.'

        fun local(name: String) = name.lowercase().substringAfter(':')
    }
}

/** I caratteri scritti per nome o per numero: `&egrave;`, `&#8217;`. */
object Entities {
    private const val LATIN = "nbsp iexcl cent pound curren yen brvbar sect uml copy ordf laquo not shy reg macr deg plusmn sup2 sup3 acute micro para middot cedil sup1 ordm raquo frac14 frac12 frac34 iquest " +
        "Agrave Aacute Acirc Atilde Auml Aring AElig Ccedil Egrave Eacute Ecirc Euml Igrave Iacute Icirc Iuml ETH Ntilde Ograve Oacute Ocirc Otilde Ouml times Oslash Ugrave Uacute Ucirc Uuml Yacute THORN szlig " +
        "agrave aacute acirc atilde auml aring aelig ccedil egrave eacute ecirc euml igrave iacute icirc iuml eth ntilde ograve oacute ocirc otilde ouml divide oslash ugrave uacute ucirc uuml yacute thorn yuml"
    private const val OTHERS = "amp=38 lt=60 gt=62 quot=34 apos=39 OElig=338 oelig=339 Scaron=352 scaron=353 Yuml=376 fnof=402 circ=710 tilde=732 ensp=8194 emsp=8195 thinsp=8201 zwnj=8204 zwj=8205 lrm=8206 rlm=8207 " +
        "ndash=8211 mdash=8212 horbar=8213 lsquo=8216 rsquo=8217 sbquo=8218 ldquo=8220 rdquo=8221 bdquo=8222 dagger=8224 Dagger=8225 bull=8226 hellip=8230 permil=8240 prime=8242 Prime=8243 lsaquo=8249 rsaquo=8250 euro=8364 " +
        "trade=8482 larr=8592 uarr=8593 rarr=8594 darr=8595 harr=8596 minus=8722 infin=8734 asymp=8776 ne=8800 le=8804 ge=8805 loz=9674 alpha=945 beta=946 gamma=947 delta=948 epsilon=949 lambda=955 mu=956 pi=960 sigma=963 omega=969 Omega=937 Delta=916 Sigma=931"

    private val byName = HashMap<String, Int>().apply {
        LATIN.split(' ').forEachIndexed { i, n -> put(n, 160 + i) }
        OTHERS.split(' ').forEach { put(it.substringBefore('='), it.substringAfter('=').toInt()) }
    }

    fun decode(s: String): String {
        if ('&' !in s) return s
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            var end = i + 1
            if (c == '&') while (end < s.length && end - i < 12 && (s[end].isLetterOrDigit() || s[end] == '#')) end++
            val code = if (end > i + 1) code(s.substring(i + 1, end)) else null
            if (code == null) {
                out.append(c)
                i++
            } else {
                out.appendCodePoint(code)
                i = if (end < s.length && s[end] == ';') end + 1 else end
            }
        }
        return out.toString()
    }

    private fun code(name: String): Int? {
        if (name[0] != '#') return byName[name]
        val n = (if (name.startsWith("#x", true)) name.drop(2).toIntOrNull(16) else name.drop(1).toIntOrNull()) ?: return null
        return when {
            // i numeri da 128 a 159 sono quasi sempre caratteri di Windows scritti senza convertirli
            n in 128..159 -> String(byteArrayOf(n.toByte()), charset("windows-1252"))[0].code
            n in 0xD800..0xDFFF || n > 0x10FFFF || n < 32 && n != 9 && n != 10 && n != 13 -> 0xFFFD
            else -> n
        }
    }
}
