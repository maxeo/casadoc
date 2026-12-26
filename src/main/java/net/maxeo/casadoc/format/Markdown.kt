package net.maxeo.casadoc.format

/**
 * Il testo di un casadoc: il sottoinsieme chiuso di Markdown della specifica (§5). Tutto quello che non si
 * riconosce, HTML compreso, resta testo. Le righe si leggono a mano, senza
 * espressioni regolari: un testo costruito apposta non può far perdere minuti.
 */
object Markdown {
    sealed interface Block {
        /** Quante citazioni ci sono attorno. */
        val quote: Int

        data class Heading(val level: Int, val text: String, override val quote: Int) : Block
        data class Paragraph(val text: String, override val quote: Int) : Block
        data class Rule(override val quote: Int) : Block
        data class Bullet(val text: String, override val quote: Int) : Block
        data class Numbered(val number: Long, val text: String, override val quote: Int) : Block

        /** [index]: il numero della casella, da 0 nell'ordine delle righe. */
        data class Checkbox(val index: Int, val done: Boolean, val text: String, override val quote: Int) : Block
    }

    private class Line(val text: String, val number: Int)

    private const val MAX_QUOTE = 4

    fun parse(text: String): List<Block> {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n').mapIndexed { i, t -> Line(t, i) }
        val numbers = HashMap<Int, Int>()
        for (l in lines) if (checkboxMark(l.text) >= 0) numbers[l.number] = numbers.size
        return ArrayList<Block>().also { blocks(lines, numbers, 0, it) }
    }

    private fun blocks(lines: List<Line>, numbers: Map<Int, Int>, quote: Int, out: MutableList<Block>) {
        var i = 0
        while (i < lines.size) {
            val line = lines[i].text
            if (line.isBlank()) {
                i++
                continue
            }
            val h = heading(line)
            if (h != null) {
                out += Block.Heading(h.first, h.second, quote)
                i++
                continue
            }
            if (isRule(line)) {
                out += Block.Rule(quote)
                i++
                continue
            }
            if (quoted(line) != null) {
                val inside = ArrayList<Line>()
                // continua sulle righe con > e su quelle di seguito senza (come nei client di posta)
                while (i < lines.size && lines[i].text.isNotBlank()) {
                    val t = lines[i].text
                    val q = quoted(t)
                    if (q == null && startsBlock(t)) break
                    inside += Line(q ?: t, lines[i].number)
                    i++
                }
                if (quote < MAX_QUOTE) blocks(inside, numbers, quote + 1, out)
                else out += Block.Paragraph(inside.joinToString(" ") { it.text }, quote)
                continue
            }
            if (bullet(line) != null || numbered(line) != null) {
                i = list(lines, i, numbers, quote, out)
                continue
            }
            val paragraph = StringBuilder(line.trim())
            i++
            while (i < lines.size && lines[i].text.isNotBlank() && !startsBlock(lines[i].text)) paragraph.append(' ').append(lines[i++].text.trim())
            out += Block.Paragraph(paragraph.toString(), quote)
        }
    }

    // un elenco che comincia alla riga from; dà la riga dopo l'elenco
    private fun list(lines: List<Line>, from: Int, numbers: Map<Int, Int>, quote: Int, out: MutableList<Block>): Int {
        var i = from
        val ordered = bullet(lines[i].text) == null
        var number = if (ordered) numbered(lines[i].text)!!.first else 0
        var make: ((String) -> Block)? = null
        val text = StringBuilder()
        fun close() {
            make?.let { out += it(text.toString()) }
            text.clear()
        }
        while (i < lines.size && lines[i].text.isNotBlank()) {
            val t = lines[i].text
            val b = if (ordered) null else bullet(t)
            val n = if (ordered) numbered(t) else null
            if (n != null) {
                close()
                val own = number++
                make = { Block.Numbered(own, it, quote) }
                text.append(n.second)
            } else if (b != null) {
                close()
                val c = checkbox(b)
                val index = numbers[lines[i].number] ?: -1
                make = if (c == null) { { Block.Bullet(it, quote) } } else { { Block.Checkbox(index, c.first, it, quote) } }
                text.append(c?.second ?: b)
            } else if (startsBlock(t)) break   // un altro genere di blocco: l'elenco finisce
            else text.append(' ').append(t.trim())   // una riga che continua la voce
            i++
        }
        close()
        return i
    }

    // ---------------------------------------------------------------- le forme di una riga

    private fun Char.isGap() = this == ' ' || this == '\t'

    private fun String.gapFrom(at: Int): Int {
        var i = at
        while (i < length && this[i].isGap()) i++
        return i
    }

