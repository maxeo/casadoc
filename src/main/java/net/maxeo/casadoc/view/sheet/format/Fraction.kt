package net.maxeo.casadoc.view.sheet.format

/** Un formato a frazione: `# ?/?`, `# ??/??`, o col denominatore scritto (`# ?/8`, `# ??/100`). */
internal class Fraction(private val tokens: List<Token>) {
    private val slash = tokens.indexOfFirst { it.kind == TokenKind.SLASH }
    private val start = tokens.subList(0, slash).indexOfLast { it.kind != TokenKind.DIGIT } + 1
    private val whole = tokens.subList(0, start).indexOfFirst { it.kind == TokenKind.DIGIT }
    private val fixed: Long
    private val end: Int

    init {
        var i = slash + 1
        val text = StringBuilder()
        // in «/100» gli zeri sembrano segnaposto, ma vengono dopo una cifra scritta
        while (i < tokens.size && text.length < 9 && (tokens[i].kind == TokenKind.LITERAL && tokens[i].text.isNotEmpty() && tokens[i].text.all { it in '0'..'9' } || text.isNotEmpty() && tokens[i].text == "0")) text.append(tokens[i++].text)
        fixed = text.toString().toLongOrNull() ?: 0
        if (fixed == 0L) {
            i = slash + 1
            while (i < tokens.size && tokens[i].kind == TokenKind.DIGIT) i++
        }
        end = i
    }

    fun render(value: Double): String {
        var units = if (whole >= 0) Math.floor(value) else 0.0
        val rest = value - units
        var (n, d) = if (fixed > 0) Math.round(rest * fixed) to fixed else nearest(rest, Math.pow(10.0, (end - slash - 1).coerceIn(1, 9).toDouble()).toLong() - 1)
        if (whole >= 0 && n >= d) {
            units += n / d
            n %= d
        }
        val shown = n != 0L || whole < 0
        // senza frazione restano gli spazi, così i numeri della colonna stanno allineati
        fun StringBuilder.part(s: String) = append(if (shown) s else " ".repeat(s.length))
        return buildString {
            tokens.forEachIndexed { i, t ->
                when {
                    i < start -> if (i == whole) append(units(units, t)) else if (t.kind == TokenKind.LITERAL) part(t.text)
                    i == slash -> {
                        part(filler(start, slash).let { f -> if (f == null) "$n" else "$n".padStart(slash - start, f) })
                        part("/")
                        part(filler(slash + 1, end).let { f -> if (fixed > 0 || f == null) "$d" else "$d".padEnd(end - slash - 1, f) })
                    }
                    i >= end && (t.kind == TokenKind.LITERAL || t.kind == TokenKind.PERCENT) -> append(t.text)
                }
            }
        }
    }

    private fun units(n: Double, t: Token) = when {
        n != 0.0 -> if (n < 1e18) n.toLong().toString() else java.math.BigDecimal(n).toPlainString()
        t.text == "0" -> "0"
        t.text == "?" -> " "
        else -> ""
    }

    private fun filler(from: Int, to: Int): Char? = if (from >= to) null else when (tokens[from].text) {
        "0" -> '0'
        "?" -> ' '
        else -> null
    }

    /** La frazione più vicina a [value] col denominatore fino a [max], con le frazioni continue: provarli tutti sarebbe lento. */
    private fun nearest(value: Double, max: Long): Pair<Long, Long> {
        if (value >= 1e9) return Math.round(value) to 1L
        var (n0, d0) = 0L to 1L
        var (n1, d1) = 1L to 0L
        var x = value
        while (true) {
            val a = Math.floor(x).toLong()
            val d2 = d0 + a * d1
            if (d2 > max) break
            val n2 = n0 + a * n1
            n0 = n1; d0 = d1; n1 = n2; d1 = d2
            if (Math.abs(value - n1.toDouble() / d1) < 1e-12) return n1 to d1
            x = 1 / (x - a)
            if (x > 1e12) return n1 to d1
        }
        val k = (max - d0) / d1
        val (n, d) = n0 + k * n1 to d0 + k * d1
        return if (Math.abs(value - n.toDouble() / d) < Math.abs(value - n1.toDouble() / d1)) n to d else n1 to d1
    }
}
