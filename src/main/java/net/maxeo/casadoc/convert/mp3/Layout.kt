// Da go-mp3 (https://github.com/tphakala/go-mp3, commit 79f7272), MIT, Copyright (c) 2026 Tomi P. Hakala. Portato da Go a Kotlin.
package net.maxeo.casadoc.convert.mp3

import kotlin.math.atan
import kotlin.math.floor
import kotlin.math.ln

internal const val LINES = 576          // righe di un granulo
internal const val FRAME = 2 * LINES    // campioni di un fotogramma
internal const val LONG = 0
internal const val START = 1
internal const val SHORT = 2
internal const val STOP = 3

/** Nell'ordine del campo «sampling_frequency» della norma: la posizione è l'indice usato da tutte le tabelle. */
internal val RATES = intArrayOf(44100, 48000, 32000)
internal val BITRATES = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)

private val LONG_WIDTHS = arrayOf(
    intArrayOf(4, 4, 4, 4, 4, 4, 6, 6, 8, 8, 10, 12, 16, 20, 24, 28, 34, 42, 50, 54, 76, 158),
    intArrayOf(4, 4, 4, 4, 4, 4, 6, 6, 6, 8, 10, 12, 16, 18, 22, 28, 34, 40, 46, 54, 54, 192),
    intArrayOf(4, 4, 4, 4, 4, 4, 6, 6, 8, 10, 12, 16, 20, 24, 30, 38, 46, 56, 68, 84, 102, 26),
)
private val SHORT_WIDTHS = arrayOf(
    intArrayOf(4, 4, 4, 4, 6, 8, 10, 12, 14, 18, 22, 30, 56),
    intArrayOf(4, 4, 4, 4, 6, 6, 10, 12, 14, 16, 20, 26, 66),
    intArrayOf(4, 4, 4, 4, 6, 8, 12, 16, 20, 26, 34, 42, 12),
)

/** Scala Bark di Zwicker. */
internal fun bark(hz: Double) = 13 * atan(0.00076 * hz) + 3.5 * atan((hz / 7500) * (hz / 7500))

/** Le bande di un granulo nell'ordine in cui si scrivono: 22 per i blocchi lunghi, 13 per 3 finestre per i corti. */
internal class BandLayout private constructor(rate: Int, val short: Boolean) {
    /** Larghezze della norma, una per banda anche nei blocchi corti. */
    val base = if (short) SHORT_WIDTHS[rate] else LONG_WIDTHS[rate]
    private val windows = if (short) 3 else 1
    val bands = base.size * windows
    /** Bande con un fattore di scala; le prime [lowEnd] usano il campo più largo. */
    val scaled = bands - windows
    val lowEnd = if (short) 18 else 11
    val width = IntArray(bands) { base[it / windows] }
    /** La parte dell'obiettivo di rumore che dipende solo dalla banda: metà dei log2 di righe per Bark e di righe. */
    val halfTarget = DoubleArray(bands)

    init {
        val hz = RATES[rate] / 2.0 * windows / LINES
        var line = 0
        for (s in 0 until base.size - 1) {
            val w = base[s].toDouble()
            val span = bark((line + w) * hz) - bark(line * hz)
            for (i in 0 until windows) halfTarget[s * windows + i] = (ln(windows * w / span) + ln(w)) / ln(2.0) / 2
            line += base[s]
        }
    }

    /** Il fattore di scala più grande che la banda può trasmettere. */
    fun cap(band: Int) = if (band < lowEnd) 15 else if (band < scaled) 7 else 0

    companion object {
        private val long = Array(3) { BandLayout(it, false) }
        private val short = Array(3) { BandLayout(it, true) }
        fun of(blockType: Int, rate: Int) = if (blockType == SHORT) short[rate] else long[rate]
    }
}

private val EXP2 = doubleArrayOf(
    1.0, 0.6931471805599453, 0.24022650695910072, 0.05550410866482158, 0.009618129107628477, 0.0013333558146428443, 0.0001540353039338161,
    1.5252733804059841e-05, 1.321548679014431e-06, 1.01780860092397e-07, 7.054911620801123e-09, 4.4455382718708116e-10, 2.5678435993488206e-11,
    1.3691488853904128e-12, 6.778726354822545e-14,
)
internal val LOG2 = doubleArrayOf(
    1.4426950216293335, -0.7213395237922668, 0.48067888617515564, -0.3582990765571594, 0.27522119879722595, -0.1962389498949051, 0.11183207482099533,
    -0.04194501042366028, 0.0073954020626842976,
)

/** 2^x con un polinomio: dà gli stessi bit su ogni telefono, le funzioni di sistema no. */
internal fun exp2(x: Double): Double {
    val k = floor(x + 0.5).toInt()
    val f = x - k
    var p = EXP2.last()
    for (i in EXP2.size - 2 downTo 0) p = p * f + EXP2[i]
    return Math.scalb(p, k)
}

/** log2(x) per x positivo e normale, con un polinomio. */
internal fun log2(x: Double): Double {
    val e = Math.getExponent(x)
    val y = Math.scalb(x, -e) - 1
    var p = LOG2.last()
    for (i in LOG2.size - 2 downTo 0) p = p * y + LOG2[i]
    return e + p * y
}