    // al più tre spazi in testa
    private fun String.indent(at: Int): Int {
        var i = at
        while (i < length && i - at < 3 && this[i] == ' ') i++
        return i
    }

    private fun startsBlock(s: String) = heading(s) != null || isRule(s) || bullet(s) != null || numbered(s) != null || quoted(s) != null

    /** «# Titolo»: livello e testo (senza i # in coda). */
    private fun heading(s: String): Pair<Int, String>? {
        var n = 0
        while (n < s.length && n < 4 && s[n] == '#') n++
        if (n !in 1..3 || n >= s.length || !s[n].isGap()) return null
        val from = s.gapFrom(n)
        if (from == s.length) return null
        var end = s.length
        while (end > from + 1 && (s[end - 1].isGap() || s[end - 1] == '#')) end--
        return n to s.substring(from, end)
    }

    private fun isRule(s: String): Boolean {
        val from = s.indent(0)
        var i = from
        while (i < s.length && s[i] == '-') i++
        return i - from >= 3 && s.gapFrom(i) == s.length
    }

    /** «- voce» o «* voce»: il testo della voce. */
    private fun bullet(s: String): String? {
        val i = s.gapFrom(0)
        if (i >= s.length || s[i] != '-' && s[i] != '*') return null
        val from = s.gapFrom(i + 1)
        return if (from == i + 1) null else s.substring(from)
    }

    private fun numbered(s: String): Pair<Long, String>? {
        val from = s.gapFrom(0)
        var i = from
        while (i < s.length && i - from < 9 && s[i] in '0'..'9') i++
        if (i == from || i >= s.length || s[i] != '.') return null
        val text = s.gapFrom(i + 1)
        return if (text == i + 1) null else s.substring(from, i).toLong() to s.substring(text)
    }

    /** Il testo di una riga che comincia con «>». */
    private fun quoted(s: String): String? {
        val i = s.indent(0)
        if (i >= s.length || s[i] != '>') return null
        return s.substring(if (i + 1 < s.length && s[i + 1].isGap()) i + 2 else i + 1)
    }

    /** Dal testo di una voce puntata: «[ ] da fare», «[x] fatta». */
    private fun checkbox(item: String): Pair<Boolean, String>? {
        if (item.length < 4 || item[0] != '[' || item[1] !in " xX" || item[2] != ']' || !item[3].isGap()) return null
        return (item[1] != ' ') to item.substring(item.gapFrom(3))
    }

    /** La posizione del segno fra le parentesi quadre se la riga ha una casella, anche dentro «>»; altrimenti -1. */
    private fun checkboxMark(line: String): Int {
        var at = 0
        while (true) {
            val i = line.indent(at)
            if (i >= line.length || line[i] != '>') break
            at = if (i + 1 < line.length && line[i + 1].isGap()) i + 2 else i + 1
        }
        val i = line.gapFrom(at)
        if (i >= line.length || line[i] != '-' && line[i] != '*') return -1
        val box = line.gapFrom(i + 1)
        if (box == i + 1 || checkbox(line.substring(box)) == null) return -1
        return box + 1
    }

    /** La casella [index] fatta o da fare; null se lì non c'è più una voce che comincia come [expected]. */
    fun setCheckbox(text: String, index: Int, expected: String, done: Boolean): String? {
        var n = -1
        var from = 0
        while (from <= text.length) {
            val end = text.indexOf('\n', from).let { if (it < 0) text.length else it }
            val line = text.substring(from, end).removeSuffix("\r")
            val mark = checkboxMark(line)
            if (mark >= 0 && ++n == index) {
                // la voce mostrata può continuare sulle righe dopo: basta che cominci così
                if (!expected.startsWith(line.substring(mark + 2).trim())) return null
                return text.replaceRange(from + mark, from + mark + 1, if (done) "x" else " ")
            }
            from = end + 1
        }
        return null
    }

    // ---------------------------------------------------------------- in linea

    sealed interface Inline {
        data class Text(val text: String, val bold: Boolean = false, val italic: Boolean = false, val link: String? = null,
                        val underline: Boolean = false, val strike: Boolean = false, val highlight: Boolean = false) : Inline

        /** Un'immagine dell'archivio; [name] senza «images/». */
        data class Image(val name: String, val alt: String) : Inline
    }

    private const val ESCAPABLE = "\\`*_[]()#!>+.~=-"
    private const val MAX_INLINE = 8

    /** Il testo di un blocco in pezzi con lo stesso stile. [images]: i nomi dei file di images/ che ci sono davvero. */
    fun inline(text: String, images: Set<String> = emptySet()): List<Inline> =
        ArrayList<Inline>().also { walk(text, Inline.Text(""), false, 0, images, it) }

