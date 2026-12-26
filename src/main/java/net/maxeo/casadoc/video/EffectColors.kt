package net.maxeo.casadoc.video

import kotlin.math.pow

/** Matrici RGBA 4×5 per anteprima e montaggio. Ultima colonna in unità 0–255. */
object EffectColors {
    const val BLUR_RADIUS = 3f

    fun matrix(kind: EffectKind): FloatArray = when (kind) {
        EffectKind.GRAY -> floatArrayOf(
            .213f, .715f, .072f, 0f, 0f,
            .213f, .715f, .072f, 0f, 0f,
            .213f, .715f, .072f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )
        EffectKind.SEPIA -> floatArrayOf(
            .4537f, .6921f, .1701f, 0f, 0f,
            .3141f, .7174f, .1512f, 0f, 0f,
            .2448f, .4806f, .2179f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )
        EffectKind.BRIGHTER -> floatArrayOf(
            1.44f, 0f, 0f, 0f, 12.75f,
            0f, 1.44f, 0f, 0f, 12.75f,
            0f, 0f, 1.44f, 0f, 12.75f,
            0f, 0f, 0f, 1f, 0f,
        )
        EffectKind.VIVID -> floatArrayOf(
            1.787f, -.715f, -.072f, 0f, 0f,
            -.213f, 1.285f, -.072f, 0f, 0f,
            -.213f, -.715f, 1.928f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )
        // Contrasto 1,25, saturazione 0,75 e seppia 0,25, in quest’ordine.
        EffectKind.FILM -> floatArrayOf(
            .867638f, .423279f, .068771f, 0f, -34.672f,
            .151737f, 1.098683f, .063017f, 0f, -33.493f,
            .129264f, .345075f, .755974f, 0f, -31.373f,
            0f, 0f, 0f, 1f, 0f,
        )
        // Gli altri agiscono sui pixel vicini, senza modificare i colori, o hanno le loro regolazioni.
        else -> floatArrayOf(
            1f, 0f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )
    }

    /** La matrice di [effect], con la sua intensità; a intensità piena è proprio quella di [matrix]. */
    fun matrix(effect: Effect): FloatArray {
        val full = if (effect.kind == EffectKind.COLOR) matrix(effect.tuning) else matrix(effect.kind)
        if (effect.amount == 1f) return full
        val none = matrix(EffectKind.BLUR)
        return FloatArray(full.size) { none[it] + (full[it] - none[it]) * effect.amount }
    }

    /** Calore, luminosità, contrasto attorno al grigio medio e saturazione, in quest'ordine. */
    fun matrix(t: ColorTuning): FloatArray {
        val light = 2f.pow(t.brightness * .8f)
        val contrast = if (t.contrast > 0) 1 + t.contrast else 1 + t.contrast * .7f
        val gains = floatArrayOf(1 + .18f * t.warmth, 1 + .02f * t.warmth, 1 - .22f * t.warmth).map { it * light * contrast }
        val shift = 127.5f * (1 - contrast)
        val saturation = 1 + t.saturation
        val weights = floatArrayOf(.213f, .715f, .072f)
        val m = FloatArray(20)
        for (row in 0..2) {
            for (column in 0..2) m[row * 5 + column] = (weights[column] * (1 - saturation) + if (row == column) saturation else 0f) * gains[column]
            // i pesi sommano a uno: sui grigi la saturazione non fa niente
            m[row * 5 + 4] = shift
        }
        m[18] = 1f
        return m
    }
}
