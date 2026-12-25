package net.maxeo.casadoc.view.xps

import net.maxeo.casadoc.view.Html.number
import kotlin.math.pow
import kotlin.math.roundToInt

/** Un colore con la sua trasparenza. */
internal class Paint(val color: String, val opacity: Double)

internal object XpsColors {
    fun parse(s: String?): Paint? {
        val t = s?.trim() ?: return null
        return when {
            t.startsWith("#") -> hex(t.drop(1))
            t.startsWith("sc#") -> XpsGeometry.numbers(t.drop(3)).let { n ->
                when (n.size) {
                    3 -> linear(1.0, n)
                    4 -> linear(n[0], n.drop(1))
                    else -> null
                }
            }
            // colori con un profilo: si usano i componenti così come sono
            t.startsWith("ContextColor") -> XpsGeometry.numbers(t.substringAfter("ContextColor").trim().substringAfter(' ', "")).let { n ->
                when (n.size) {
                    2 -> rgb(n[0], n[1], n[1], n[1])
                    4 -> rgb(n[0], n[1], n[2], n[3])
                    5 -> rgb(n[0], (1 - n[1]) * (1 - n[4]), (1 - n[2]) * (1 - n[4]), (1 - n[3]) * (1 - n[4]))
                    else -> null
                }
            }
            else -> null
        }
    }

    private fun hex(h: String): Paint? {
        if (h.any { Character.digit(it, 16) < 0 }) return null
        val full = if (h.length <= 4) h.map { "$it$it" }.joinToString("") else h
        return when (full.length) {
            6 -> Paint("#$full", 1.0)
            8 -> Paint("#${full.drop(2)}", full.take(2).toInt(16) / 255.0)
            else -> null
        }
    }

    private fun linear(a: Double, c: List<Double>): Paint {
        val (r, g, b) = c.map { v -> if (v <= 0.0031308) v * 12.92 else 1.055 * v.pow(1 / 2.4) - 0.055 }
        return rgb(a, r, g, b)
    }

    private fun rgb(a: Double, r: Double, g: Double, b: Double) = Paint("rgb(${byte(r)} ${byte(g)} ${byte(b)})", a.coerceIn(0.0, 1.0))

    private fun byte(v: Double) = (v.coerceIn(0.0, 1.0) * 255).roundToInt()

    /** L'attributo [name] solo se non è pieno. */
    fun opacity(name: String, value: Double) = if (value >= 1) "" else " $name=\"${number(maxOf(0.0, value))}\""
}
