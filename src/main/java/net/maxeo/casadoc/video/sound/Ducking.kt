package net.maxeo.casadoc.video.sound

import kotlin.math.pow

/**
 * Un guadagno lineare ogni [step] µs: il punto i vale per il centro della finestra i, cioè i·step + step/2. Fra due punti si va in linea
 * retta; fuori dalle finestre il guadagno è 1.
 */
class DuckCurve(val step: Long, val gains: FloatArray) {
    fun gainAt(us: Long): Float {
        if (gains.isEmpty() || us < 0 || us >= step * gains.size) return 1f
        val at = (us - step / 2).toDouble() / step
        if (at <= 0) return gains[0]
        val i = at.toInt()
        if (i >= gains.lastIndex) return gains.last()
        val f = (at - i).toFloat()
        return gains[i] + (gains[i + 1] - gains[i]) * f
    }

    companion object {
        val NONE = DuckCurve(VoiceMeter.STEP, FloatArray(0))
    }
}

/**
 * Dai livelli della voce di [VoiceMeter] la curva della musica di sottofondo: quando qualcuno parla scende di [depth] dB. La soglia è
 * relativa al rumore di fondo (il minimo dei livelli nei secondi intorno), così il fruscio da solo non la abbassa. La curva si calcola
 * sull'intero montaggio, quindi la discesa comincia un po' prima che la voce parta.
 */
object Ducking {
    /** Sopra il rumore di fondo di tanto si considera voce. */
    private const val MARGIN = 9f

    /** Sotto questo livello non è voce, anche se il fondo è silenzio. */
    private const val QUIETEST = -50f

    /** Cosa si prende per fondo quando intorno c'è solo silenzio digitale. */
    private const val DEFAULT_FLOOR = -65f

    fun curve(
        levels: FloatArray, step: Long = VoiceMeter.STEP, depth: Float = 14f,
        attack: Long = 150_000, release: Long = 600_000, around: Long = 3_000_000,
    ): DuckCurve {
        val n = levels.size
        if (n == 0) return DuckCurve(step, FloatArray(0))
        val voice = BooleanArray(n)
        val reach = (around / step).toInt()
        for (i in 0 until n) {
            var floor = Float.MAX_VALUE
            for (j in maxOf(0, i - reach)..minOf(n - 1, i + reach)) if (levels[j] > VoiceMeter.SILENCE + 30 && levels[j] < floor) floor = levels[j]
            if (floor == Float.MAX_VALUE) floor = DEFAULT_FLOOR
            voice[i] = levels[i] > maxOf(floor + MARGIN, QUIETEST)
        }
        // un colpo isolato non è voce; le pause brevi fra le sillabe sì
        runs(voice, true, (60_000 / step).toInt(), false)
        runs(voice, false, (300_000 / step).toInt(), true)
        // profondità in dB: scende in [attack] prima della voce e risale in [release] dopo
        val down = depth * step / attack
        val up = depth * step / release
        val dip = FloatArray(n) { if (voice[it]) depth else 0f }
        for (i in 1 until n) dip[i] = maxOf(dip[i], dip[i - 1] - up)
        for (i in n - 2 downTo 0) dip[i] = maxOf(dip[i], dip[i + 1] - down)
        return DuckCurve(step, FloatArray(n) { 10f.pow(-dip[it] / 20) })
    }

    /** I tratti di [value] più corti di [shortest] diventano [into]; quelli in cima e in fondo restano se sono del silenzio. */
    private fun runs(marks: BooleanArray, value: Boolean, shortest: Int, into: Boolean) {
        var i = 0
        while (i < marks.size) {
            if (marks[i] != value) {
                i++
                continue
            }
            var j = i
            while (j < marks.size && marks[j] == value) j++
            val edge = !value && (i == 0 || j == marks.size)
            if (j - i < shortest && !edge) marks.fill(into, i, j)
            i = j
        }
    }
}
