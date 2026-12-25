package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.view.powerpoint.Rgb

/** Misure, angoli e colori come li scrive OpenDocument. */
internal object OdfUnits {
    private val LENGTH = Regex("(-?[0-9]*\\.?[0-9]+(?:[eE][-+]?[0-9]+)?)(cm|mm|in|pt|pc|px)?")
    private const val MAX = 1_000_000.0

    /** In pixel, anche negativa; un numero senza unità vale pixel. */
    fun px(length: String?): Double? {
        val (number, unit) = LENGTH.matchEntire(length?.trim() ?: return null)?.destructured ?: return null
        return number.toDoubleOrNull()?.times(
            when (unit) {
                "cm" -> 96 / 2.54
                "mm" -> 96 / 25.4
                "in" -> 96.0
                "pt" -> 96.0 / 72
                "pc" -> 16.0
                else -> 1.0
            }
        )?.takeIf { it in -MAX..MAX }
    }

    fun pt(length: String?): Double? = px(length)?.times(0.75)

    /** `80%` come 0,8. */
    fun percent(value: String?): Double? = value?.trim()?.takeIf { it.endsWith("%") }?.dropLast(1)?.toDoubleOrNull()?.div(100)?.takeIf { it.isFinite() }

    /** Un angolo in gradi: quelli delle sfumature, senza unità, sono in decimi di grado. */
    fun gradientAngle(value: String?): Double {
        val v = value?.trim() ?: return 0.0
        fun number(unit: String) = v.removeSuffix(unit).toDoubleOrNull() ?: 0.0
        return when {
            v.endsWith("grad") -> number("grad") * 0.9
            v.endsWith("rad") -> Math.toDegrees(number("rad"))
            v.endsWith("deg") -> number("deg")
            else -> number("") / 10
        }.takeIf { it.isFinite() } ?: 0.0
    }

    /** Un colore CSS da `#rrggbb`; null se è altro. */
    fun color(value: String?, opacity: Double = 1.0): String? = value?.takeIf { it.startsWith("#") }?.let(Rgb::parse)?.css(opacity.coerceIn(0.0, 1.0))
}
