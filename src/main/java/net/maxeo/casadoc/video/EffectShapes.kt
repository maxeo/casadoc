package net.maxeo.casadoc.video

import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Le misure degli effetti che non sono solo colori: le stesse per l'anteprima, l'esportazione e le miniature. Sono in proporzione all'immagine,
 * mai in pixel, perché l'anteprima è più piccola del video.
 */
internal object EffectShapes {
    /** Il raggio dello sfocato, in frazione della larghezza. */
    const val BLUR = 0.019f

    /** Il raggio dell'alone del bagliore, in frazione della larghezza. */
    const val GLOW = 0.045f

    /** Da quale distanza si confronta un punto coi vicini per la nitidezza, in frazione del lato corto. */
    const val NEAR = 1f / 800

    /** Dove sta l'immagine larga [picture] volte la sua altezza in un fotogramma di forma [frame]: sinistra, alto, destra, basso, da 0 a 1. */
    fun part(picture: Float, frame: Float): FloatArray {
        val w = minOf(1f, picture / frame)
        val h = minOf(1f, frame / picture)
        return floatArrayOf((1 - w) / 2, (1 - h) / 2, (1 + w) / 2, (1 + h) / 2)
    }

    /** I quadretti del mosaico in larghezza e in altezza: con più intensità sono meno, e più grandi. */
    fun mosaic(picture: Float, amount: Float): Pair<Int, Int> = grid(picture, 1 / (.012f + .1f * amount * amount))

    /** I granelli della grana. */
    fun grain(picture: Float): Pair<Int, Int> = grid(picture, 480f)

    private fun grid(picture: Float, short: Float) =
        (short * maxOf(1f, picture)).roundToInt().coerceAtLeast(1) to (short / minOf(1f, picture)).roundToInt().coerceAtLeast(1)

    /**
     * Quale disegno della grana all'istante [fileTime]: ne cambia ventiquattro al secondo e dipende solo dal tempo, così l'anteprima e il video
     * esportato hanno lo stesso. Il piccolo anticipo tiene i cambi lontani dagli istanti dei fotogrammi, che possono essere arrotondati di un microsecondo.
     */
    fun grainPattern(fileTime: Long): Int = (Math.floorMod((fileTime + 8_000) * 24 / 1_000_000, 1024L)).toInt()

    /** Per togliere un colore: da quale distanza un punto resta, in quanto spazio sfuma, il riflesso, e quanto conta la luminosità. */
    fun key(key: ColorKey): FloatArray {
        val r = (key.color shr 16 and 255) / 255f
        val g = (key.color shr 8 and 255) / 255f
        val b = (key.color and 255) / 255f
        val mean = (r + g + b) / 3
        val vivid = sqrt((r - mean) * (r - mean) + (g - mean) * (g - mean) + (b - mean) * (b - mean))
        // un colore spento, come un muro bianco, si riconosce solo dalla luce; uno vivo resta lui anche in ombra
        val light = 1 - ((vivid - .05f) / .2f).coerceIn(0f, 1f) * .85f
        // la tolleranza si misura sulla vivacità del colore: quella di partenza ne toglie le ombre ma non arriva ai grigi né alle tinte vicine
        val tint = hypot(-.1146f * r - .3854f * g + .5f * b, .5f * r - .4542f * g - .0458f * b)
        val reach = .5f * light + 1.2f * tint * (1 - light)
        val from = key.tolerance * reach
        return floatArrayOf(from, .01f + key.softness * reach, key.spill, light)
    }

    /** Le regolazioni con cui un effetto comincia: a metà, così si può andare in tutti e due i versi; i vecchi restano pieni. */
    fun first(kind: EffectKind) = Effect(kind, 0, 0, if (kind in EffectKind.CAMERA || kind == EffectKind.COLOR || kind == EffectKind.KEY) 1f else .5f)
}
