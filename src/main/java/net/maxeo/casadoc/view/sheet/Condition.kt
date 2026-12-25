package net.maxeo.casadoc.view.sheet

import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.sheet.formula.Calculator
import net.maxeo.casadoc.view.sheet.formula.Context
import net.maxeo.casadoc.view.sheet.formula.Expression
import net.maxeo.casadoc.view.sheet.formula.FormulaError
import net.maxeo.casadoc.view.sheet.formula.FormulaException
import net.maxeo.casadoc.view.sheet.formula.Parser
import net.maxeo.casadoc.view.sheet.formula.Values

/** Una regola di formattazione condizionale su [ranges]; fra due che si contraddicono vince quella con [priority] più bassa. */
class Condition(val ranges: List<CellRange>, val priority: Int, val rule: Rule, val stopIfTrue: Boolean = false)

sealed interface Rule

/** Un aspetto per le celle che stanno in un certo rapporto con [operands], che sono formule: `<`, `<=`, `=`, `<>`, `>=`, `>`, `between`, `notBetween`. */
class CompareRule(val operator: String, val operands: List<String>, val part: StylePart) : Rule

/** Lo sfondo sfuma fra due o tre colori secondo il numero. */
class ScaleRule(val points: List<ScalePoint>) : Rule

/** Una barra lunga quanto il numero. */
class BarRule(val low: ScalePoint, val high: ScalePoint, val color: String) : Rule

/** Un punto della scala. [type]: `min`, `max`, `num`, `percent`, `percentile`, `formula`. */
class ScalePoint(val type: String, val value: String?, val color: String = "#000000")

/** Il CSS che la formattazione condizionale del foglio [index] dà alle celle. */
internal class ConditionFormat(private val sheet: Sheet, private val index: Int, private val calculator: Calculator) {
    private val all = sheet.conditions.sortedBy { it.priority }.map(::Ready)

    /** Le sole regole che toccano il pezzo di foglio da disegnare. */
    fun within(area: CellRange): Drawer = Drawer(all.filter { r -> r.condition.ranges.any { it.firstRow <= area.lastRow && it.lastRow >= area.firstRow && it.firstColumn <= area.lastColumn && it.lastColumn >= area.firstColumn } })

    inner class Drawer(private val rules: List<Ready>) {
        /** [value] è il valore della cella, come nelle formule. */
        fun css(row: Int, column: Int, value: Any?): String {
            if (rules.isEmpty() || value is FormulaError || value === Calculator.PENDING) return ""
            val found = ArrayList<String>(0)
            for (r in rules) {
                if (r.condition.ranges.none { it.contains(row, column) }) continue
                val css = r.css(row, column, value) ?: continue
                found += css
                if (r.condition.stopIfTrue) break
            }
            // nel CSS vince l'ultima: quella che conta di più va in fondo
            return found.asReversed().joinToString("")
        }
    }

