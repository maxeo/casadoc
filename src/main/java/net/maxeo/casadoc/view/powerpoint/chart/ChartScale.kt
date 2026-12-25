package net.maxeo.casadoc.view.powerpoint.chart

import java.math.BigDecimal
import java.math.MathContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** La scala di un asse di numeri: estremi, passo delle tacche, e dove cade un valore (0 = inizio dell'asse, 1 = fine). */
internal class ChartScale private constructor(val min: Double, val max: Double, val step: Double, private val reversed: Boolean) {
    val ticks: List<Double> = (0..((max - min) / step + 1e-6).toInt().coerceAtMost(MAX_TICKS)).map { clean(min + it * step, step) }

    fun fraction(value: Double): Double {
        val f = (value - min) / (max - min)
        return if (reversed) 1 - f else f
    }

    /** Come [fraction], ma senza uscire dall'asse. */
    fun clamped(value: Double) = fraction(value).coerceIn(0.0, 1.0)

    fun holds(from: Double, to: Double): Boolean {
        val margin = (max - min) * 1e-9
        return from >= min - margin && to <= max + margin
    }

    companion object {
        private const val MAX_TICKS = 200

        /**
         * Gli estremi e il passo del file vincono; gli altri si ricavano dai dati, come fa Excel: barre e aree partono da zero,
         * le linee solo se il minimo non è vicino al massimo.
         */
        fun of(dataMin: Double, dataMax: Double, axis: ChartAxis?, length: Double, fontSize: Double, includeZero: Boolean): ChartScale {
            var min = dataMin
            var max = dataMax
            if (includeZero) {
                min = minOf(min, 0.0)
                max = maxOf(max, 0.0)
            } else if (min > 0 && min <= max * 5 / 6) min = 0.0
            if (max == min) {
                max = min + if (min == 0.0) 1.0 else abs(min) * 0.1
                if (min != 0.0 && !includeZero) min -= abs(min) * 0.1
            }
            val range = ((axis?.max ?: max) - (axis?.min ?: min)).coerceAtLeast(maxOf(abs(max), abs(min)) * 1e-9)
            val step = axis?.majorUnit?.takeIf { it > 0 && range / it <= MAX_TICKS } ?: niceStep(range, (length / maxOf(1.0, fontSize * 3.2)).coerceIn(2.0, 10.0))
            val from = axis?.min ?: (floor(nearly(min / step)) * step)
            var to = axis?.max ?: (ceil(nearly(max / step)) * step)
            if (to <= from) to = from + step
            return ChartScale(from, to, step, axis?.reversed ?: false)
        }

        /** Barre, linee e aree in pila al 100%: i valori sono frazioni. */
        fun percent(negative: Boolean, axis: ChartAxis?, length: Double): ChartScale {
            val min = axis?.min ?: if (negative) -1.0 else 0.0
            val max = (axis?.max ?: 1.0).let { if (it > min) it else min + 1 }
            val step = axis?.majorUnit?.takeIf { it > 0 && (max - min) / it <= MAX_TICKS } ?: niceStep(max - min, if (length > 220) 10.0 else 5.0)
            return ChartScale(min, max, step, axis?.reversed ?: false)
        }

        // un passo che finisce per 1, 2 o 5
        private fun niceStep(range: Double, ticks: Double): Double {
            val raw = maxOf(range, 1e-100) / ticks
            val power = 10.0.pow(floor(log10(raw)))
            val fraction = nearly(raw / power)
            return power * if (fraction <= 1) 1 else if (fraction <= 2) 2 else if (fraction <= 5) 5 else 10
        }

        // 2,9999999999 è 3
        private fun nearly(n: Double) = if (abs(n) < 1e9) Math.round(n * 1e9) / 1e9 else n

        private fun clean(value: Double, step: Double) = if (abs(value) < step * 1e-9) 0.0 else BigDecimal(value).round(MathContext(12)).toDouble()
    }
}
