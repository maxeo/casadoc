package net.maxeo.casadoc.code

import com.google.zxing.MultiFormatWriter
import net.maxeo.casadoc.view.card.barcode.Barcode
import java.util.Random
import kotlin.math.cos
import kotlin.math.sin

/** Immagini di codici inventate per le prove, con i difetti di una foto. */
internal object CodePictures {
    /** Un codice visto dritto: [black] dice com'è il punto (x, y) in quadretti, bordo bianco compreso. */
    class Art(val width: Int, val height: Int, val black: (Int, Int) -> Boolean)

    fun art(code: Barcode, text: String): Art {
        val m = checkNotNull(CodeMaking.modules(code, text)) { "$code non tiene $text" }
        return Art(m.width + 2 * code.quiet, m.height * code.rowHeight + 2 * code.quiet) { x, y ->
            val i = x - code.quiet
            val j = (y - code.quiet).floorDiv(code.rowHeight)
            i in 0 until m.width && j in 0 until m.height && m[i, j]
        }
    }

    /** I tipi che CasaDoc non disegna, fatti da ZXing. */
    fun art(format: CodeFormat, text: String): Art {
        val flat = format == CodeFormat.ITF || format == CodeFormat.UPCE
        val m = MultiFormatWriter().encode(text, format.zxing, 0, 0)
        val quiet = 10
        val rows = if (flat) 50 else m.height
        return Art(m.width + 2 * quiet, rows + 2 * quiet) { x, y ->
            x - quiet in 0 until m.width && y - quiet in 0 until rows && m.get(x - quiet, if (flat) 0 else y - quiet)
        }
    }

    class Look(
        val degrees: Double = 0.0,
        /** Punti dell'immagine per quadretto. */
        val module: Double = 5.0,
        /** Raggio della sfocatura, in punti. */
        val blur: Int = 0,
        /** Il nero e il bianco come arrivano: 0 e 255 in piena luce. */
        val dark: Int = 0,
        val light: Int = 255,
        val noise: Int = 0,
        /** Di quanto il lato destro è più lontano di quello sinistro. */
        val lean: Double = 0.0,
    )

    const val WIDTH = 1280
    const val HEIGHT = 960

    /** Il codice al centro di un foglio bianco (o in [at], in parti), fotografato come dice [look]. */
    fun picture(arts: List<Pair<Art, Pair<Double, Double>>>, look: Look = Look(), width: Int = WIDTH, height: Int = HEIGHT): Gray {
        val a = Math.toRadians(look.degrees)
        val out = IntArray(width * height) { 255 }
        for ((art, at) in arts) {
            // un codice che non starebbe nel foglio si rimpicciolisce
            val module = minOf(look.module, 0.82 * width / art.width, 0.82 * height / art.height)
            val cx = at.first * width
            val cy = at.second * height
            for (y in 0 until height) for (x in 0 until width) {
                var sum = 0
                var inside = 0
                for (sy in 0..2) for (sx in 0..2) {
                    val dx = x + (sx + .5) / 3 - cx
                    val dy = y + (sy + .5) / 3 - cy
                    val u = (dx * cos(a) + dy * sin(a)) / module
                    val v = (-dx * sin(a) + dy * cos(a)) / module
                    val depth = 1 + look.lean * u / art.width
                    val i = u * depth + art.width / 2.0
                    val j = v * depth + art.height / 2.0
                    if (i < 0 || j < 0 || i >= art.width || j >= art.height) continue
                    inside++
                    if (art.black(i.toInt(), j.toInt())) sum++
                }
                if (inside > 0) out[y * width + x] = 255 - 255 * sum / 9
            }
        }
        var soft = out
        if (look.blur > 0) repeat(2) { soft = blurred(soft, width, height, look.blur) }
        val random = Random(5)
        return Gray(width, height, ByteArray(width * height) {
            val v = look.dark + soft[it] * (look.light - look.dark) / 255 + if (look.noise > 0) random.nextInt(2 * look.noise + 1) - look.noise else 0
            v.coerceIn(0, 255).toByte()
        })
    }

    fun picture(art: Art, look: Look = Look()) = picture(listOf(art to (.5 to .5)), look)

    private fun blurred(from: IntArray, w: Int, h: Int, r: Int): IntArray {
        val across = IntArray(from.size)
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0
            for (i in -r..r) s += from[y * w + (x + i).coerceIn(0, w - 1)]
            across[y * w + x] = s / (2 * r + 1)
        }
        val out = IntArray(from.size)
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0
            for (i in -r..r) s += across[(y + i).coerceIn(0, h - 1) * w + x]
            out[y * w + x] = s / (2 * r + 1)
        }
        return out
    }
}
