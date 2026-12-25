package net.maxeo.casadoc.view.text

/** Come resta il colore a metà di un file: dentro una stringa o un commento, o dentro il codice di una pagina (`<script>`, `<?php`). */
internal class PaintState(val span: Span? = null, val inside: Language? = null, val close: String = "")

/** Un pezzo di codice che comincia con [open] e finisce con [close]: una stringa (`s`) o un commento (`c`). */
internal class Span(val open: String, val close: String = open, val escape: Char? = '\\', val long: Boolean = false, val kind: String = "s", val char: Boolean = false)

/**
 * Colora il codice con le regole di un [Language], scorrendolo una volta sola. Non capisce il linguaggio: riconosce commenti, stringhe,
 * numeri, parole. Le classi sono k parola chiave, t tipo, f funzione, s stringa, c commento, n numero, a annotazione o direttiva,
 * v variabile, p chiave o attributo, g etichetta, x e y righe tolte e aggiunte.
 */
internal class Painter(private val lines: CodeLines) {
    fun paint(s: String, language: Language?, state: PaintState = PaintState()): PaintState = when (language?.form) {
        null -> PaintState().also { lines.put(s, 0, s.length, null) }
        Form.CODE -> PaintState(code(s, 0, s.length, language!!, state.span))
        Form.MARKUP -> markup(s, state)
        Form.DIFF -> PaintState().also { diff(s) }
    }

    /** Dà la stringa o il commento rimasto aperto in fondo. */
    private fun code(s: String, from: Int, to: Int, l: Language, open: Span?): Span? {
        var i = from
        if (open != null) {
            val end = closing(s, from, to, open)
            lines.put(s, from, if (end < 0) to else end, open.kind)
            if (end < 0) return open
            i = end
        }
        var plain = i
        fun mark(end: Int, kind: String) {
            lines.put(s, plain, i, null)
            lines.put(s, i, end, kind)
            i = end
            plain = end
        }
        var fresh = true   // finora sulla riga ci sono solo spazi
        var last = '\n'    // l'ultimo segno visto: dice se una barra comincia un'espressione regolare
        while (i < to) {
            val c = s[i]
            if (c == '\n') {
                fresh = true
                last = c
                i++
                continue
            }
            if (c == ' ' || c == '\t') {
                i++
                continue
            }
            val first = fresh
            fresh = false
            val spaced = !l.spaced || i == from || s[i - 1].let { it.isWhitespace() || it in "([{,=:;" }
            if (c in l.starts && spaced) {
                val span = l.spans.firstOrNull { s.startsWith(it.open, i) && (!it.char || isChar(s, i)) }
                if (span != null) {
                    val end = closing(s, i + span.open.length, to, span)
                    if (end < 0 && span.long) {
                        mark(to, span.kind)
                        return span
                    }
                    val stop = if (end < 0) lineEnd(s, i, to) else end
                    mark(stop, if (span.kind == "s" && l.keys == ':' && follows(s, stop, to) == ':') "p" else span.kind)
                    last = '"'
                    continue
                }
                if (l.comments.any { s.startsWith(it, i) }) {
                    mark(lineEnd(s, i, to), "c")
                    continue
                }
            }
            when {
                first && l.directive != null && c == l.directive -> {
                    var end = i + 1
                    if (s.startsWith("#[", i) || s.startsWith("#![", i)) end = lineEnd(s, i, to).let { e -> s.lastIndexOf(']', e - 1).let { if (it > i) it + 1 else e } }   // Rust
                    else while (end < to && (s[end] == ' ' || s[end].isLetter())) if (s[end++] == ' ' && s[end - 2].isLetter()) break
                    mark(end, "a")
                }
                first && l.sections && c == '[' -> mark(lineEnd(s, i, to), "g")
                l.regex && c == '/' && last in "(,=:[!&|?{};+-*%<>~^\n" -> {
                    val end = regexEnd(s, i, to)
                    if (end > 0) mark(end, "s") else i++
                    last = '/'
                }
                c == l.annotation || c == l.variable -> {
                    var end = i + 1
                    if (c == l.variable && end < to && s[end] == '{') end = (end until minOf(to, i + 200)).firstOrNull { s[it] == '}' }?.plus(1) ?: (end + 1)
                    else while (end < to && (s[end].isLetterOrDigit() || s[end] == '_')) end++
                    if (end == i + 1 && end < to && c == '\\' && s[end] != '\n') end++   // \% in LaTeX non è un commento
                    if (end > i + 1) mark(end, if (c == l.annotation) "a" else if (c == '\\') "k" else "v") else i++
                    last = 'a'
                }
                c in '0'..'9' -> {
                    var end = i + 1
                    while (end < to && (s[end].isLetterOrDigit() || s[end] == '_' || s[end] == '.' && s.getOrNull(end + 1)?.isDigit() == true || (s[end] == '+' || s[end] == '-') && s[end - 1] in "eE" && !s.startsWith("0x", i))) end++
                    mark(end, "n")
                    last = '0'
                }
                c.isLetter() || c == '_' || c in l.letters && s.getOrNull(i + 1)?.isDigit() != true -> {
                    var end = i + 1
                    while (end < to && (s[end].isLetterOrDigit() || s[end] == '_' || s[end] in l.letters)) end++
                    val word = s.substring(i, minOf(end, i + 64)).let { if (l.ignoreCase) it.lowercase() else it }
                    val next = follows(s, end, to)
                    val kind = when {
                        l.keys != null && next == l.keys && (first || !l.keysFirst) && !s.startsWith("://", end) -> "p"
                        word in l.keywords -> "k"
                        l.names && next == '(' -> "f"
                        l.names && c.isUpperCase() -> "t"
                        else -> null
                    }
                    if (kind != null) mark(end, kind) else i = end
                    last = if (kind == "k") '(' else 'a'
                }
                else -> {
                    last = c
                    i++
                }
            }
        }
        lines.put(s, plain, to, null)
        return null
    }

