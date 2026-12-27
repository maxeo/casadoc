package net.maxeo.casadoc.view.sheet.formula

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** Le funzioni che si sanno calcolare; per le altre c'è [Unsupported]. Gli argomenti arrivano da calcolare: SE e SE.ERRORE usano solo quelli che servono. */
internal object Functions {
    fun call(name: String, args: List<Expression>, c: Context): Any? {
        c.calculator.tick()
        return when (name) {
            "SUM" -> numbers(args, c).sum()
            "PRODUCT" -> numbers(args, c).fold(1.0) { a, b -> a * b }
            "AVERAGE" -> numbers(args, c).let { if (it.isEmpty()) throw FormulaException(FormulaError.DIV0) else it.average() }
            "MIN" -> numbers(args, c).minOrNull() ?: 0.0
            "MAX" -> numbers(args, c).maxOrNull() ?: 0.0
            "COUNT" -> count(args, c)
            "COUNTA" -> values(args, c).count { it != null }.toDouble()
            "ABS" -> Math.abs(number(args, 0, c))
            "INT" -> Math.floor(number(args, 0, c))
            "SQRT" -> number(args, 0, c).let { if (it < 0) throw FormulaException(FormulaError.NUM) else Math.sqrt(it) }
            "MOD" -> {
                val by = number(args, 1, c)
                if (by == 0.0) throw FormulaException(FormulaError.DIV0)
                number(args, 0, c).let { it - by * Math.floor(it / by) }
            }
            "POWER" -> Parser.finite(Math.pow(number(args, 0, c), number(args, 1, c)))
            "ROUND" -> round(args, c, RoundingMode.HALF_UP)
            "ROUNDDOWN" -> round(args, c, RoundingMode.DOWN)
            "ROUNDUP" -> round(args, c, RoundingMode.UP)
            "IF" -> if (args.size < 2) wrong() else if (Values.bool(value(args, 0, c))) value(args, 1, c) else if (args.size > 2) value(args, 2, c) else false
            "IFERROR" -> ifError(args, c)
            "AND" -> values(args, c).all { it == null || Values.bool(it) }
            "OR" -> values(args, c).any { it != null && Values.bool(it) }
            "NOT" -> !Values.bool(value(args, 0, c))
            "CONCATENATE", "CONCAT" -> values(args, c).joinToString("") { Values.text(it) }
            "LEN" -> text(args, c).length.toDouble()
            "UPPER" -> text(args, c).uppercase()
            "LOWER" -> text(args, c).lowercase()
            "TRIM" -> text(args, c).split(' ').filter { it.isNotEmpty() }.joinToString(" ")
            "LEFT" -> text(args, c).take(length(args, 1, c))
            "RIGHT" -> text(args, c).takeLast(length(args, 1, c))
            "MID" -> {
                val from = number(args, 1, c).toInt()
                val length = if (args.size < 3) wrong() else length(args, 2, c)
                if (from < 1) wrong() else text(args, c).drop(from - 1).take(length)
            }
            "ISBLANK" -> value(args, 0, c) == null
            "ISNUMBER" -> check(args, c) { it is Double }
            "ISTEXT" -> check(args, c) { it is String }
            "ISERROR" -> check(args, c) { it is FormulaError }
            "SEARCH" -> {
                val from = if (args.size > 2) number(args, 2, c).toInt() else 1
                val wanted = text(args, c)
                // i caratteri jolly qui non si sanno cercare
                if (wanted.any { it in "*?~" }) throw Unsupported
                val at = if (from < 1) -1 else Values.text(value(args, 1, c)).indexOf(wanted, from - 1, ignoreCase = true)
                if (at < 0) wrong() else at + 1.0
            }
            // senza argomento è la cella della formula; di un riferimento qui si conosce solo il valore
            "ROW" -> if (args.isEmpty() && c.row > 0) c.row.toDouble() else throw Unsupported
            "COLUMN" -> if (args.isEmpty() && c.column > 0) c.column.toDouble() else throw Unsupported
            "SUMIF" -> matching(args, c, sum = true)
            "COUNTIF" -> matching(args, c, sum = false)
            else -> throw Unsupported
        }
    }

