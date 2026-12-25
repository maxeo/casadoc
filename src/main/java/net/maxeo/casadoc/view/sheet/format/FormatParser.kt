package net.maxeo.casadoc.view.sheet.format

internal enum class TokenKind { LITERAL, DIGIT, DECIMAL, COMMA, PERCENT, EXPONENT, SLASH, PLACEHOLDER, GENERAL, DATE, ELAPSED, AM_PM }

/** Un pezzo di formato; per date e ore [text] è la lettera minuscola ripetuta (`yyyy`, `mm`). */
internal class Token(val kind: TokenKind, val text: String)

internal class Condition(private val operator: String, private val limit: Double) {
    fun matches(value: Double) = when (operator) {
        ">" -> value > limit
        ">=" -> value >= limit
        "<" -> value < limit
        "<=" -> value <= limit
        "<>" -> value != limit
        else -> value == limit
    }
}

/** I segnaposto delle cifre di un numero, contati una volta sola. */
internal class Digits(val tokens: List<Token>) {
    val point = tokens.indexOfFirst { it.kind == TokenKind.DECIMAL }.let { if (it < 0) tokens.size else it }
    val integers = tokens.take(point).count { it.kind == TokenKind.DIGIT }
    val decimals = tokens.drop(point).count { it.kind == TokenKind.DIGIT }
}

/** Una sezione del formato (positivi, negativi, zero, testo), con già contato quello che serve a ogni cella. */
internal class FormatSection(val tokens: List<Token>, val condition: Condition?, val color: String?, val grouping: Boolean, thousands: Int) {
    enum class Kind { TEXT, DATE, GENERAL, FRACTION, SCIENTIFIC, PLAIN }

    val kind = when {
        has(TokenKind.DATE) || has(TokenKind.ELAPSED) || has(TokenKind.AM_PM) -> Kind.DATE
        has(TokenKind.PLACEHOLDER) && !has(TokenKind.DIGIT) -> Kind.TEXT
        has(TokenKind.GENERAL) -> Kind.GENERAL
        has(TokenKind.SLASH) && has(TokenKind.DIGIT) -> Kind.FRACTION
        has(TokenKind.EXPONENT) -> Kind.SCIENTIFIC
        else -> Kind.PLAIN
    }

    /** Di quante potenze di dieci cambia il valore: +2 per ogni `%`, -3 per ogni virgola finale. */
    val shift = tokens.count { it.kind == TokenKind.PERCENT } * 2 - thousands * 3

    val exponent = tokens.indexOfFirst { it.kind == TokenKind.EXPONENT }
    val digits = Digits(if (kind == Kind.SCIENTIFIC) tokens.take(exponent) else tokens)
    val fraction = if (kind == Kind.FRACTION) Fraction(tokens) else null
    val date = if (kind == Kind.DATE) DateFields(tokens) else null

    private fun has(k: TokenKind) = tokens.any { it.kind == k }
}

/** Scompone un codice di formato in sezioni; quello che non si capisce resta testo. */
internal object FormatParser {
    // «data estesa» e «ora» di Windows: Excel ignora il resto del codice e usa quelle del sistema
    private val SYSTEM_DATE = listOf("[\$-F800]", "[\$-x-sysdate]")
    private val SYSTEM_TIME = listOf("[\$-F400]", "[\$-x-systime]")
    private val CONDITION = Regex("(<=|>=|<>|<|>|=)\\s*(-?[0-9.]+(?:[eE][+-]?[0-9]+)?)")
    private val COLOR_NUMBER = Regex("color ?([0-9]{1,2})")

    /** Il codice da usare al posto di [code], che per i formati del sistema dipende dalla lingua dell'app. */
    fun resolve(code: String): String = when {
        !code.startsWith("[\$") -> code
        SYSTEM_DATE.any { code.startsWith(it, true) } -> DateWords.current.longDate
        SYSTEM_TIME.any { code.startsWith(it, true) } -> DateWords.current.time
        else -> code
    }

    fun parse(code: String): List<FormatSection> {
        val out = ArrayList<FormatSection>(4)
        var b = Builder()
        var i = 0
        while (i < code.length) {
            val c = code[i]
            when (c) {
                ';' -> {
                    out += b.build()
                    b = Builder()
                }
                '"' -> {
                    val end = code.indexOf('"', i + 1).let { if (it < 0) code.length else it }
                    b.add(TokenKind.LITERAL, code.substring(i + 1, end))
                    i = end
                }
                '\\' -> if (++i < code.length) b.add(TokenKind.LITERAL, code[i].toString())
                // lo spazio largo quanto un carattere, e il riempimento fino al bordo
                '_' -> {
                    b.add(TokenKind.LITERAL, " ")
                    i++
                }
                '*' -> i++
                '[' -> {
                    val end = code.indexOf(']', i + 1).let { if (it < 0) code.length else it }
                    b.bracket(code.substring(i + 1, end))
                    i = end
                }
                '0', '#', '?' -> b.add(TokenKind.DIGIT, c.toString())
                '.' -> b.add(TokenKind.DECIMAL, ".")
                ',' -> b.add(TokenKind.COMMA, ",")
                '%' -> b.add(TokenKind.PERCENT, "%")
                '/' -> b.add(TokenKind.SLASH, "/")
                '@' -> b.add(TokenKind.PLACEHOLDER, "@")
                else -> i = letter(code, i, b) - 1
            }
            i++
        }
        out += b.build()
        return out
    }

