package net.maxeo.casadoc.photoedit

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * «Migliora»: guarda un'immagine piccola (o più fotogrammi dello stesso pezzo) e sceglie i cursori di [Light]. I colori li fanno sempre
 * [ColorSteps]: qui si decide soltanto quanto. Se l'immagine va già bene, o è scura, chiara o nera di proposito, non si sceglie niente.
 */
object AutoLight {
    /** Il lato lungo della copia da guardare. */
    const val SIDE = 400

    /** Quello che serve sapere dei punti, contati: se ne possono mettere insieme di più immagini. */
    class Tones {
        /** La luce di ogni punto, coi pesi di [Light]. */
        internal val light = IntArray(256)
        /** Il canale più alto: dice quanti punti sono bruciati. */
        internal val top = IntArray(256)
        internal var red = 0L
        internal var blue = 0L
        internal var count = 0

        /** [pixels] come li dà una bitmap (ARGB); quelli trasparenti non contano. */
        fun add(pixels: IntArray) {
            for (p in pixels) {
                if (p ushr 24 < 128) continue
                val r = p shr 16 and 255
                val g = p shr 8 and 255
                val b = p and 255
                light[(218 * r + 732 * g + 74 * b) shr 10]++
                top[max(r, max(g, b))]++
                red += r
                blue += b
                count++
            }
        }

        /** Il valore, da 0 a 1, sotto cui sta la parte [part] dei punti. */
        internal fun at(part: Float): Float {
            var seen = 0L
            val wanted = (part * count).toLong()
            for (i in 0..255) {
                seen += light[i]
                if (seen > wanted) return i / 255f
            }
            return 1f
        }

        /** La parte dei punti con la luce sotto [value]. */
        internal fun below(value: Float) = (0 until (value * 255).roundToInt()).sumOf { light[it] }.toFloat() / count
    }

    /** Se [a] ha già la luce regolata: saturazione e calore da soli non contano. */
    fun toned(a: Light) = a.light != 0f || a.contrast != 0f || a.shadows != 0f || a.highlights != 0f

    fun of(pixels: IntArray): Light? = of(Tones().apply { add(pixels) })

    /** I cursori per [t]; null se l'immagine va lasciata com'è. */
    fun of(t: Tones): Light? {
        if (t.count == 0) return null
        val dark = t.at(.25f)
        val middle = t.at(.5f)
        val high = t.at(.99f)
        val shade = t.below(.2f)
        val bright = 1 - t.below(.7f)
        val found = when {
            // quasi tutta nera: non c'è niente da tirare fuori, solo grana
            high < .12f -> return null
            // una notte: buia con le sue luci, o buia e fredda
            shade >= .75f && t.at(.995f) >= .7f && 1 - t.below(.6f) < .1f -> return null
            middle < .22f && t.blue > t.red * 1.35f -> return null
            // una sagoma nera di proposito: tanto nero pieno e, accanto, del chiaro
            t.below(.06f) >= .25f && dark < .05f && high >= .6f -> return null
            // neve, nebbia chiara, fondo bianco
            middle >= .6f && high >= .75f -> return null
            // controluce: tanto cielo chiaro o soggetto in ombra
            high >= .9f && (bright >= .2f && shade >= .28f && dark < .2f || middle < .26f && shade >= .42f && bright >= .08f) ->
                // più il soggetto è scuro, più si alza tutto: se no il cielo si sbiadisce per niente
                Light(light = ((.3f - dark) * 2).coerceIn(.15f, .5f), shadows = .9f, highlights = -.35f)
            // scura: si porta il mezzo verso la luce di una foto normale, senza spingere il chiaro oltre il bianco
            high < .8f && middle < .45f -> {
                val gamma = max(ln(.4f) / ln(max(middle, .03f)), ln(.92f) / ln(high))
                if (gamma >= 1) return null
                val up = min(-log2(gamma) / 1.3f, .8f)
                Light(light = up, contrast = .35f * up, highlights = .3f * up)
            }
            // spenta: il punto più chiaro resta grigio
            high < .75f -> Light(light = .3f, highlights = .4f)
            // velata: tutto in pochi toni
            high - t.at(.01f) < .6f && t.at(.01f) > .15f && middle in .3f..0.6f -> Light(contrast = ((.75f - (high - t.at(.01f))) * 1.2f).coerceIn(.1f, .4f))
            else -> return null
        }
        return unburnt(t, found)
    }

    /** [a], più piano se brucia bianchi o schiaccia neri che prima c'erano. */
    private fun unburnt(t: Tones, a: Light): Light? {
        var x = a
        repeat(4) {
            val curve = checkNotNull(ColorSteps.of(x)?.curves)
            fun out(v: Int) = (curve[v * (ColorSteps.CURVE - 1) / 255] * 255).roundToInt()
            var white = 0
            var black = 0
            for (v in 0..255) {
                val to = out(v)
                if (to >= 254 && v < 254) white += t.top[v]
                if (to <= 1 && v > 1) black += t.top[v]
            }
            if (white <= t.count * .005f && black <= t.count * .01f) return rounded(x)
            x = Light(x.light * .7f, x.contrast * .7f, x.shadows * .7f, x.highlights * .7f)
        }
        return null
    }

    /** A centesimi, come i cursori; una correzione che non si vedrebbe non si fa. */
    private fun rounded(a: Light): Light? {
        fun round(v: Float) = (v * 100).roundToInt() / 100f
        val r = Light(round(a.light), round(a.contrast), round(a.shadows), round(a.highlights))
        return r.takeIf { listOf(it.light, it.contrast, it.shadows, it.highlights).any { v -> abs(v) >= .05f } }
    }
}