    private fun walk(s: String, style: Inline.Text, inLink: Boolean, depth: Int, images: Set<String>, out: MutableList<Inline>) {
        val pending = StringBuilder()
        fun flush() {
            if (pending.isNotEmpty()) out += style.copy(text = pending.toString())
            pending.clear()
        }
        fun inside(part: String, own: Inline.Text, link: Boolean) {
            flush()
            walk(part, own, link, depth + 1, images, out)
        }
        val nest = depth < MAX_INLINE
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length && s[i + 1] in ESCAPABLE) {
                pending.append(s[i + 1])
                i += 2
                continue
            }
            val image = if (c == '!') target(s, i + 1, emptyLabel = true) else null
            if (image != null) {
                val name = image.address.removePrefix("images/")
                if (image.address.startsWith("images/") && CasadocFormat.validImageName(name) && name in images) {
                    flush()
                    out += Inline.Image(name, image.label)
                } else pending.append(image.label)
                i = image.end
                continue
            }
            val link = if (c == '[' && !inLink && nest) target(s, i, emptyLabel = false) else null
            if (link != null) {
                inside(link.label, style.copy(link = link.address.takeIf(::allowedLink)), true)
                i = link.end
                continue
            }
            val strong = if (c in "*+~=" && nest) closing(s, i, 2) else -1
            if (strong > 0) {
                inside(s.substring(i + 2, strong), when (c) {
                    '*' -> style.copy(bold = true)
                    '+' -> style.copy(underline = true)
                    '~' -> style.copy(strike = true)
                    else -> style.copy(highlight = true)
                }, inLink)
                i = strong + 2
                continue
            }
            val emphasis = if (c == '*' && nest) closing(s, i, 1) else -1
            if (emphasis > 0) {
                inside(s.substring(i + 1, emphasis), style.copy(italic = true), inLink)
                i = emphasis + 1
                continue
            }
            pending.append(c)
            i++
        }
        flush()
    }

    fun allowedLink(address: String) =
        address.startsWith("https://", true) || address.startsWith("http://", true) || address.startsWith("mailto:", true)

    private class Target(val label: String, val address: String, val end: Int)

    // «[testo](indirizzo)» che comincia in at
    private fun target(s: String, at: Int, emptyLabel: Boolean): Target? {
        if (at >= s.length || s[at] != '[') return null
        val close = s.indexOf(']', at + 1)
        if (close < 0 || close == at + 1 && !emptyLabel || s.getOrNull(close + 1) != '(') return null
        var end = close + 2
        while (end < s.length && s[end] != ')') {
            if (s[end].isWhitespace()) return null
            end++
        }
        if (end >= s.length || end == close + 2) return null
        return Target(s.substring(at + 1, close), s.substring(close + 2, end), end + 1)
    }

    // dove si chiude il segno che si apre in at, ripetuto n volte: il corsivo una, gli altri due; -1 se non si apre o non si chiude
    private fun closing(s: String, at: Int, n: Int): Int {
        val c = s[at]
        if (n == 2 && s.getOrNull(at + 1) != c) return -1
        val first = s.getOrNull(at + n) ?: return -1
        if (first.isWhitespace() || n == 1 && first == c) return -1
        for (j in at + n + 1..s.length - n) {
            if (s[j] != c || n == 2 && s[j + 1] != c) continue
            val before = s[j - 1]
            if (!before.isWhitespace() && (n == 2 || before != c)) return j
        }
        return -1
    }

    // ---------------------------------------------------------------- testo semplice

    /** Il testo di un blocco (vuoto per una riga orizzontale), coi suoi segni in linea. */
    fun textOf(b: Block): String = when (b) {
        is Block.Heading -> b.text
        is Block.Paragraph -> b.text
        is Block.Bullet -> b.text
        is Block.Numbered -> b.text
        is Block.Checkbox -> b.text
        is Block.Rule -> ""
    }

    /** L'inizio del testo senza segni, per l'anteprima nell'elenco. */
    fun preview(text: String, limit: Int): String {
        val out = StringBuilder()
        for (b in parse(text.take(limit * 6))) {
            if (b is Block.Heading && b.level == 1 && out.isEmpty()) continue   // di solito ripete il titolo
            val t = textOf(b)
            if (t.isEmpty()) continue
            if (out.isNotEmpty()) out.append(" · ")
            for (x in inline(t.take(limit * 2))) if (x is Inline.Text) out.append(x.text)
            if (out.length >= limit) return out.substring(0, limit)
        }
        return out.toString()
    }
}
