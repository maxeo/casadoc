package net.maxeo.casadoc.photoedit.xcf

import net.maxeo.casadoc.photoedit.Blend
import kotlin.math.pow
import kotlin.math.roundToInt

/** XCF, il formato di GIMP: elenchi di proprietà, e puntatori ai livelli e ai loro punti a riquadri di 64. */
internal object Xcf {
    const val SIDE = 64

    // le proprietà di immagini, livelli e maschere
    const val END = 0
    const val COLORMAP = 1
    const val OPACITY = 6
    const val MODE = 7
    const val VISIBLE = 8
    const val APPLY_MASK = 11
    const val OFFSETS = 15
    const val COMPRESSION = 17
    const val RESOLUTION = 19
    const val PARASITES = 21
    const val LOCK_CONTENT = 28
    const val GROUP = 29
    const val PATH = 30
    const val FLOAT_OPACITY = 33
    const val COMPOSITE_SPACE = 36
    const val BLEND_SPACE = 37

    const val PROFILE = "icc-profile"
    const val TEXT = "gimp-text-layer"

    const val THROUGH = 61

    /** Il modo di fondere col numero di GIMP con cui si scrive. */
    private val MODES = mapOf(
        Blend.NORMAL to 28, Blend.MULTIPLY to 30, Blend.SCREEN to 31, Blend.OVERLAY to 23, Blend.SOFT_LIGHT to 45, Blend.LIGHTEN to 36, Blend.DARKEN to 35, Blend.DIFFERENCE to 32, Blend.COLOR to 26, Blend.LUMINOSITY to 27, Blend.HUE to 24,
        Blend.SATURATION to 25, Blend.HARD_LIGHT to 44, Blend.DODGE to 42, Blend.BURN to 43, Blend.ADD to 33, Blend.LINEAR_BURN to 53, Blend.EXCLUSION to 52, Blend.SUBTRACT to 34, Blend.DIVIDE to 41, Blend.VIVID_LIGHT to 48,
        Blend.LINEAR_LIGHT to 50, Blend.PIN_LIGHT to 49, Blend.HARD_MIX to 51,
    )

    /** Quelli dei file vecchi. */
    private val OLD = mapOf(0 to Blend.NORMAL, 3 to Blend.MULTIPLY, 4 to Blend.SCREEN, 6 to Blend.DIFFERENCE, 7 to Blend.ADD, 8 to Blend.SUBTRACT, 9 to Blend.DARKEN, 10 to Blend.LIGHTEN, 15 to Blend.DIVIDE, 16 to Blend.DODGE, 17 to Blend.BURN, 18 to Blend.HARD_LIGHT)

    /** Quelli che qui si fanno con conti un po' diversi. */
    private val NEAR = mapOf(5 to Blend.OVERLAY, 11 to Blend.HUE, 12 to Blend.SATURATION, 13 to Blend.COLOR, 14 to Blend.LUMINOSITY, 19 to Blend.SOFT_LIGHT, 37 to Blend.HUE, 38 to Blend.SATURATION, 39 to Blend.COLOR, 40 to Blend.LUMINOSITY, 54 to Blend.DARKEN,
        55 to Blend.LIGHTEN, 56 to Blend.LUMINOSITY)
    private val ALMOST = setOf(24, 25, 26, 27, 45)

    fun mode(b: Blend) = MODES.getValue(b)

    /** Il modo di fondere [mode], e se è proprio quello. */
    fun blend(mode: Int): Pair<Blend, Boolean> {
        val b = MODES.entries.find { it.value == mode }?.key ?: OLD[mode]
        return if (b != null) b to (mode !in ALMOST) else (NEAR[mode] ?: Blend.NORMAL) to (mode == THROUGH)
    }

    /** Un valore da 0 a 1 di luce vera, come si scrive in sRGB. */
    fun shown(v: Float) = if (v <= 0.0031308f) v.coerceAtLeast(0f) * 12.92f else 1.055f * v.pow(1 / 2.4f) - 0.055f

    /** Un numero con la virgola scritto in 16 bit. */
    fun half(v: Int): Float {
        val e = v shr 10 and 31
        val m = v and 1023
        val x = if (e == 0) m / 1024f / 16384f else if (e == 31) 0f else Math.scalb(1 + m / 1024f, e - 15)
        return if (v and 0x8000 != 0) -x else x
    }

    fun byte(v: Float) = (v * 255).roundToInt().coerceIn(0, 255)
}
