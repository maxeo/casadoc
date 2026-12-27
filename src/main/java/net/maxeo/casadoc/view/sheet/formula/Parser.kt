package net.maxeo.casadoc.view.sheet.formula

import net.maxeo.casadoc.view.sheet.CellRange
import net.maxeo.casadoc.view.sheet.Sheet

/** Una formula pronta da calcolare. */
internal typealias Expression = (Context) -> Any?

/** Dove si calcola: il foglio e la cella (0 se non è in una cella), e di quanto spostare i riferimenti senza `$` (per le regole scritte una volta per tante celle). */
internal class Context(val calculator: Calculator, val sheet: Int, val row: Int = 0, val column: Int = 0, val rowShift: Int = 0, val columnShift: Int = 0)

/** Dal testo di una formula all'[Expression]. Precedenze di Excel: confronti, `&`, somme, prodotti, potenza, segno, percentuale. */
internal class Parser private constructor(private val tokens: List<Token>) {
    private var at = 0
    private var depth = 0

    private fun whole(): Expression {
        val e = comparison()
        if (tokens[at].kind != TokenKind.END) fail()
        return e
    }

    private fun takeOperator(vararg operators: String): String? = tokens[at].takeIf { it.kind == TokenKind.OPERATOR && it.text in operators }?.also { at++ }?.text

    private fun comparison(): Expression {
        var left = concatenation()
        while (true) {
            val operator = takeOperator("=", "<>", "<", "<=", ">", ">=") ?: return left
            val (a, b) = left to concatenation()
            left = { compare(operator, scalar(a(it)), scalar(b(it))) }
        }
    }

    private fun concatenation(): Expression {
        var left = sum()
        while (true) {
            takeOperator("&") ?: return left
            val (a, b) = left to sum()
            left = { Values.text(scalar(a(it))) + Values.text(scalar(b(it))) }
        }
    }

    private fun sum(): Expression = numbers({ product() }, "+", "-") { operator, x, y -> if (operator == "+") x + y else x - y }

    private fun product(): Expression = numbers({ power() }, "*", "/") { operator, x, y ->
        if (operator == "*") x * y else if (y == 0.0) throw FormulaException(FormulaError.DIV0) else x / y
    }

    private fun power(): Expression = numbers({ sign() }, "^") { _, x, y -> finite(Math.pow(x, y)) }

    private inline fun numbers(next: () -> Expression, vararg operators: String, crossinline apply: (String, Double, Double) -> Double): Expression {
        var left = next()
        while (true) {
            val operator = takeOperator(*operators) ?: return left
            val (a, b) = left to next()
            left = { apply(operator, Values.number(scalar(a(it))), Values.number(scalar(b(it)))) }
        }
    }

    private fun sign(): Expression {
        if (++depth > MAX_DEPTH) fail()
        try {
            if (takeOperator("+") != null) return sign()
            if (takeOperator("-") != null) return sign().let { a -> { -Values.number(scalar(a(it))) } }
            var e = primary()
            while (takeOperator("%") != null) e = e.let { a -> { Values.number(scalar(a(it))) / 100 } }
            return e
        } finally {
            depth--
        }
    }

    private fun primary(): Expression {
        val token = tokens[at++]
        return when (token.kind) {
            TokenKind.NUMBER -> (token.text.toDoubleOrNull() ?: fail()).let { n -> { n } }
            TokenKind.TEXT -> { _ -> token.text }
            TokenKind.BOOLEAN -> (token.text == "1").let { b -> { b } }
            TokenKind.REFERENCE -> reference(token)
            TokenKind.FUNCTION -> function(token.text)
            TokenKind.OPEN -> comparison().also { if (tokens[at++].kind != TokenKind.CLOSE) fail() }
            else -> fail()
        }
    }

