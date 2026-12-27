package net.maxeo.casadoc.view.sheet

import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.sheet.formula.Calculator
import net.maxeo.casadoc.view.sheet.formula.Context
import net.maxeo.casadoc.view.sheet.formula.Expression
import net.maxeo.casadoc.view.sheet.formula.FormulaError
import net.maxeo.casadoc.view.sheet.formula.Parser
import net.maxeo.casadoc.view.sheet.formula.Values

/** Una regola di formattazione condizionale su [ranges]; fra due che si contraddicono vince quella con [priority] più bassa. */
class Condition(val ranges: List<CellRange>, val priority: Int, val rule: Rule, val stopIfTrue: Boolean = false)

sealed interface Rule

/** Un aspetto per le celle che stanno in un certo rapporto con [operands], che sono formule: `<`, `<=`, `=`, `<>`, `>=`, `>`, `between`, `notBetween`. */
class CompareRule(val operator: String, val operands: List<String>, val part: StylePart) : Rule

/** Un aspetto per le celle in cui la formula [formula], scritta per la prima dell'intervallo, è vera. */
class FormulaRule(val formula: String, val part: StylePart) : Rule

/** Un aspetto per le celle il cui testo è come [text]: `containsText`, `notContainsText`, `beginsWith`, `endsWith`. */
class TextRule(val kind: String, val text: String, val part: StylePart) : Rule

/** Un aspetto per i [count] numeri più alti dell'intervallo, o più bassi se [lowest]; con [percent] è una percentuale. */
class TopRule(val count: Int, val percent: Boolean, val lowest: Boolean, val part: StylePart) : Rule

/** Un aspetto per i numeri sopra la media dell'intervallo, o sotto se non [above]; con [equal] vale anche la media. */
class AverageRule(val above: Boolean, val equal: Boolean, val part: StylePart) : Rule

/** Un aspetto per i valori che nell'intervallo compaiono più volte, o una sola se [unique]. */
class RepeatRule(val unique: Boolean, val part: StylePart) : Rule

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
            if (rules.isEmpty() || value === Calculator.PENDING) return ""
            val found = ArrayList<String>(0)
            for (r in rules) {
                if (r.condition.ranges.none { it.contains(row, column) }) continue
                // un errore lo vedono solo le formule: «evidenzia gli errori» è una di quelle
                if (value is FormulaError && r.condition.rule !is FormulaRule) continue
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
            val formulas = when (val rule = condition.rule) {
                is CompareRule -> rule.operands
                is FormulaRule -> listOf(rule.formula)
                else -> emptyList()
            }
            formulas.map { Parser.compileOrNull(it) ?: return@lazy null }
        }
        private val numbers: DoubleArray by lazy(LazyThreadSafetyMode.NONE) {
            val out = ArrayList<Double>()
            // intervalli uno sull'altro darebbero gli stessi numeri tante volte
            for (range in condition.ranges) if (out.size <= Sheet.MAX_CELLS) sheet.forEach(range) { row, column, i -> (value(sheet, i, index, row, column, calculator) as? Double)?.let { out += it } }
            out.toDoubleArray().also { it.sort() }
        }
        private val limits: List<Double?> by lazy(LazyThreadSafetyMode.NONE) {
            when (val rule = condition.rule) {
                is ScaleRule -> rule.points.map(::limit)
                // come Excel, una barra automatica parte da zero
                is BarRule -> listOf(limit(rule.low)?.let { if (rule.low.type == "min") minOf(0.0, it) else it }, limit(rule.high)?.let { if (rule.high.type == "max") maxOf(0.0, it) else it })
                is TopRule -> {
                    val count = (if (rule.percent) numbers.size * rule.count / 100 else rule.count).coerceIn(1, maxOf(1, numbers.size))
                    listOf(if (rule.lowest) numbers.getOrNull(count - 1) else numbers.getOrNull(numbers.size - count))
                }
                is AverageRule -> listOf(if (numbers.isEmpty()) null else numbers.average())
                else -> emptyList()
            }
        }

        /** Quante volte c'è ogni valore dell'intervallo; i testi senza badare a maiuscole e minuscole. */
        private val times: Map<Any, Int> by lazy(LazyThreadSafetyMode.NONE) {
            val out = HashMap<Any, Int>()
            for (range in condition.ranges) sheet.forEach(range) { row, column, i -> same(value(sheet, i, index, row, column, calculator))?.let { out[it] = (out[it] ?: 0) + 1 } }
            out
        }

        private fun same(value: Any?): Any? = if (value is String) value.lowercase().ifEmpty { null } else value

        fun css(row: Int, column: Int, value: Any?): String? = when (val rule = condition.rule) {
            is FormulaRule -> rule.part.css.takeIf { isTrue(row, column) }
            is TextRule -> rule.part.css.takeIf { matches(rule, if (value is Double || value is String) Values.text(value) else "") }
            is TopRule -> rule.part.css.takeIf { value is Double && limits[0]?.let { if (rule.lowest) value <= it else value >= it } == true }
            is AverageRule -> rule.part.css.takeIf { value is Double && limits[0]?.let { if (value == it) rule.equal else value > it == rule.above } == true }
            is RepeatRule -> rule.part.css.takeIf { same(value)?.let { times[it] == 1 == rule.unique } == true }
            is CompareRule -> rule.part.css.takeIf { matches(rule.operator, row, column, value) }
            is ScaleRule -> (value as? Double)?.let { scale(rule.points, it) }?.let { "background-color:$it;" }
            is BarRule -> (value as? Double)?.let { bar(it, rule.color) }
        }

        // i riferimenti senza $ sono scritti per la prima cella dell'intervallo
        private fun context(row: Int, column: Int) = condition.ranges.first().let { Context(calculator, index, row, column, row - it.firstRow, column - it.firstColumn) }

        private fun isTrue(row: Int, column: Int): Boolean = when (val result = operands?.firstOrNull()?.let { calculator.evaluate(it, context(row, column)) }) {
            is Boolean -> result
            is Double -> result != 0.0
            else -> false
        }

        private fun matches(rule: TextRule, text: String): Boolean = when (rule.kind) {
            "containsText" -> text.contains(rule.text, true)
            "notContainsText" -> !text.contains(rule.text, true)
            "beginsWith" -> text.startsWith(rule.text, true)
            else -> text.endsWith(rule.text, true)
        }

        private fun matches(operator: String, row: Int, column: Int, value: Any?): Boolean {
            val context = context(row, column)
            val against = operands?.map { calculator.evaluate(it, context) } ?: return false
            if (against.isEmpty() || against.any { it is FormulaError || it === Calculator.PENDING }) return false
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
            val n = point.value?.let { Values.parse(it) ?: Parser.compileOrNull(it)?.let { e -> calculator.evaluate(e, Context(calculator, index)) as? Double } } ?: return null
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