    // il primo segno dopo gli spazi: ne bastano pochi, per non riguardare sempre la stessa riga
    private fun follows(s: String, at: Int, to: Int): Char {
        var i = at
        while (i < to && i < at + 16 && (s[i] == ' ' || s[i] == '\t')) i++
        return if (i < to) s[i] else '\n'
    }

    private fun lineEnd(s: String, at: Int, to: Int) = s.indexOf('\n', at).let { if (it < 0 || it > to) to else it }

    // dove finisce una stringa o un commento di cui si è già letto l'inizio; -1 se resta aperto
    private fun closing(s: String, at: Int, to: Int, span: Span): Int {
        var i = at
        while (i < to) {
            when {
                s[i] == span.escape && !s.startsWith(span.close, i) -> i++
                s.startsWith(span.close, i) -> return minOf(to, i + span.close.length)
                s[i] == '\n' && !span.long -> return i
            }
            i++
        }
        return -1
    }

    // in Rust 'a può essere un carattere o la durata di un riferimento
    private fun isChar(s: String, at: Int) = s.getOrNull(at + 1) == '\\' || s.getOrNull(at + 2) == '\''

    private fun regexEnd(s: String, at: Int, to: Int): Int {
        var i = at + 1
        var group = false
        while (i < to && i < at + 1000) {
            when (s[i]) {
                '\n' -> return -1
                '\\' -> i++
                '[' -> group = true
                ']' -> group = false
                '/' -> if (!group) {
                    if (i == at + 1) return -1
                    while (i + 1 < to && s[i + 1].isLetter()) i++
                    return i + 1
                }
            }
            i++
        }
        return -1
    }

    // ---------------------------------------------------------------- HTML, XML e codice in mezzo ai tag

