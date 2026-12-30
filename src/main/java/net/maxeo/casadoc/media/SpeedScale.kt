package net.maxeo.casadoc.media

import kotlin.math.abs

/**
 * Le velocità che un lettore sa tenere, da [min] a [max]: ogni 0,05 fino a 2×, dove si sceglie più spesso, e poi ogni 0,25. Il cursore dà
 * a ognuna lo stesso spazio, così quello fra 0,5× e 2× è più della metà.
 */
class SpeedScale(min: Float, val max: Float, choices: List<Float> = listOf(1f, 1.25f, 1.5f, 2f, 3f)) {
    // in centesimi: sommando 0,05 i decimali si sporcherebbero
    private val hundredths = (hundred(min)..minOf(FINE, hundred(max)) step 5) + (FINE + 25..hundred(max) step 25)
    val stops: List<Float> = hundredths.map { it / 100f }

    /** Quelle pronte; la massima c'è se va oltre. */
    val ready: List<Float> = (choices.filter { it <= max } + max).distinct()

    /** Il posto sulla scala della velocità più vicina a [speed]. */
    fun indexOf(speed: Float): Int = stops.indices.minBy { abs(stops[it] - speed) }

    /** La prima dopo [speed], o prima se [by] è negativo; agli estremi resta lì. */
    fun next(speed: Float, by: Int): Float = stops[(indexOf(speed) + by).coerceIn(stops.indices)]

    companion object {
        private const val FINE = 200
        private fun hundred(x: Float) = Math.round(x * 100)

        /** La voce e le registrazioni. */
        val VOICE = SpeedScale(0.75f, 5f)
        /** I file audio. */
        val SOUND = SpeedScale(0.25f, 5f)
        val VIDEO = SpeedScale(0.25f, 3f)

        /** Un pezzo del montaggio, che può andare fino a [fastest]: almeno 1, se no non resterebbe niente da scegliere. */
        fun montage(fastest: Float) = SpeedScale(0.25f, (if (fastest >= 2) hundred(fastest) / 25 * 25 else hundred(fastest) / 5 * 5).coerceIn(100, 400) / 100f, listOf(.25f, .5f, 1f, 2f, 4f))
    }
}
