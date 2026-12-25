package net.maxeo.casadoc.view.text

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Html

/**
 * I segni dentro una riga di Markdown: enfasi, codice, collegamenti, immagini (solo il testo alternativo) e i pochi tag HTML innocui.
 * [references] sono gli indirizzi scritti a parte (`[nome]: indirizzo`).
 */
internal class MarkdownInline(private val references: Map<String, String>) {
    // un testo fatto apposta di segni che non si chiudono non deve costare il quadrato della sua lunghezza
    private var budget = 40_000_000

    fun html(s: String): String = StringBuilder().also { write(s, 0, s.length, 0, it) }.toString()

    private fun write(s: String, from: Int, to: Int, depth: Int, out: StringBuilder) {
        var i = from
        var plain = from
        fun flush() {
            if (i > plain) out.append(Html.text(s.substring(plain, i)))
        }
        while (i < to) {
            val c = s[i]
            if (c !in SIGNS) {
                i++
                continue
            }
            val piece: Pair<String, Int>? = if (depth > MAX_DEPTH) null else when (c) {
                '\\' -> s.getOrNull(i + 1)?.takeIf { i + 1 < to }?.let { if (it == '\n') "<br>" to i + 2 else if (it in ESCAPABLE) Html.text(it.toString()) to i + 2 else null }
                '`' -> code(s, i, to)
                '!' -> if (s.getOrNull(i + 1) == '[') link(s, i + 1, to)?.let { "<span class=\"alt\">${Html.text(it.label.ifBlank { tr(R.string.text_image) })}</span>" to it.end } else null
                '[' -> link(s, i, to)?.let { l ->
                    val label = StringBuilder().also { write(l.label, 0, l.label.length, depth + 1, it) }
                    val address = if (l.address.startsWith("#")) "#md-" + Html.attribute(l.address.drop(1).lowercase()) else Html.link(l.address)
                    (if (address == null) label.toString() else "<a href=\"$address\">$label</a>") to l.end
                }
                '<' -> tag(s, i, to)
                '&' -> ENTITY.find(s.substring(i, minOf(to, i + 34)))?.let { it.value to i + it.value.length }
                'h' -> if ((i == from || !s[i - 1].isLetterOrDigit()) && (s.startsWith("http://", i) || s.startsWith("https://", i))) address(s, i, to) else null
                ' ' -> if (s.startsWith("  ", i)) s.indexOf('\n', i).takeIf { it in i until minOf(to, i + 20) && s.substring(i, it).isBlank() }?.let { "<br>" to it + 1 } else null
                else -> emphasis(s, i, from, to, depth)
            }
            if (piece == null) {
                // un segno ripetuto che non apre niente si salta tutto insieme
                do i++ while (i < to && s[i] == c && c in "*_~`")
                continue
            }
            flush()
            out.append(piece.first)
            i = piece.second
            plain = i
        }
        flush()
    }

    private fun search(from: Int, to: Int, longest: Int, found: (Int) -> Boolean): Int {
        val end = minOf(to, from + longest)
        var i = from
        while (i < end && budget > 0) {
            budget--
            if (found(i)) return i
            i++
        }
        return -1
    }

    private fun run(s: String, at: Int, to: Int): Int {
        var n = 1
        while (at + n < to && s[at + n] == s[at]) n++
        return n
    }

    private fun code(s: String, at: Int, to: Int): Pair<String, Int>? {
        val n = run(s, at, to)
        val end = search(at + n, to, 5000) { s[it] == '`' && s[it - 1] != '`' && run(s, it, to) == n }
        if (end < 0) return null
        val inside = s.substring(at + n, end).replace('\n', ' ').let { if (it.length > 2 && it.startsWith(' ') && it.endsWith(' ')) it.substring(1, it.length - 1) else it }
        return "<code>${Html.text(inside)}</code>" to end + n
    }

    private fun emphasis(s: String, at: Int, from: Int, to: Int, depth: Int): Pair<String, Int>? {
        val c = s[at]
        val n = minOf(run(s, at, to), if (c == '~') 2 else 3)
        if (c == '~' && n < 2 || s.getOrNull(at + n)?.isWhitespace() != false) return null
        if (c == '_' && at > from && s[at - 1].isLetterOrDigit()) return null
        val end = search(at + n + 1, to, 3000) {
            s[it] == c && !s[it - 1].isWhitespace() && s[it - 1] != c && s[it - 1] != '\\' && run(s, it, to).let { r -> r == n || r > n && n > 1 } &&
                (c != '_' || it + n >= to || !s[it + n].isLetterOrDigit())
        }
        if (end < 0) return null
        val inside = StringBuilder().also { write(s, at + n, end, depth + 1, it) }
        val html = when {
            c == '~' -> "<del>$inside</del>"
            n == 1 -> "<em>$inside</em>"
            n == 2 -> "<strong>$inside</strong>"
            else -> "<strong><em>$inside</em></strong>"
        }
        return html to end + n
    }

