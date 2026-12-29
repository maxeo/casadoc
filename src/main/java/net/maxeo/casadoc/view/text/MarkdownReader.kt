package net.maxeo.casadoc.view.text

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.PageSource

/** Un file Markdown impaginato. Oltre il tetto non si impagina tutto insieme: ogni pezzo quando la pagina lo chiede. */
internal object MarkdownReader {
    private const val MAX_CHARACTERS = 3_000_000

    fun open(file: TextFile): PageSource {
        if (file.size <= MAX_CHARACTERS) {
            val parts = MarkdownHtml(file.whole()).parts()
            return HtmlSource(parts.size) { parts[it] }
        }
        val long = MarkdownPieces(file)
        // in memoria resta solo l'ultimo chiesto
        var last = -1
        var html = ""
        return HtmlSource(long.count, listOf(tr(R.string.text_markdown_parts))) {
            if (it != last) {
                html = long.html(it)
                last = it
            }
            html
        }
    }
}

/**
 * Un Markdown diviso in pezzi di circa [CHUNK] caratteri, che cominciano dopo una riga vuota fuori dai blocchi di codice. Una sola passata
 * segna dove sono e raccoglie i riferimenti `[nome]: indirizzo` di tutto il file. Un pezzo che non si è potuto tagliare e supera [PLAIN]
 * si mostra come testo semplice, una parte di [TextFile] alla volta.
 */
private class MarkdownPieces(private val file: TextFile) {
    /** Dalla riga [line] della parte [part] del file (compresa) alla riga [endLine] di [endPart] (esclusa). */
    private class Piece(val part: Int, val line: Int, val endPart: Int, val endLine: Int, val plain: Boolean = false)

    private val pieces = ArrayList<Piece>()
    private val references = HashMap<String, String>()

    val count get() = pieces.size

    init {
        var part = 0
        var line = 0
        var length = 0L
        var fence = ""
        var comment = false
        var blank = false
        fun close(endPart: Int, endLine: Int) {
            if (length <= PLAIN) pieces += Piece(part, line, endPart, endLine)
            else for (p in part..endPart) {
                val from = if (p == part) line else 0
                val to = if (p == endPart) endLine else Int.MAX_VALUE
                if (to > from) pieces += Piece(p, from, p, to, true)
            }
            part = endPart
            line = endLine
            length = 0
        }
        // riga per riga senza copiarle: su decine di MB si sente
        for (p in 0 until file.parts) {
            val text = file.text(p)
            var from = 0
            var n = 0
            while (from <= text.length) {
                val to = text.indexOf('\n', from).let { if (it < 0) text.length else it }
                // il seguito di una riga lunghissima, spezzata fra due parti
                if (n == 0 && file.startsInside(p)) length += to - from
                else {
                    var first = from
                    while (first < to && text[first].isWhitespace()) first++
                    val empty = first == to
                    // un commento mai chiuso non deve impedire di tagliare
                    if (length >= 2 * CHUNK) comment = false
                    if (length >= CHUNK && fence.isEmpty() && !comment && (blank && !empty && first == from || length >= 2 * CHUNK && '|' !in text.substring(from, to))) close(p, n)
                    length += to - from + 1
                    blank = empty
                    val start = if (empty) ' ' else text[first]
                    when {
                        comment -> comment = "-->" !in text.substring(from, to)
                        fence.isNotEmpty() -> if (start == fence[0]) text.substring(first, to).trimEnd().let { if (it.startsWith(fence) && it.all { c -> c == fence[0] }) fence = "" }
                        first - from >= 4 -> {}
                        start == '`' || start == '~' -> {
                            val t = text.substring(first, to)
                            val mark = t.takeWhile { it == start }
                            if (mark.length >= 3 && (start == '~' || '`' !in t.substring(mark.length))) fence = mark
                        }
                        start == '<' -> comment = text.startsWith("<!--", first) && "-->" !in text.substring(first, to)
                        start == '[' && to - from < 3000 && references.size < MAX_REFERENCES ->
                            MarkdownHtml.REFERENCE.find(text.substring(from, to))?.let { references.putIfAbsent(it.groupValues[1].lowercase(), it.groupValues[2]) }
                    }
                }
                from = to + 1
                n++
            }
        }
        close(file.parts - 1, Int.MAX_VALUE)
    }