    private fun wrong(): Nothing = throw FormulaException(FormulaError.VALUE)

    private fun value(args: List<Expression>, i: Int, c: Context): Any? = Parser.scalar((args.getOrNull(i) ?: wrong())(c))

    private fun number(args: List<Expression>, i: Int, c: Context) = Values.number(value(args, i, c))

    private fun text(args: List<Expression>, c: Context) = Values.text(value(args, 0, c))

    private fun length(args: List<Expression>, i: Int, c: Context) = if (args.size > i) number(args, i, c).toInt().also { if (it < 0) wrong() } else 1

    /** I valori degli argomenti; degli intervalli solo le celle non vuote. */
    private fun values(args: List<Expression>, c: Context): List<Any?> {
        val out = ArrayList<Any?>()
        for (a in args) when (val v = a(c)) {
            is SheetRange -> c.calculator.forEach(v) { _, _, item -> if (item is FormulaError) Values.fail(item) else out += item }
            is FormulaError -> Values.fail(v)
            else -> out += v
        }
        return out
    }

    /** Dentro gli intervalli contano solo i numeri; scritti come argomenti anche logici e testi che sono numeri. */
    private fun numbers(args: List<Expression>, c: Context): List<Double> {
        val out = ArrayList<Double>()
        for (a in args) when (val v = a(c)) {
            is SheetRange -> c.calculator.forEach(v) { _, _, item -> if (item is FormulaError) Values.fail(item) else if (item is Double) out += item }
            else -> out += Values.number(v)
        }
        return out
    }

    private fun count(args: List<Expression>, c: Context): Double {
        var n = 0
        for (a in args) when (val v = a(c)) {
            is SheetRange -> c.calculator.forEach(v) { _, _, item -> if (item is Double) n++ }
            is Double -> n++
        }
        return n.toDouble()
    }

    private inline fun check(args: List<Expression>, c: Context, test: (Any?) -> Boolean): Boolean = test(try {
        value(args, 0, c)
    } catch (e: FormulaException) {
        e.error
    })

    private fun ifError(args: List<Expression>, c: Context): Any? {
        if (args.size != 2) wrong()
        try {
            value(args, 0, c).let { if (it !is FormulaError) return it }
        } catch (_: FormulaException) {
        }
        return value(args, 1, c)
    }

    // si arrotonda in decimale su 15 cifre, come Excel: 2,675 dà 2,68 anche se in binario è un po' meno
    private fun round(args: List<Expression>, c: Context, mode: RoundingMode): Double {
        val digits = number(args, 1, c).toInt().coerceIn(-300, 15)
        return BigDecimal(Parser.finite(number(args, 0, c))).round(MathContext(15)).setScale(digits, mode).toDouble()
    }

    private fun matching(args: List<Expression>, c: Context, sum: Boolean): Double {
        val range = args.getOrNull(0)?.invoke(c) as? SheetRange ?: wrong()
        val (operator, wanted) = criterion(value(args, 1, c))
        // l'intervallo da sommare conta solo per dove comincia
        val target = if (sum && args.size > 2) args[2](c) as? SheetRange ?: wrong() else range
        var total = 0.0
        c.calculator.forEach(range) { row, column, item ->
            if (item !is FormulaError && (item is Double == wanted is Double || operator == "<>") && Parser.compare(operator, item, wanted)) {
                if (!sum) total++ else {
                    val value = c.calculator.valueAt(target.sheet, target.cells.firstRow + row - range.cells.firstRow, target.cells.firstColumn + column - range.cells.firstColumn)
                    if (value is Double) total += value
                }
            }
        }
        return total
    }

    private fun criterion(value: Any?): Pair<String, Any?> {
        if (value !is String) return "=" to value
        val operator = listOf("<=", ">=", "<>", "<", ">", "=").firstOrNull { value.startsWith(it) }
        val rest = value.removePrefix(operator.orEmpty())
        return (operator ?: "=") to (Values.parse(rest) ?: rest)
    }
}
