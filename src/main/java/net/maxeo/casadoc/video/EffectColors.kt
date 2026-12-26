package net.maxeo.casadoc.video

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
        // La sfocatura agisce sui pixel vicini, senza modificare i colori.
        EffectKind.BLUR -> floatArrayOf(
            1f, 0f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )
    }
}
