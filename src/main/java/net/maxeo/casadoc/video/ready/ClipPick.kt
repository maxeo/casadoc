package net.maxeo.casadoc.video.ready

/** Un fotogramma guardato all'istante [time] del file: quanto è netto (NaN se non si può dire) e quanta luce ha, da 0 a 1. */
data class Glance(val time: Long, val sharp: Float, val light: Float)

/** Che tratto di una ripresa prendere. */
object ClipPick {
    /** L'inizio e la fine di una ripresa di solito sono mossi: si lasciano fuori. */
    const val EDGE = 500_000L
    private const val STEP = 250_000L
    private const val DARK = 0.18f

    /** Da dove a dove di una ripresa lunga [length] si può prendere: senza i bordi, se resta abbastanza. */
    fun usable(length: Long): LongRange = if (length >= 2 * EDGE + ReadyVideo.LEAST) EDGE..(length - EDGE) else 0L..length

    /**
     * L'inizio di un tratto lungo [length] dentro [from]: il [rank]-esimo per qualità fra quelli che non si sovrappongono, ricominciando da capo se non
     * bastano. A pari qualità vince quello più vicino alla metà.
     */
    fun start(glances: List<Glance>, from: LongRange, length: Long, rank: Int): Long {
        val last = maxOf(from.first, from.last - length)
        val middle = (from.first + last) / 2
        if (last <= from.first) return from.first
        val sharpest = glances.maxOfOrNull { it.sharp.takeUnless(Float::isNaN) ?: 0f }?.takeIf { it > 0 } ?: 1f
        fun quality(g: Glance, before: Glance?): Float {
            val sharp = (g.sharp.takeUnless(Float::isNaN) ?: sharpest / 2) / sharpest
            val dark = if (g.light < DARK) (DARK - g.light) / DARK else 0f
            // un cambio brusco di luce fra due fotogrammi vicini è uno scossone o uno stacco
            val jolt = if (before == null) 0f else kotlin.math.abs(g.light - before.light)
            return sharp - 2 * dark - jolt
        }
        val scores = glances.mapIndexed { i, g -> g.time to quality(g, glances.getOrNull(i - 1)) }
        fun score(at: Long): Float {
            val inside = scores.filter { it.first >= at - STEP && it.first <= at + length + STEP }
            if (inside.isNotEmpty()) return inside.sumOf { it.second.toDouble() }.toFloat() / inside.size
            return scores.minByOrNull { kotlin.math.abs(it.first - at - length / 2) }?.second ?: 0f
        }
        val all = generateSequence(from.first) { if (it >= last) null else minOf(last, it + STEP) }.toList()
        val ranked = all.map { it to score(it) }.sortedWith(compareByDescending<Pair<Long, Float>> { it.second }.thenBy { kotlin.math.abs(it.first - middle) })
        val chosen = ArrayList<Long>()
        for ((at, _) in ranked) if (chosen.none { kotlin.math.abs(it - at) < length }) {
            chosen += at
            if (chosen.size > rank) break
        }
        return chosen[rank % chosen.size]
    }
}