    private fun markup(s: String, state: PaintState): PaintState {
        var i = 0
        var inside = state.inside
        var close = state.close
        var span = state.span
        while (true) {
            if (inside != null) {
                val end = s.indexOf(close, i, ignoreCase = true)
                span = code(s, i, if (end < 0) s.length else end, inside, span)
                if (end < 0) return PaintState(span, inside, close)
                i = end
                inside = null
                span = null
                if (close == "?>") {
                    lines.put(s, i, i + 2, "a")
                    i += 2
                }
            } else if (span != null) {
                val end = s.indexOf(span.close, i)
                lines.put(s, i, if (end < 0) s.length else end + span.close.length, span.kind)
                if (end < 0) return PaintState(span)
                i = end + span.close.length
                span = null
            }
            val tag = s.indexOf('<', i)
            lines.put(s, i, if (tag < 0) s.length else tag, null)
            if (tag < 0) return PaintState()
            i = tag
            val next = s.getOrNull(i + 1) ?: ' '
            when {
                s.startsWith("<!--", i) -> span = COMMENT
                s.startsWith("<![CDATA[", i) -> span = CDATA
                s.startsWith("<?php", i) || s.startsWith("<?=", i) -> {
                    val end = i + if (s[i + 2] == '=') 3 else 5
                    lines.put(s, i, end, "a")
                    i = end
                    inside = Languages.PHP
                    close = "?>"
                }
                next == '!' || next == '?' -> {
                    val end = s.indexOf('>', i).let { if (it < 0) s.length else it + 1 }
                    lines.put(s, i, end, "a")
                    i = end
                }
                next.isLetter() || next == '/' -> {
                    val from = i
                    i = tag(s, i)
                    val name = s.substring(from + 1, minOf(from + 8, s.length)).lowercase()
                    if (s[i - 1] == '>' && s[i - 2] != '/') when {
                        name.startsWith("script") -> inside = Languages.of("a.js")
                        name.startsWith("style") -> inside = Languages.of("a.css")
                    }
                    close = "</"
                    if (inside != null) close += if (name.startsWith("script")) "script" else "style"
                }
                else -> {
                    lines.put(s, i, i + 1, null)
                    i++
                }
            }
        }
    }

    /** Un tag coi suoi attributi; dà dove finisce. */
    private fun tag(s: String, from: Int): Int {
        fun name(at: Int): Int {
            var i = at
            while (i < s.length && !s[i].isWhitespace() && s[i] !in "<>/=\"'") i++
            return i
        }
        var i = name(from + if (s.getOrNull(from + 1) == '/') 2 else 1)
        lines.put(s, from, i, "g")
        while (i < s.length) {
            val c = s[i]
            val end = when {
                c == '>' -> i + 1
                c == '<' -> return i
                c == '"' || c == '\'' -> s.indexOf(c, i + 1).let { if (it < 0) s.length else it + 1 }
                c.isWhitespace() || c == '/' || c == '=' -> i + 1
                else -> name(i)
            }
            lines.put(s, i, end, if (c == '>') "g" else if (c == '"' || c == '\'') "s" else if (end == i + 1 && !c.isLetter()) null else "p")
            i = end
            if (c == '>') break
        }
        return i
    }

    // ---------------------------------------------------------------- differenze

    private fun diff(s: String) {
        var i = 0
        while (i < s.length) {
            val end = minOf(s.length, lineEnd(s, i, s.length) + 1)
            lines.put(s, i, end, when {
                DIFF_HEADS.any { s.startsWith(it, i) } -> "k"
                s[i] == '@' -> "a"
                s[i] == '+' || s[i] == '>' -> "y"
                s[i] == '-' || s[i] == '<' -> "x"
                else -> null
            })
            i = end
        }
    }

    private companion object {
        val COMMENT = Span("<!--", "-->", null, true, "c")
        val CDATA = Span("<![CDATA[", "]]>", null, true, "s")
        val DIFF_HEADS = listOf("diff ", "index ", "+++ ", "--- ", "new file", "deleted file", "rename ", "similarity ")
    }
}
