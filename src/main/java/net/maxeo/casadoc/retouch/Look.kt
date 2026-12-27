package net.maxeo.casadoc.retouch

import kotlin.math.pow
import kotlin.math.roundToInt
import net.maxeo.casadoc.photoedit.ColorSteps
import net.maxeo.casadoc.photoedit.Filter

/** I colori di una foto: ogni valore va da -1 a 1, e 0 è com'era. Poi il filtro [mood], quanto dice [strength] da 0 a 1. */
data class Look(val light: Float = 0f, val contrast: Float = 0f, val saturation: Float = 0f, val warmth: Float = 0f, val mood: Mood? = null, val strength: Float = 1f) {
    /** Solo i cursori, senza il filtro. */
    val plain get() = light == 0f && contrast == 0f && saturation == 0f && warmth == 0f
    val filtered get() = mood != null && strength > 0
    val neutral get() = plain && !filtered
}

/**
 * I conti di [Look], uguali per l'anteprima e per la copia. Lavorano sui valori della foto nel suo spazio colore, senza convertirli. I punti
 * sono come li tiene una bitmap in memoria: rosso nel byte più basso, poi verde, blu e trasparenza, qui non moltiplicata.
 */
class LookTable(private val look: Look) {
    private val red = curve(1 + 0.22f * look.warmth)
    private val green = curve(1 + 0.03f * look.warmth)
    private val blue = curve(1 - 0.22f * look.warmth)
    private val cube = look.mood?.takeIf { look.filtered }?.let(::cubeOf)
    private val weight = (look.strength * 256).roundToInt()
    private val saturation = ((1 + look.saturation) * 1024).roundToInt()

    /** Calore, poi luce, poi contrasto: nero e bianco restano dove sono, così luce e contrasto non bruciano niente. */
    private fun curve(gain: Float) = IntArray(256) { i ->
        var x = (i / 255f * gain).coerceAtMost(1f)
        x = x.pow(2f.pow(-look.light * 1.3f))
        val soft = x * x * (3 - 2 * x)
        x = if (look.contrast >= 0) x + (soft - x) * look.contrast else 0.5f + (x - 0.5f) * (1 + look.contrast * 0.6f)
        (x * 255).roundToInt().coerceIn(0, 255)
    }

    fun apply(from: IntArray, to: IntArray = from, start: Int = 0, end: Int = from.size) {
        if (look.neutral) {
            if (from !== to) System.arraycopy(from, start, to, start, end - start)
            return
        }
        for (i in start until end) {
            val p = from[i]
            val r = red[p and 255]
            val g = green[p shr 8 and 255]
            val b = blue[p shr 16 and 255]
            // la luminosità resta, e un grigio resta grigio
            val grey = (r * 218 + g * 732 + b * 74 + 512) shr 10
            val c = clamp(grey + ((r - grey) * saturation + 512 shr 10)) or (clamp(grey + ((g - grey) * saturation + 512 shr 10)) shl 8) or
                (clamp(grey + ((b - grey) * saturation + 512 shr 10)) shl 16) or (p and -0x1000000)
            to[i] = if (cube == null) c else filtered(c)
        }
    }

    /** Fra gli otto colori più vicini del cubo, mescolati. */
    private fun filtered(c: Int): Int {
        val t = cube!!
        val n = ColorSteps.CUBE
        val r = (c and 255) * SCALE
        val g = (c shr 8 and 255) * SCALE
        val b = (c shr 16 and 255) * SCALE
        val ri = minOf(r.toInt(), n - 2)
        val gi = minOf(g.toInt(), n - 2)
        val bi = minOf(b.toInt(), n - 2)
        val rf = r - ri
        val gf = g - gi
        val bf = b - bi
        val at = ((bi * n + gi) * n + ri) * 3
        var out = c and -0x1000000
        for (k in 0..2) {
            fun line(from: Int) = t[from + k] + (t[from + k + 3] - t[from + k]) * rf
            val low = line(at).let { it + (line(at + n * 3) - it) * gf }
            val high = line(at + n * n * 3).let { it + (line(at + n * n * 3 + n * 3) - it) * gf }
            val v = ((low + (high - low) * bf) * 255 + 0.5f).toInt()
            val was = c shr k * 8 and 255
            out = out or (clamp(was + ((v - was) * weight + 128 shr 8)) shl k * 8)
        }
        return out
    }

    private companion object {
        const val SCALE = (ColorSteps.CUBE - 1) / 255f

        // un filtro si prova e si riprova: i suoi conti si fanno una volta
        private val cubes = java.util.concurrent.ConcurrentHashMap<Mood, FloatArray>()
        fun cubeOf(m: Mood) = cubes.getOrPut(m) { ColorSteps.of(Filter(m))!!.cube!! }
    }

    private fun clamp(v: Int) = if (v < 0) 0 else if (v > 255) 255 else v
}
