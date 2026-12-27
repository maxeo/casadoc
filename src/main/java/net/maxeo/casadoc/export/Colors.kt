package net.maxeo.casadoc.export

import net.maxeo.casadoc.convert.media.Palette
import net.maxeo.casadoc.retouch.StripWriter

/**
 * I colori di un'immagine a pochi colori (rosso nel byte alto, come 0xRRGGBB). Se quelli veri ci stanno tutti restano i loro, se no si scelgono
 * con la divisione a metà delle GIF. [clear] dice se c'è anche il trasparente, che prende il primo posto.
 */
class FewColors internal constructor(val colors: IntArray, val clear: Boolean) {
    // il colore più vicino a ognuno di quelli chiesti, cercato una volta
    private val near = HashMap<Int, Int>()

    /** Quante voci ha la tavolozza del file, trasparente compreso. */
    val size get() = colors.size + if (clear) 1 else 0

    internal fun indexOf(rgb: Int): Int = near.getOrPut(rgb) {
        var best = 0
        var least = Int.MAX_VALUE
        for (i in colors.indices) {
            val r = (rgb shr 16 and 255) - (colors[i] shr 16 and 255)
            val g = (rgb shr 8 and 255) - (colors[i] shr 8 and 255)
            val b = (rgb and 255) - (colors[i] and 255)
            val d = r * r * 3 + g * g * 6 + b * b
            if (d < least) {
                least = d
                best = i
            }
        }
        best
    }

    /** Il primo giro sull'immagine: si contano i colori. */
    class Count(private val width: Int, private val transparent: Boolean, private val edge: Int) : StripWriter {
        private val counter = Palette.Counter()
        private var exact: HashSet<Int>? = HashSet()
        private var clear = false
        private val row = IntArray(width)

        override fun rows(pixels: IntArray, count: Int) {
            for (y in 0 until count) {
                var n = 0
                for (x in 0 until width) {
                    val c = solid(pixels[y * width + x], transparent, edge)
                    if (c < 0) clear = true else {
                        row[n++] = c
                        exact?.let {
                            it.add(c)
                            if (it.size > 256) exact = null
                        }
                    }
                }
                counter.add(if (n == width) row else row.copyOf(n))
            }
        }

        override fun finish() = Unit

        /** Al massimo [most] voci, da 2 a 256. */
        fun colors(most: Int): FewColors {
            val room = (most.coerceIn(2, 256) - if (clear) 1 else 0).coerceAtLeast(1)
            val found = exact
            val picked = if (found != null && found.size <= room) found.sorted().toIntArray() else counter.palette(room).colors
            return FewColors(if (picked.isEmpty()) intArrayOf(0) else picked, clear)
        }
    }

    /** Il secondo giro: ogni punto diventa un indice. Le differenze si spargono sui vicini per [dither] centesimi. */
    internal class Indexer(private val width: Int, private val palette: FewColors, private val edge: Int, private val dither: Int) {
        private var here = IntArray((width + 2) * 3)
        private var under = IntArray((width + 2) * 3)
        val indices = ByteArray(width)

        fun row(pixels: IntArray, at: Int) {
            val shift = if (palette.clear) 1 else 0
            for (x in 0 until width) {
                val c = solid(pixels[at + x], palette.clear, edge)
                if (c < 0) {
                    indices[x] = 0
                    continue
                }
                val e = (x + 1) * 3
                val r = ((c shr 16 and 255) + here[e] / 16).coerceIn(0, 255)
                val g = ((c shr 8 and 255) + here[e + 1] / 16).coerceIn(0, 255)
                val b = ((c and 255) + here[e + 2] / 16).coerceIn(0, 255)
                val i = palette.indexOf(r shl 16 or (g shl 8) or b)
                indices[x] = (i + shift).toByte()
                val to = palette.colors[i]
                spread(e, 0, r - (to shr 16 and 255))
                spread(e, 1, g - (to shr 8 and 255))
                spread(e, 2, b - (to and 255))
            }
            here = under.also { under = here }
            under.fill(0)
        }

        private fun spread(e: Int, channel: Int, error: Int) {
            val v = error * dither / 100
            here[e + 3 + channel] += v * 7
            under[e - 3 + channel] += v * 3
            under[e + channel] += v * 5
            under[e + 3 + channel] += v
        }
    }

    internal companion object {
        /**
         * Il colore 0xRRGGBB di un punto quando il trasparente è tutto o niente: -1 se è trasparente, e i bordi a metà si fondono con [edge].
         * Senza [transparent] i punti arrivano già sul loro sfondo.
         */
        fun solid(p: Int, transparent: Boolean, edge: Int): Int {
            val a = p ushr 24
            if (transparent && a < 128) return -1
            fun mix(value: Int, shift: Int) = (value * a + (edge shr shift and 255) * (255 - a) + 127) / 255
            return mix(p and 255, 16) shl 16 or (mix(p shr 8 and 255, 8) shl 8) or mix(p shr 16 and 255, 0)
        }
    }
}
