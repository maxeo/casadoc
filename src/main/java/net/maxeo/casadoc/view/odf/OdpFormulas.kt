package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.view.ooxml.XmlNode
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Le formule (`draw:equation`) di una forma: si calcolano quando servono e una volta sola. [constants] sono i nomi che dipendono
 * dalla forma (`left`, `logwidth`…). Quello che non si capisce, o che richiama sé stesso, vale zero.
 */
internal class OdpFormulas(geometry: XmlNode, private val constants: Map<String, Double>) {
    private val formulas = geometry.children("equation").associate { it["name"].orEmpty() to it["formula"].orEmpty() }
    private val modifiers = geometry["modifiers"].orEmpty().trim().split(' ', ',').filter { it.isNotEmpty() }.map { it.toDoubleOrNull() ?: 0.0 }
    private val values = HashMap<String, Double>()
    private var depth = 0

    /** Il valore di una formula, di un modificatore (`$0`) o di un numero, come si scrivono nei tracciati. */
    fun value(token: String): Double = when (token.firstOrNull()) {
        '?' -> named(token.drop(1))
        '$' -> modifiers.getOrNull(token.drop(1).toIntOrNull() ?: -1) ?: 0.0
        else -> token.toDoubleOrNull() ?: constants[token] ?: 0.0
    }.let { if (it.isFinite()) it else 0.0 }

    private fun named(name: String): Double {
        values[name]?.let { return it }
        // intanto zero: così un giro si ferma
        values[name] = 0.0
        if (depth >= MAX_DEPTH) return 0.0
        depth++
        val result = Parser(formulas[name] ?: "0").sum()
        depth--
        return result.also { values[name] = it }
    }

    private inner class Parser(private val s: String) {
        private var at = 0
        private var nested = 0

        private fun peek(): Char? {
            while (at < s.length && s[at].isWhitespace()) at++
            return s.getOrNull(at)
        }

        private fun take(c: Char) = (peek() == c).also { if (it) at++ }

        fun sum(): Double {
            var left = product()
            while (true) left = if (take('+')) left + product() else if (take('-')) left - product() else return left
        }

        private fun product(): Double {
            var left = factor()
            while (true) left = if (take('*')) left * factor() else if (take('/')) factor().let { if (it == 0.0) 0.0 else left / it } else return left
        }

        private fun factor(): Double {
            var sign = 1
            while (true) if (take('-')) sign = -sign else if (!take('+')) break
            return sign * atom()
        }

        private fun atom(): Double {
            val c = peek() ?: return 0.0
            if (++nested > MAX_DEPTH) {
                at = s.length
                return 0.0
            }
            if (take('(')) return sum().also { take(')') }
            val from = at
            if (c == '?' || c == '$') {
                at++
                while (at < s.length && (s[at].isLetterOrDigit() || s[at] == '_')) at++
                return value(s.substring(from, at))
            }
            if (c.isDigit() || c == '.') {
                while (at < s.length && (s[at].isDigit() || s[at] == '.' || s[at] in "eE" || s[at] in "+-" && s[at - 1] in "eE")) at++
                return s.substring(from, at).toDoubleOrNull() ?: 0.0
            }
            while (at < s.length && s[at].isLetterOrDigit()) at++
            if (at == from) {
                at = s.length
                return 0.0
            }
            val name = s.substring(from, at)
            if (!take('(')) return if (name == "pi") Math.PI else constants[name] ?: 0.0
            val a = arrayListOf(sum())
            while (take(',')) a += sum()
            take(')')
            val x = a[0]
            val y = a.getOrElse(1) { 0.0 }
            return when (name) {
                "abs" -> abs(x)
                "sqrt" -> sqrt(max(0.0, x))
                "sin" -> sin(x)
                "cos" -> cos(x)
                "tan" -> tan(x)
                "atan" -> atan(x)
                "atan2" -> atan2(x, y)
                "min" -> min(x, y)
                "max" -> max(x, y)
                "if" -> if (x > 0) y else a.getOrElse(2) { 0.0 }
                else -> 0.0
            }
        }
    }

    private companion object {
        const val MAX_DEPTH = 300
    }
}