    /** Una regola con le formule preparate e i conti sui numeri del suo intervallo, fatti alla prima cella disegnata. */
    inner class Ready(val condition: Condition) {
        private val operands: List<Expression>? by lazy(LazyThreadSafetyMode.NONE) {
            try {
                (condition.rule as CompareRule).operands.map(Parser::compile)
            } catch (_: FormulaException) {
                null
            }
        }
        private val numbers: DoubleArray by lazy(LazyThreadSafetyMode.NONE) {
            val out = ArrayList<Double>()
            for (range in condition.ranges) sheet.forEach(range) { row, column, i -> (value(sheet, i, index, row, column, calculator) as? Double)?.let { out += it } }
            out.toDoubleArray().also { it.sort() }
        }
        private val limits: List<Double?> by lazy(LazyThreadSafetyMode.NONE) {
            when (val rule = condition.rule) {
                is ScaleRule -> rule.points.map(::limit)
                // come Excel, una barra automatica parte da zero
                is BarRule -> listOf(limit(rule.low)?.let { if (rule.low.type == "min") minOf(0.0, it) else it }, limit(rule.high)?.let { if (rule.high.type == "max") maxOf(0.0, it) else it })
                is CompareRule -> emptyList()
            }
        }

        fun css(row: Int, column: Int, value: Any?): String? = when (val rule = condition.rule) {
            is CompareRule -> rule.part.css.takeIf { matches(rule.operator, row, column, value) }
            is ScaleRule -> (value as? Double)?.let { scale(rule.points, it) }?.let { "background-color:$it;" }
            is BarRule -> (value as? Double)?.let { bar(it, rule.color) }
        }

        private fun matches(operator: String, row: Int, column: Int, value: Any?): Boolean {
            // i riferimenti senza $ sono scritti per la prima cella dell'intervallo
            val first = condition.ranges.first()
            val context = Context(calculator, index, row - first.firstRow, column - first.firstColumn)
            val against = operands?.map { calculator.evaluate(it, context) } ?: return false
            if (against.isEmpty() || against.any { it is FormulaError }) return false
            if (operator != "between" && operator != "notBetween") return Parser.compare(operator, value, against[0])
            if (against.size < 2) return false
            val (low, high) = if (Values.compare(against[0], against[1]) <= 0) against[0] to against[1] else against[1] to against[0]
            return (Values.compare(value, low) >= 0 && Values.compare(value, high) <= 0) == (operator == "between")
        }

        private fun limit(point: ScalePoint): Double? {
            if (numbers.isEmpty()) return null
            val (low, high) = numbers.first() to numbers.last()
            if (point.type == "min") return low
            if (point.type == "max") return high
            val n = point.value?.let { Values.parse(it) ?: try { calculator.evaluate(Parser.compile(it), Context(calculator, index)) as? Double } catch (_: FormulaException) { null } } ?: return null
            return when (point.type) {
                "percent" -> low + (high - low) * n / 100
                "percentile" -> {
                    val at = (numbers.size - 1) * (n / 100).coerceIn(0.0, 1.0)
                    val i = at.toInt()
                    numbers[i] + (numbers[minOf(i + 1, numbers.size - 1)] - numbers[i]) * (at - i)
                }
                else -> n
            }
        }

        private fun scale(points: List<ScalePoint>, value: Double): String? {
            if (limits.any { it == null }) return null
            val i = limits.indexOfLast { it!! <= value }
            if (i < 0) return points.first().color
            if (i == points.size - 1) return points.last().color
            val part = (value - limits[i]!!) / (limits[i + 1]!! - limits[i]!!)
            return (1..5 step 2).joinToString("", "#") { at ->
                val (a, b) = points[i].color.substring(at, at + 2).toInt(16) to points[i + 1].color.substring(at, at + 2).toInt(16)
                "%02X".format(Math.round(a + (b - a) * part).toInt())
            }
        }

        // la barra parte dallo zero, che sta a sinistra se non ci sono numeri negativi; quelli vanno verso sinistra, in rosso
        private fun bar(value: Double, color: String): String? {
            val low = limits[0] ?: return null
            val high = limits[1] ?: return null
            if (high <= low) return null
            fun place(n: Double) = (n.coerceIn(low, high) - low) / (high - low) * 100
            val (zero, end) = place(0.0) to place(value)
            if (zero == end) return null
            val (from, to) = Html.number(minOf(zero, end)) to Html.number(maxOf(zero, end))
            val fill = if (value < 0) "#FF0000" else color
            return "background-image:linear-gradient(to right,transparent $from%,$fill $from%,$fill $to%,transparent $to%);"
        }
    }

    companion object {
        /** Il valore della cella [i] come lo vedono le formule. */
        fun value(sheet: Sheet, i: Int, index: Int, row: Int, column: Int, calculator: Calculator): Any? {
            val kind = sheet.kind(i)
            if (kind == CellKind.FORMULA) return calculator.result(index, row, column)
            val cell = sheet.cell(i)
            return when (kind) {
                CellKind.NUMBER -> cell.number
                CellKind.BOOLEAN -> cell.number != 0.0
                CellKind.TEXT -> cell.text
                CellKind.ERROR -> FormulaError(cell.text)
                else -> null
            }
        }
    }
}