    /** Legge una lettera, o una parola del formato, e dice dove riprendere. */
    private fun letter(code: String, i: Int, b: Builder): Int {
        val low = code[i].lowercaseChar()
        if (low == 'e' && (code.startsWith("+", i + 1) || code.startsWith("-", i + 1)) && b.tokens.any { it.kind == TokenKind.DIGIT } && b.tokens.none { it.kind == TokenKind.EXPONENT }) {
            b.add(TokenKind.EXPONENT, "E" + code[i + 1])
            return i + 2
        }
        for ((word, kind) in WORDS) if (code.startsWith(word, i, true)) {
            b.add(kind, word)
            return i + word.length
        }
        if (low !in "ymdhs") {
            b.add(TokenKind.LITERAL, code[i].toString())
            return i + 1
        }
        var end = i
        while (end < code.length && code[end].lowercaseChar() == low) end++
        b.add(TokenKind.DATE, low.toString().repeat(end - i))
        return end
    }

    private class Builder {
        val tokens = ArrayList<Token>()
        private var condition: Condition? = null
        private var color: String? = null

        fun add(kind: TokenKind, text: String) {
            tokens += Token(kind, text)
        }

        fun bracket(content: String) {
            val low = content.lowercase()
            if (low.isEmpty()) return
            COLORS[low]?.let { color = it; return }
            COLOR_NUMBER.matchEntire(low)?.let { m ->
                PALETTE.getOrNull(m.groupValues[1].toInt() - 1)?.let { color = "#$it" }
                return
            }
            CONDITION.matchEntire(content)?.let { m ->
                m.groupValues[2].toDoubleOrNull()?.let { condition = Condition(m.groupValues[1], it) }
                return
            }
            // [$€-410]: il simbolo della valuta e la lingua
            if (low[0] == '$') content.substring(1).substringBefore('-').let { if (it.isNotEmpty()) add(TokenKind.LITERAL, it) }
            else if (low[0] in "hms" && low.all { it == low[0] }) add(TokenKind.ELAPSED, low)
        }

        fun build(): FormatSection {
            val date = tokens.any { it.kind == TokenKind.DATE || it.kind == TokenKind.ELAPSED || it.kind == TokenKind.AM_PM }
            val first = tokens.indexOfFirst { it.kind == TokenKind.DIGIT }
            val last = tokens.indexOfLast { it.kind == TokenKind.DIGIT }
            var grouping = false
            var thousands = 0
            val out = ArrayList<Token>(tokens.size)
            tokens.forEachIndexed { i, t ->
                when {
                    date && t.kind == TokenKind.SLASH -> out += Token(TokenKind.LITERAL, t.text)
                    t.kind != TokenKind.COMMA -> out += t
                    date || i < first || last < 0 -> out += Token(TokenKind.LITERAL, ",")
                    // fra le cifre separa le migliaia, subito dopo l'ultima divide per mille
                    i < last -> grouping = true
                    i == last + 1 + thousands -> thousands++
                    else -> out += Token(TokenKind.LITERAL, ",")
                }
            }
            return FormatSection(out, condition, color, grouping, thousands)
        }
    }

    private val WORDS = listOf("General" to TokenKind.GENERAL, "AM/PM" to TokenKind.AM_PM, "A/P" to TokenKind.AM_PM)

    private val COLORS = mapOf(
        "black" to "#000000", "blue" to "#0000FF", "cyan" to "#00FFFF", "green" to "#00FF00",
        "magenta" to "#FF00FF", "red" to "#FF0000", "white" to "#FFFFFF", "yellow" to "#FFFF00",
    )

    // [Color1]…[Color56]: la tavolozza di Excel
    private val PALETTE = ("000000 FFFFFF FF0000 00FF00 0000FF FFFF00 FF00FF 00FFFF 800000 008000 000080 808000 800080 008080 C0C0C0 808080 " +
        "9999FF 993366 FFFFCC CCFFFF 660066 FF8080 0066CC CCCCFF 000080 FF00FF FFFF00 00FFFF 800080 800000 008080 0000FF " +
        "00CCFF CCFFFF CCFFCC FFFF99 99CCFF FF99CC CC99FF FFCC99 3366FF 33CCCC 99CC00 FFCC00 FF9900 FF6600 666699 969696 " +
        "003366 339966 003300 333300 993300 993366 333399 333333").split(' ')
}
