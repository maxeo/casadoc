package net.maxeo.casadoc.photo.similar

import net.maxeo.casadoc.photo.decode.Pixels
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Foto inventate, sempre uguali a parità di seme. [dx] e [dy] spostano l'inquadratura, in parti del lato. */
object Scenes {
    /** Un posto con tante macchie di grandezze diverse; [palette] decide i colori, [seed] dove stanno. */
    fun place(seed: Int, palette: Int = seed, w: Int = 800, h: Int = 600, dx: Double = 0.0, dy: Double = 0.0): Pixels {
        val r = Random(seed * 7919L + 13)
        val colors = Random(palette * 104729L + 7).let { p -> List(6) { DoubleArray(3) { 30 + p.nextDouble() * 165 } } }
        val spots = List(140) { i ->
            val size = if (i < 14) 0.12 + r.nextDouble() * 0.2 else 0.01 + r.nextDouble() * 0.06
            doubleArrayOf(r.nextDouble() * 1.2 - 0.1, r.nextDouble() * 1.2 - 0.1, size, size * (0.3 + r.nextDouble()), r.nextDouble() * PI, r.nextInt(6).toDouble(), 0.7 + r.nextDouble() * 0.45)
        }
        val out = Array(w * h) { colors[0] }
        val shade = DoubleArray(w * h) { 1.0 }
        for (s in spots) {
            val (c, k) = cos(s[4]) to sin(s[4])
            val reach = maxOf(s[2], s[3])
            val cx = s[0] - dx
            val cy = s[1] - dy
            for (y in maxOf(0, ((cy - reach) * h).toInt()) until minOf(h, ((cy + reach) * h).toInt() + 1)) for (x in maxOf(0, ((cx - reach) * w).toInt()) until minOf(w, ((cx + reach) * w).toInt() + 1)) {
                val u = (x + 0.5) / w - cx
                val v = (y + 0.5) / h - cy
                val a = (u * c + v * k) / s[2]
                val b = (v * c - u * k) / s[3]
                if (a * a + b * b < 1) {
                    out[y * w + x] = colors[s[5].toInt()]
                    shade[y * w + x] = s[6] * (1 - 0.25 * a)
                }
            }
        }
        val noise = Random(seed + 1L)
        return paint(w, h) { x, y -> (y * w + x).let { i -> DoubleArray(3) { out[i][it] * shade[i] + noise.nextGaussian() * 2 } } }
    }

    /** Una pagina scritta fotografata su un tavolo. */
    fun page(seed: Int, w: Int = 750, h: Int = 1000, dx: Double = 0.0, dy: Double = 0.0): Pixels {
        val r = Random(seed * 31L)
        val ink = BooleanArray(w * h)
        val line = h / 50
        var y = (0.1 * h).toInt()
        while (y < 0.9 * h) {
            val end = if (r.nextInt(6) == 0) 0.3 + r.nextDouble() * 0.4 else 0.88
            var x = (0.12 * w).toInt()
            while (x < end * w) {
                val word = (8 + r.nextInt(50)) * w / 750
                for (yy in y until y + line / 2) for (xx in x until minOf(x + word, (0.88 * w).toInt())) if ((xx * 7 / 5 + yy * 3) % 5 < 3) ink[yy * w + xx] = true
                x += word + 8 * w / 750
            }
            y += line
        }
        val noise = Random(seed + 5L)
        return paint(w, h) { px, py ->
            val x = px + (dx * w).toInt()
            val yy = py + (dy * h).toInt()
            val inside = x > 0.06 * w && x < 0.94 * w && yy > 0.05 * h && yy < 0.95 * h
            val v = if (!inside) 90.0 else if (ink.getOrElse(yy * w + x) { false }) 50.0 else 225.0 - 30.0 * yy / h
            doubleArrayOf(v + noise.nextGaussian() * 2, v * 0.97, v * 0.9)
        }
    }

