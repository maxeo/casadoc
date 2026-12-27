package net.maxeo.casadoc.retouch

import kotlin.math.pow

/** I filtri già pronti: cambiano i colori di un punto per volta, da 0 a 1. */
enum class Mood {
    VIVID, WARM, COLD, GOLDEN, PASTEL, FADED, VINTAGE, CINEMA, DRAMA, NIGHT, SEPIA, MONO, NOIR, SILVER;

    fun apply(c: FloatArray): FloatArray = when (this) {
        VIVID -> c.contrast(0.35f).saturated(1.35f)
        WARM -> c.times(1.07f, 1.01f, 0.86f).contrast(0.12f).saturated(1.08f)
        COLD -> c.times(0.9f, 1f, 1.1f).contrast(0.15f)
        GOLDEN -> c.gamma(0.92f).toned(0.42f, 0.24f, 0.05f, 1f, 0.86f, 0.55f, 0.24f).saturated(1.12f)
        PASTEL -> c.gamma(0.8f).saturated(0.72f).between(0.12f, 1f)
        FADED -> c.contrast(-0.25f).saturated(0.8f).between(0.1f, 0.95f)
        VINTAGE -> c.contrast(0.2f).saturated(0.75f).toned(0.1f, 0.16f, 0.32f, 1f, 0.87f, 0.58f, 0.28f).between(0.06f, 0.97f)
        CINEMA -> c.contrast(0.35f).toned(0f, 0.32f, 0.4f, 1f, 0.62f, 0.34f, 0.24f).saturated(1.1f)
        DRAMA -> c.gamma(1.12f).contrast(0.85f).saturated(0.62f)
        NIGHT -> c.gamma(1.75f).times(0.72f, 0.86f, 1.18f).saturated(0.7f)
        SEPIA -> c.gray().contrast(0.1f).times(1.07f, 0.9f, 0.68f).between(0.03f, 1f)
        MONO -> c.gray().contrast(0.15f)
        NOIR -> c.gray().gamma(1.2f).contrast(1f).contrast(0.3f)
        SILVER -> c.gray().gamma(0.86f).contrast(0.35f).times(0.96f, 0.99f, 1.04f)
    }

    private companion object {
        fun light(c: FloatArray) = 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2]
        fun FloatArray.map(f: (Float) -> Float) = FloatArray(3) { f(this[it]).coerceIn(0f, 1f) }
        fun FloatArray.times(r: Float, g: Float, b: Float) = FloatArray(3) { (this[it] * (if (it == 0) r else if (it == 1) g else b)).coerceIn(0f, 1f) }
        fun FloatArray.gamma(v: Float) = map { it.pow(v) }
        fun FloatArray.between(low: Float, high: Float) = map { low + it * (high - low) }
        fun FloatArray.contrast(k: Float) = map { x -> if (k >= 0) x + (x * x * (3 - 2 * x) - x) * k else 0.5f + (x - 0.5f) * (1 + k) }
        fun FloatArray.saturated(k: Float) = light(this).let { l -> map { l + (it - l) * k } }
        fun FloatArray.gray() = light(this).let { l -> floatArrayOf(l, l, l) }

        /** Le ombre vanno verso il primo colore e le luci verso il secondo, per [k]. */
        fun FloatArray.toned(r0: Float, g0: Float, b0: Float, r1: Float, g1: Float, b1: Float, k: Float): FloatArray {
            val l = light(this)
            val to = floatArrayOf(r0 + (r1 - r0) * l, g0 + (g1 - g0) * l, b0 + (b1 - b0) * l)
            // la luce resta quella: cambia solo la tinta
            val by = l - light(to)
            return FloatArray(3) { (this[it] + (to[it] + by - this[it]) * k).coerceIn(0f, 1f) }
        }
    }
}
