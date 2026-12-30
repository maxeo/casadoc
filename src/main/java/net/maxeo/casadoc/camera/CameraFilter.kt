package net.maxeo.casadoc.camera

import net.maxeo.casadoc.photoedit.Filter
import net.maxeo.casadoc.retouch.Mood
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectColors
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.Graded
import kotlin.math.abs

/**
 * Quello che si sceglie con la fotocamera: uno degli effetti [EffectKind.CAMERA], o con [EffectKind.GRADE] un filtro dell'editor di foto ([mood]).
 * [strength] è quanto si vede, da 0 a 1.
 */
internal data class CameraFilter(val kind: EffectKind, val mood: Mood? = null, val strength: Float = 1f) {
    constructor(mood: Mood) : this(EffectKind.GRADE, mood)

    init {
        require((kind == EffectKind.GRADE) == (mood != null))
    }

    /** A intensità zero è come non averlo scelto. */
    val visible get() = strength > 0

    /** Uno sfocato non è solo colori: nelle foto non si può fare. */
    val onPhotos get() = kind != EffectKind.BLUR

    fun same(other: CameraFilter?) = other != null && kind == other.kind && mood == other.mood

    /** Le regolazioni dell'editor di foto che fanno questo filtro. */
    val grade get() = listOfNotNull(mood?.let { Graded(Filter(it), strength) })

    /** L'effetto del progetto da [from] a [to]: la ripresa resta com'è. */
    fun effect(from: Long, to: Long) = if (mood == null) Effect(kind, from, to, strength) else Effect(kind, from, to, grade = grade)

    /** I colori in una matrice sola, come in [EffectColors]: per gli effetti sono i loro, per i filtri i più vicini che una matrice sa fare. */
    fun matrix(): FloatArray {
        val m = mood ?: return EffectColors.matrix(Effect(kind, 0, 0, strength))
        val full = near(m)
        val none = EffectColors.matrix(EffectKind.BLUR)
        return FloatArray(full.size) { none[it] + (full[it] - none[it]) * strength }
    }

    fun encode() = listOfNotNull(kind.name, mood?.name.orEmpty(), strength.toString()).joinToString("/")

    companion object {
        fun decode(text: String): CameraFilter? = runCatching {
            val parts = text.split('/')
            CameraFilter(EffectKind.valueOf(parts[0]), parts.getOrNull(1)?.takeIf { it.isNotEmpty() }?.let(Mood::valueOf), parts.getOrNull(2)?.toFloat()?.coerceIn(0f, 1f) ?: 1f)
        }.getOrNull()

        private val nearest = HashMap<Mood, FloatArray>()

        /** La matrice che sbaglia meno, ai minimi quadrati, su una griglia di colori dove i più spenti, che in una foto sono i più comuni, contano di più. */
        private fun near(mood: Mood): FloatArray = synchronized(nearest) {
            nearest.getOrPut(mood) {
                val n = 7
                // quattro equazioni, coi tre risultati in fila a destra
                val rows = Array(4) { DoubleArray(7) }
                for (i in 0 until n * n * n) {
                    val c = floatArrayOf(i % n / (n - 1f), i / n % n / (n - 1f), i / n / n / (n - 1f))
                    val weight = 1.0 / (.15 + c.max() - c.min())
                    val out = mood.apply(c.copyOf())
                    val x = doubleArrayOf(c[0].toDouble(), c[1].toDouble(), c[2].toDouble(), 1.0)
                    for (r in 0..3) {
                        for (k in 0..3) rows[r][k] += weight * x[r] * x[k]
                        for (k in 0..2) rows[r][4 + k] += weight * x[r] * out[k]
                    }
                }
                solve(rows)
                FloatArray(20).also { m ->
                    for (channel in 0..2) {
                        for (k in 0..2) m[channel * 5 + k] = rows[k][4 + channel].toFloat()
                        m[channel * 5 + 4] = (rows[3][4 + channel] * 255).toFloat()
                    }
                    m[18] = 1f
                }
            }
        }

        private fun solve(rows: Array<DoubleArray>) {
            for (i in rows.indices) {
                val best = (i until rows.size).maxBy { abs(rows[it][i]) }
                rows[i] = rows[best].also { rows[best] = rows[i] }
                val by = rows[i][i]
                for (k in rows[i].indices) rows[i][k] /= by
                for (r in rows.indices) if (r != i) {
                    val times = rows[r][i]
                    for (k in rows[r].indices) rows[r][k] -= times * rows[i][k]
                }
            }
        }
    }
}