    /** Una schermata di messaggi, con la stessa barra e lo stesso sfondo ogni volta. */
    fun chat(seed: Int, w: Int = 720, h: Int = 1280): Pixels {
        val argb = IntArray(w * h) { 0xFFECE5DD.toInt() }
        fun box(x0: Int, y0: Int, x1: Int, y1: Int, color: Int) = (y0 until minOf(y1, h)).forEach { y -> (x0 until minOf(x1, w)).forEach { x -> argb[y * w + x] = color } }
        box(0, 0, w, 120, 0xFF075E54.toInt())
        box(20, 35, 70, 85, 0xFFFFFFFF.toInt())
        val r = Random(seed.toLong())
        var y = 140
        while (y < h - 140) {
            val mine = r.nextBoolean()
            val rows = 1 + r.nextInt(4)
            val wide = 200 + r.nextInt(330)
            val x = if (mine) w - wide - 20 else 20
            box(x, y, x + wide, y + rows * 34 + 20, if (mine) 0xFFDCF8C6.toInt() else 0xFFFFFFFF.toInt())
            for (row in 0 until rows) for (word in 0 until wide / 60) if (r.nextInt(8) > 0) box(x + 14 + word * 58, y + 14 + row * 34, x + 14 + word * 58 + 20 + r.nextInt(30), y + 30 + row * 34, 0xFF303030.toInt())
            y += rows * 34 + 36
        }
        box(0, h - 110, w, h, 0xFFF0F0F0.toInt())
        return Pixels(w, h, argb)
    }

    /** Cielo: una sfumatura, appena mossa. */
    fun sky(seed: Int, w: Int = 800, h: Int = 600): Pixels {
        val r = Random(seed.toLong())
        val top = 90 + r.nextInt(40)
        return paint(w, h) { x, y -> DoubleArray(3) { c -> top + 80.0 * y / h + 6 * sin(x * 3.0 / w + seed) + c * 25 + r.nextGaussian() * 2 } }
    }

    private inline fun paint(w: Int, h: Int, color: (Int, Int) -> DoubleArray) = Pixels(w, h, IntArray(w * h) { i ->
        color(i % w, i / w).fold(255) { all, v -> all shl 8 or v.roundToInt().coerceIn(0, 255) }
    })

    // ---------------------------------------------------------------- modifiche

    private fun planes(p: Pixels, change: (FloatArray) -> FloatArray): List<FloatArray> = listOf(16, 8, 0).map { s -> change(FloatArray(p.argb.size) { (p.argb[it] shr s and 255).toFloat() }) }

    private fun join(w: Int, h: Int, planes: List<FloatArray>) = Pixels(w, h, IntArray(w * h) { i -> planes.fold(255) { all, c -> all shl 8 or c[i].roundToInt().coerceIn(0, 255) } })

    fun resized(p: Pixels, w: Int, h: Int) = join(w, h, planes(p) { PhotoPrint.shrink(it, p.width, p.height, w, h) })

    fun brighter(p: Pixels, gain: Float, offset: Float) = join(p.width, p.height, planes(p) { c -> FloatArray(c.size) { c[it] * gain + offset } })

    /** La media di [n] × [m] punti intorno, due volte: sfocata, o mossa se uno dei due è 1. */
    fun blurred(p: Pixels, n: Int, m: Int = n): Pixels {
        fun pass(c: FloatArray, r: Int, step: Int, count: Int, along: (Int) -> Int): FloatArray = if (r <= 1) c else FloatArray(c.size) { i ->
            val at = along(i)
            var sum = 0f
            for (k in -(r / 2)..(r / 2)) sum += c[i + ((at + k).coerceIn(0, count - 1) - at) * step]
            sum / (r / 2 * 2 + 1)
        }
        return join(p.width, p.height, planes(p) { c -> (0 until 2).fold(c) { x, _ -> pass(pass(x, n, 1, p.width) { it % p.width }, m, p.width, p.height) { it / p.width } } })
    }
}