    fun html(index: Int): String {
        val piece = pieces[index]
        val text = StringBuilder()
        for (p in piece.part..piece.endPart) {
            if (p == piece.endPart && piece.endLine == 0) break
            val lines = file.text(p).split('\n')
            val goesOn = p + 1 < file.parts && file.startsInside(p + 1)
            for (i in (if (p == piece.part) piece.line else 0) until (if (p == piece.endPart) minOf(piece.endLine, lines.size) else lines.size)) {
                text.append(lines[i])
                if (i < lines.size - 1 || !goesOn) text.append('\n')
            }
        }
        // data-long: la pagina ne disegna solo l'inizio per cercare e stampare (text.js)
        if (!piece.plain) return MarkdownHtml(text.toString(), references, index == 0).html().replace("<article class=\"markdown\">", "<article class=\"markdown\" data-long>")
        val rows = CodeLines(0, piece.line == 0 && file.startsInside(piece.part))
        val whole = text.toString().removeSuffix("\n")
        rows.put(whole, 0, whole.length, null)
        return "<article class=\"markdown\" data-long><div class=\"box\">${rows.html()}</div></article>"
    }

    private companion object {
        const val CHUNK = 500_000
        const val PLAIN = 8_000_000
        const val MAX_REFERENCES = 50_000
    }
}

/**
 * Markdown come lo si scrive nei file (tabelle, elenchi uno dentro l'altro, caselle, blocchi di codice), in HTML. Quello del formato
 * casadoc (format/Markdown.kt) è più piccolo e serve anche a scrivere: sono due cose diverse.
 */
