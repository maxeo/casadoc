package net.maxeo.casadoc.media

import kotlin.math.roundToInt

/** La velocità mentre si tiene il dito sul video: 2× e poi, trascinando, di più, di meno o all'indietro. */
object HoldSpeed {
    const val START = 2f

    /** Quanto si trascina, in dp, per passare alla velocità accanto. */
    private const val STEP = 28f

    // negative: all'indietro. Oltre 8× il lettore di Android in avanti non va
    private val SPEEDS = listOf(-10f, -5f, -3f, -2f, -1.5f, -1f, 0.25f, 0.5f, 0.75f, 1f, 1.1f, 1.25f, 1.5f, 1.75f, 2f, 2.1f, 2.25f, 2.5f, 3f, 4f, 5f, 6f, 8f)

    /** La velocità col dito a [dragged] dp da dove si era fermato, partendo da [start]: positivi a destra. */
    fun at(dragged: Float, start: Float = START): Float = SPEEDS[(SPEEDS.indexOf(start) + (dragged / STEP).roundToInt()).coerceIn(SPEEDS.indices)]
}
