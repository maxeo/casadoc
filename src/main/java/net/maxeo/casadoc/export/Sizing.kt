package net.maxeo.casadoc.export

import kotlin.math.roundToInt

/** Perché una misura non va, da dire sotto il campo. */
enum class SizeProblem { EMPTY, FORMAT, MEMORY }

/**
 * Larghezza, altezza e percentuale di un'immagine di [ofWidth] × [ofHeight] punti, legate fra loro finché [locked]. Un lato a zero è un campo
 * vuoto o scritto male.
 */
data class Sizing(val ofWidth: Int, val ofHeight: Int, val width: Int = ofWidth, val height: Int = ofHeight, val locked: Boolean = true) {
    val same get() = width == ofWidth && height == ofHeight
    val enlarged get() = width > ofWidth || height > ofHeight
    /** La larghezza rispetto a quella di partenza, in centesimi. */
    val percent get() = (width * 100.0 / ofWidth).roundToInt()

    private fun other(value: Int, from: Int, to: Int) = if (value <= 0) 0 else (value.toDouble() * to / from).roundToInt().coerceAtLeast(1)

    fun width(value: Int) = copy(width = value.coerceAtLeast(0), height = if (locked) other(value, ofWidth, ofHeight) else height)
    fun height(value: Int) = copy(height = value.coerceAtLeast(0), width = if (locked) other(value, ofHeight, ofWidth) else width)

    /** La percentuale vale per tutti e due i lati, anche a lucchetto aperto. */
    fun percent(value: Int): Sizing {
        fun side(of: Int) = if (value <= 0) 0 else (of * value / 100.0).roundToInt().coerceAtLeast(1)
        return copy(width = side(ofWidth), height = side(ofHeight))
    }

    /** Il lato lungo di [side] punti, con le proporzioni di partenza. */
    fun longSide(side: Int): Sizing {
        val s = side.toDouble() / maxOf(ofWidth, ofHeight)
        return copy(width = (ofWidth * s).roundToInt().coerceAtLeast(1), height = (ofHeight * s).roundToInt().coerceAtLeast(1))
    }

    fun original() = copy(width = ofWidth, height = ofHeight)

    /** Richiudendo si torna alle proporzioni di partenza, tenendo la larghezza. */
    fun lock(on: Boolean) = if (on) copy(locked = true).width(width) else copy(locked = false)

    /** [longest] è il lato massimo del formato, [points] quanti punti stanno in memoria. L'immagine com'è passa sempre dalla memoria. */
    fun problem(longest: Int, points: Long): SizeProblem? = when {
        width <= 0 || height <= 0 -> SizeProblem.EMPTY
        width > longest || height > longest -> SizeProblem.FORMAT
        !same && width.toLong() * height > maxOf(points, ofWidth.toLong() * ofHeight) -> SizeProblem.MEMORY
        else -> null
    }

    companion object {
        /** Le misure pronte che hanno senso per questa immagine: i lati lunghi più piccoli di lei. */
        fun sides(width: Int, height: Int) = listOf(4096, 2048, 1280).filter { it < maxOf(width, height) }

        /** Quanti centimetri viene stampato un lato. */
        fun centimeters(points: Int, dpi: Int) = points * 2.54 / dpi
    }
}