internal class MarkdownHtml(
    text: String,
    /** I riferimenti di tutto il file, quando questo è solo un pezzo. */
    known: Map<String, String> = emptyMap(),
    /** Solo in testa al file ci possono essere le proprietà. */
    private val first: Boolean = true,
) {
    private val references = HashMap<String, String>()
    private val lines = TextFile.newlines(text).split('\n')
    private val inline: MarkdownInline
    private val names = HashMap<String, Int>()

    init {
        references.putAll(known)
        for (l in lines) if (l.length < 3000 && l.trimStart().startsWith('[')) REFERENCE.find(l)?.let { references.putIfAbsent(it.groupValues[1].lowercase(), it.groupValues[2]) }
        inline = MarkdownInline(references)
    }

    fun html() = parts().joinToString("")

    /** La pagina, divisa in parti di circa 200 KB. */
    fun parts(): List<String> {
        val out = ArrayList<String>()
        val part = StringBuilder()
        fun close() {
            out += "<article class=\"markdown\">$part</article>"
            part.setLength(0)
        }
        blocks(front(), 0) {
            part.append(it)
            if (part.length > 200_000) close()
        }
        if (part.isNotEmpty() || out.isEmpty()) close()
        return out
    }

    // le proprietà scritte in testa fra due righe di trattini
    private fun front(): List<String> {
        if (!first || lines.first().trimEnd() != "---") return lines
        val end = (1 until minOf(lines.size, 200)).firstOrNull { lines[it].trimEnd() == "---" } ?: return lines
        return listOf("```yaml") + lines.subList(1, end) + "```" + lines.subList(end + 1, lines.size)
    }

    private fun blocks(lines: List<String>, depth: Int, out: (String) -> Unit) {
        var i = 0
        var comments = true
        while (i < lines.size) {
            val line = lines[i]
            val t = line.trimStart()
            val indent = indent(line)
            if (t.isEmpty() || t[0] == '[' && line.length < 3000 && REFERENCE.containsMatchIn(line)) {
                i++
                continue
            }
            if (indent >= 4) {
                val from = i
                while (i < lines.size && (lines[i].isBlank() || indent(lines[i]) >= 4)) i++
                out(code(lines.subList(from, i).map { drop(it, 4) }.dropLastWhile { it.isBlank() }, null))
                continue
            }
            val fence = fence(t)
            if (fence > 0) {
                val from = ++i
                while (i < lines.size && !(lines[i].trimStart().startsWith(t.substring(0, fence)) && lines[i].trim().all { it == t[0] })) i++
                out(code(lines.subList(from, i).map { drop(it, indent) }, t.substring(fence).trim().takeWhile { !it.isWhitespace() && it != '{' && it != ',' }))
                i++
                continue
            }
            val level = t.takeWhile { it == '#' }.length
            if (level in 1..6 && (t.length == level || t[level].isWhitespace())) {
                out(heading(level, t.substring(level).trim().trimEnd('#').trimEnd()))
                i++
                continue
            }
            if (isRule(t)) {
                out("<hr>")
                i++
                continue
            }
            if (comments && t.startsWith("<!--")) {
                val end = (i until lines.size).firstOrNull { "-->" in lines[it] }
                if (end != null) {
                    val rest = lines[end].substringAfter("-->")
                    if (rest.isNotBlank()) out("<p>${inline.html(rest.trim())}</p>")
                    i = end + 1
                    continue
                }
                comments = false
            }
            if (t[0] == '>' && depth < MAX_DEPTH) {
                val inside = ArrayList<String>()
                while (i < lines.size && lines[i].isNotBlank() && (lines[i].trimStart().startsWith('>') || !startsBlock(lines[i]))) inside += lines[i++].trimStart().let { if (it.startsWith('>')) it.substring(1).removePrefix(" ") else it }
                out("<blockquote>")
                blocks(inside, depth + 1, out)
                out("</blockquote>")
                continue
            }
            if (marker(line) > 0 && depth < MAX_DEPTH) {
                i = list(lines, i, depth, out)
                continue
            }
            if ('|' in line && i + 1 < lines.size && isDelimiter(lines[i + 1])) {
                i = table(lines, i, out)
                continue
            }
            val from = i++
            var setext = 0
            while (i < lines.size && lines[i].isNotBlank()) {
                val next = lines[i].trim()
                if (indent(lines[i]) < 4 && (next.all { it == '=' } || next.all { it == '-' })) {
                    setext = if (next[0] == '=') 1 else 2
                    break
                }
                if (startsBlock(lines[i]) || '|' in lines[i] && i + 1 < lines.size && isDelimiter(lines[i + 1])) break
                i++
            }
            val text = lines.subList(from, i).joinToString("\n") { it.trimStart() }.trimEnd()
            if (setext > 0) {
                out(heading(setext, text))
                i++
            } else out("<p>${inline.html(text)}</p>")
        }
    }

    private fun list(lines: List<String>, at: Int, depth: Int, out: (String) -> Unit): Int {
        val first = lines[at].trimStart()
        val ordered = first[0].isDigit()
        out(if (ordered) "<ol start=\"${first.takeWhile { it.isDigit() }.toInt()}\">" else "<ul>")
        var i = at
        while (i < lines.size) {
            val line = lines[i]
            val width = marker(line)
            if (width == 0 || line.trimStart()[0].isDigit() != ordered || isRule(line.trimStart()) || indent(line) > indent(lines[at]) + 3) break
            val item = arrayListOf(drop(line, width))
            i++
            while (i < lines.size) {
                val next = lines[i]
                if (next.isBlank()) {
                    // dopo una riga vuota la voce continua solo se rientra
                    val after = (i + 1 until minOf(lines.size, i + 20)).firstOrNull { lines[it].isNotBlank() }
                    if (after == null || indent(lines[after]) < minOf(width, indent(line) + 2)) break
                    item += ""
                } else if (indent(next) >= minOf(width, indent(line) + 2)) item += drop(next, width)
                else if (startsBlock(next) || item.last().isEmpty()) break
                else item += next.trimStart()
                i++
            }
            val box = BOX.find(item[0])
            if (box != null) {
                item[0] = item[0].substring(box.value.length)
                out("<li class=\"task\"><input type=\"checkbox\" disabled${if (box.groupValues[1] == " ") "" else " checked"}>")
            } else out("<li>")
            blocks(item, depth + 1, out)
            out("</li>")
            // una riga vuota fra due voci
            val after = (i until minOf(lines.size, i + 20)).firstOrNull { lines[it].isNotBlank() } ?: break
            if (marker(lines[after]) > 0) i = after
        }
        out(if (ordered) "</ol>" else "</ul>")
        return i
    }

    private fun table(lines: List<String>, at: Int, out: (String) -> Unit): Int {
        val sides = cells(lines[at + 1]).map { if (it.startsWith(':') && it.endsWith(':')) "center" else if (it.endsWith(':')) "right" else "" }
        val html = StringBuilder("<div class=\"wide\"><table>")
        fun row(line: String, tag: String) {
            html.append("<tr>")
            for ((n, c) in cells(line).take(200).withIndex()) {
                html.append('<').append(tag)
                sides.getOrNull(n)?.takeIf { it.isNotEmpty() }?.let { html.append(" align=\"").append(it).append('"') }
                html.append('>').append(inline.html(c)).append("</").append(tag).append('>')
            }
            html.append("</tr>")
        }
        row(lines[at], "th")
        var i = at + 2
        while (i < lines.size && '|' in lines[i]) row(lines[i++], "td")
        out(html.append("</table></div>").toString())
        return i
    }

    // le celle fra le barre, tranne quelle scritte \| o dentro il codice
    private fun cells(line: String): List<String> {
        val s = line.trim().removePrefix("|")
        val out = ArrayList<String>()
        val cell = StringBuilder()
        var code = false
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && s.getOrNull(i + 1) == '|') {
                cell.append('|')
                i++
            } else if (c == '|' && !code) {
                out += cell.trim().toString()
                cell.setLength(0)
            } else {
                if (c == '`') code = !code && s.indexOf('`', i + 1) > 0
                cell.append(c)
            }
            i++
        }
        if (cell.isNotBlank()) out += cell.trim().toString()
        return out
    }

    private fun heading(level: Int, text: String): String {
        val name = text.lowercase().filter { it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_' }.replace(' ', '-').take(200)
        val n = names.merge(name, 1, Int::plus)!!
        return "<h$level id=\"md-${Html.attribute(name)}${if (n > 1) "-${n - 1}" else ""}\">${inline.html(text)}</h$level>"
    }

    private fun code(lines: List<String>, language: String?): String {
        val text = lines.joinToString("\n")
        return "<div class=\"box\">" + CodeLines(0).also { Painter(it).paint(text, language?.let(Languages::named)) }.html() + "</div>"
    }

    // ---------------------------------------------------------------- le forme di una riga

    private fun indent(line: String): Int {
        var n = 0
        for (c in line) n += if (c == ' ') 1 else if (c == '\t') 4 - n % 4 else break
        return n
    }

    /** La riga senza i primi [columns] spazi (o il segno dell'elenco che li occupa). */
    private fun drop(line: String, columns: Int): String {
        var n = 0
        var i = 0
        while (i < line.length && n < columns) {
            if (line[i] == '\t') {
                val next = n + 4 - n % 4
                if (next > columns) return " ".repeat(next - columns) + line.substring(i + 1)
                n = next
            } else if (columns == 4 && line[i] != ' ') break
            else n++
            i++
        }
        return line.substring(i)
    }

    /** Quante colonne occupa il segno di un elenco («- », «12. ») col suo rientro; zero se la riga non ne comincia uno. */
    private fun marker(line: String): Int {
        val from = indent(line)
        val t = line.trimStart()
        val n = if (t.isEmpty()) 0 else if (t[0] in "-*+") 1 else t.take(10).takeWhile { it in '0'..'9' }.length.let { if (it in 1..9 && t.getOrNull(it) in setOf('.', ')')) it + 1 else 0 }
        if (n == 0) return 0
        if (t.length == n) return from + n + 1
        if (!t[n].isWhitespace()) return 0
        val gap = t.drop(n).take(5).takeWhile { it == ' ' }.length
        return from + n + if (gap in 1..4) gap else 1
    }

    private fun fence(t: String): Int {
        if (t[0] != '`' && t[0] != '~') return 0
        val n = t.takeWhile { it == t[0] }.length
        return if (n >= 3 && (t[0] == '~' || '`' !in t.substring(n))) n else 0
    }

    private fun isRule(t: String) = t[0] in "-*_" && t.length < 500 && t.all { it == t[0] || it.isWhitespace() } && t.count { it == t[0] } >= 3

    private fun isDelimiter(line: String) = line.length < 3000 && '-' in line && '|' in line && line.all { it in " \t|:-" }

    private fun startsBlock(line: String): Boolean {
        val t = line.trimStart()
        if (t.isEmpty() || indent(line) >= 4) return false
        return t[0] == '>' || fence(t) > 0 || isRule(t) || t[0] == '#' && t.trimStart('#').let { it.isEmpty() || it[0].isWhitespace() } || marker(line).let { it > 0 && t.length > it - indent(line) - 1 }
    }

    companion object {
        private const val MAX_DEPTH = 12
        val REFERENCE = Regex("^ {0,3}\\[([^\\]]{1,200})\\]:\\s*<?([^\\s>]{1,2000})")
        private val BOX = Regex("^\\[([ xX])\\]\\s+")
    }
}