    private class Link(val label: String, val address: String, val end: Int)

    // [testo](indirizzo "titolo"), [testo][nome], [nome]
    private fun link(s: String, at: Int, to: Int): Link? {
        var open = 0
        val close = search(at, to, 2000) {
            if (s[it] == '[' && s[it - if (it > 0) 1 else 0] != '\\') open++
            if (s[it] == ']' && s[it - 1] != '\\') open--
            open == 0
        }
        if (close < 0) return null
        val label = s.substring(at + 1, close)
        when (s.getOrNull(close + 1)?.takeIf { close + 1 < to }) {
            '(' -> {
                open = 0
                val end = search(close + 1, to, 4000) {
                    if (s[it] == '(') open++
                    if (s[it] == ')') open--
                    open == 0
                }
                if (end < 0) return null
                val address = s.substring(close + 2, end).trim().let { if (it.startsWith('<')) it.substring(1).substringBefore('>') else it.takeWhile { x -> !x.isWhitespace() } }
                return Link(label, address, end + 1)
            }
            '[' -> {
                val end = search(close + 2, to, 200) { s[it] == ']' }
                if (end > 0) references[s.substring(close + 2, end).ifEmpty { label }.lowercase()]?.let { return Link(label, it, end + 1) }
            }
            else -> Unit
        }
        return references[label.lowercase()]?.let { Link(label, it, close + 1) }
    }

    private fun address(s: String, at: Int, to: Int): Pair<String, Int>? {
        var end = at
        while (end < to && !s[end].isWhitespace() && s[end] !in "<>\"") end++
        while (end > at && s[end - 1] in ".,;:!?'*_" || s[end - 1] == ')' && s.indexOf('(', at).let { it < 0 || it >= end }) end--
        val a = s.substring(at, end)
        return if (a.length < 11) null else Html.link(a)?.let { "<a href=\"$it\">${Html.text(a)}</a>" to end }
    }

    // <https://…>, un commento, un tag innocuo; gli altri tag conosciuti si tolgono e il resto è testo
    private fun tag(s: String, at: Int, to: Int): Pair<String, Int>? {
        if (s.startsWith("<!--", at)) {
            val end = search(at + 4, to, 5000) { s.startsWith("-->", it) }
            return if (end < 0) null else "" to end + 3
        }
        val end = search(at + 1, to, 2000) { s[it] == '>' }
        if (end < 0) return null
        val inside = s.substring(at + 1, end)
        if (inside.none { it.isWhitespace() }) Html.link(if ('@' in inside && ':' !in inside && '/' !in inside) "mailto:$inside" else inside)?.let { return "<a href=\"$it\">${Html.text(inside)}</a>" to end + 1 }
        val name = inside.trimStart('/').takeWhile { it.isLetterOrDigit() }.lowercase()
        return when (name) {
            "br", "hr" -> "<$name>" to end + 1
            in PLAIN -> (if (inside.startsWith('/')) "</$name>" else "<$name>") to end + 1
            "img" -> (ALT.find(inside)?.let { "<span class=\"alt\">${Html.text(it.groupValues[1])}</span>" } ?: "") to end + 1
            in DROPPED -> " " to end + 1
            else -> null
        }
    }

    private companion object {
        const val MAX_DEPTH = 12
        const val SIGNS = "\\`![<&h *_~"
        const val ESCAPABLE = "\\`*_{}[]()#+-.!|<>~\"'$%&,/:;=?@^"
        val ENTITY = Regex("^&(?:[a-zA-Z][a-zA-Z0-9]{1,30}|#\\d{1,7}|#[xX][0-9a-fA-F]{1,6});")
        val ALT = Regex("\\balt\\s*=\\s*[\"']([^\"']{1,300})")
        val PLAIN = setOf("b", "strong", "i", "em", "u", "s", "del", "code", "kbd", "sub", "sup", "small")
        val DROPPED = setOf("p", "div", "span", "center", "a", "picture", "source", "details", "summary", "font", "table", "thead", "tbody", "tr", "td", "th", "h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol", "li", "video", "figure", "figcaption", "blockquote", "pre", "section")
    }
}