    private fun function(name: String): Expression {
        at++
        val arguments = ArrayList<Expression>()
        if (tokens[at].kind == TokenKind.CLOSE) at++ else do {
            // un argomento saltato, SE(A1;;2), vale vuoto
            arguments += if (tokens[at].kind == TokenKind.SEPARATOR || tokens[at].kind == TokenKind.CLOSE) { _ -> null } else comparison()
            val end = tokens[at++].kind
            if (end != TokenKind.SEPARATOR && end != TokenKind.CLOSE) fail()
        } while (end == TokenKind.SEPARATOR)
        return { Functions.call(name, arguments, it) }
    }

    /** Un estremo di un riferimento: una cella, una colonna intera (riga 0) o una riga intera (colonna 0). */
    private class Corner(m: MatchResult) {
        private val fixedColumn = m.groupValues[1].isNotEmpty()
        private val column = m.groupValues[2].fold(0) { n, c -> minOf(n * 26 + (c.uppercaseChar() - 'A' + 1), OUT) }
        private val fixedRow = m.groupValues[3].isNotEmpty()
        private val row = m.groupValues[4].let { if (it.isEmpty()) 0 else it.toIntOrNull() ?: OUT }
        val isRow = column == 0
        val isColumn = row == 0
        fun row(c: Context) = if (fixedRow || isColumn) row else row + c.rowShift
        fun column(c: Context) = if (fixedColumn || isRow) column else column + c.columnShift
    }

    private fun reference(token: Token): Expression {
        val corners = token.text.split(':').map { Corner(CORNER.matchEntire(it) ?: return { throw Unsupported }) }
        val a = corners[0]
        val b = corners.getOrNull(1)
        return { c ->
            val index = sheetIndex(c, token.sheet)
            when {
                b == null -> {
                    if (a.isRow || a.isColumn) throw FormulaException(FormulaError.REF)
                    val (row, column) = a.row(c) to a.column(c)
                    if (row !in 1..Sheet.MAX_ROWS || column !in 1..Sheet.MAX_COLUMNS) throw FormulaException(FormulaError.REF)
                    c.calculator.valueAt(index, row, column)
                }
                a.isRow != b.isRow || a.isColumn != b.isColumn -> throw FormulaException(FormulaError.REF)
                else -> {
                    // le righe e le colonne intere finiscono dove finisce il foglio
                    val (r1, r2) = if (a.isColumn) 1 to Sheet.MAX_ROWS else a.row(c) to b.row(c)
                    val (c1, c2) = if (a.isRow) 1 to Sheet.MAX_COLUMNS else a.column(c) to b.column(c)
                    SheetRange(index, CellRange(minOf(r1, r2), minOf(c1, c2), maxOf(r1, r2), maxOf(c1, c2)))
                }
            }
        }
    }

    private fun sheetIndex(c: Context, name: String?): Int {
        if (name == null) return c.sheet
        return c.calculator.workbook.names.indexOfFirst { it.equals(name, ignoreCase = true) }.also { if (it < 0) throw Unsupported }
    }

    companion object {
        private const val MAX_DEPTH = 64
        private const val OUT = 100_000_000
        private val CORNER = Regex("""(\$?)([A-Za-z]*)(\$?)([0-9]*)(?<=[A-Za-z0-9])""")

        /** [Unsupported] se non si capisce, [FormulaException] se un testo non si chiude. */
        fun compile(formula: String): Expression = Parser(Tokenizer(formula.trimStart().removePrefix("=")).tokens()).whole()

        fun compileOrNull(formula: String): Expression? = try {
            compile(formula)
        } catch (_: FormulaException) {
            null
        } catch (_: Unsupported) {
            null
        }

        fun compare(operator: String, a: Any?, b: Any?): Boolean {
            val order = Values.compare(a, b)
            return when (operator) {
                "=" -> order == 0
                "<>" -> order != 0
                "<" -> order < 0
                "<=" -> order <= 0
                ">" -> order > 0
                else -> order >= 0
            }
        }

        /** Un intervallo dove serve un valore solo è un errore. */
        fun scalar(value: Any?): Any? = if (value is SheetRange) throw FormulaException(FormulaError.VALUE) else value

        fun finite(n: Double): Double = if (n.isNaN() || n.isInfinite()) throw FormulaException(FormulaError.NUM) else n

        private fun fail(): Nothing = throw Unsupported
    }
}
