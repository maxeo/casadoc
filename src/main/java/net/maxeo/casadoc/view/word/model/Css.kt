package net.maxeo.casadoc.view.word.model

import net.maxeo.casadoc.view.Html
import kotlin.math.max

/** I valori degli stili: quello che viene da un file entra in un CSS solo passando da qui. */
object Css {
    fun number(n: Double): String = Html.number(Math.round(n * 100) / 100.0)

    fun px(n: Double): String = number(n) + "px"

    /** Un colore scritto come sei cifre esadecimali; null se non lo è. */
    fun hex(value: String?): String? = value?.takeIf { v -> v.length == 6 && v.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } }?.let { "#" + it.lowercase() }

    /** Un colore [hex] trasparente: [opacity] va da 0 a 1. */
    fun faded(hex: String, opacity: Double?): String = if (opacity == null || opacity >= 1 || hex.length != 7) hex else hex + "%02x".format((opacity.coerceAtLeast(0.0) * 255).toInt())

    /** Un bordo; [style] è solid, double, dotted o dashed. */
    fun border(width: Double, style: String, color: String): String = "${px(max(if (style == "double") 3.0 else 1.0, width))} $style $color"

    /** Le famiglie da provare per un carattere: il suo nome, poi uno del telefono che gli somigli. */
    fun family(font: String): String = "'${fontName(font)}',${generic(font)}"

    fun fontName(font: String): String = font.filter { it.isLetterOrDigit() || it in " -_." }.trim()

    private fun generic(font: String): String = when {
        MONOSPACE.any { font.contains(it, true) } -> "monospace"
        !font.contains("Sans", true) && SERIF.any { font.contains(it, true) } -> "serif"
        else -> "sans-serif"
    }

    private val MONOSPACE = listOf("Courier", "Consolas", "Mono")
    private val SERIF = listOf("Times", "Georgia", "Cambria", "Garamond", "Palatino", "Book", "Serif")
}
