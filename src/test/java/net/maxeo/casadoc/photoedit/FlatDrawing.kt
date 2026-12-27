package net.maxeo.casadoc.photoedit

import net.maxeo.casadoc.photoedit.gl.Drawing
import net.maxeo.casadoc.retouch.Affine
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Lo stesso disegno del motore fatto coi numeri, un punto per volta: lento, per le prove senza telefono. Gli effetti che guardano i vicini non li sa fare. */
class FlatDrawing(private val store: PixelStore) : Drawing {
    private class Color(val r: Double, val g: Double, val b: Double, val a: Double)

    private val steps = HashMap<Adjustment, ColorSteps>()
    private val pixels = HashMap<String, IntArray>()
    private var width = 0
    private var height = 0
    private fun all(r: PixelRef) = pixels.getOrPut(r.name) { store.read(r, 0, 0, 0, r.width, r.height) }

    override fun strips(p: PhotoProject, ground: Int?, only: IntRange?, rows: (IntArray, Int, Int) -> Unit) {
        val high = 16
        width = p.width
        height = p.height
        val out = IntArray(p.width * high)
        for (top in 0 until p.height step high) {
            val n = min(high, p.height - top)
            if (only != null && (top > only.last || top + n <= only.first)) continue
            for (y in 0 until n) for (x in 0 until p.width) {
                val c = stack(p.layers, Color(0.0, 0.0, 0.0, 0.0), x, top + y)
                fun byte(v: Double) = Math.round(v.coerceIn(0.0, 1.0) * 255).toInt()
                out[y * p.width + x] = byte(c.r) or (byte(c.g) shl 8) or (byte(c.b) shl 16) or (byte(c.a) shl 24)
            }
            rows(out, n, top)
        }
    }

    private fun stack(layers: List<Layer>, under: Color, x: Int, y: Int) = layers.clippings().fold(under) { now, g -> group(g, now, x, y) }

    private fun group(g: List<Layer>, under: Color, x: Int, y: Int): Color {
        val base = g[0]
        if (!base.visible) return under
        val k = (if (base.blend.filled) base.opacity else base.cover) * masked(base.mask, x, y)
        val content = base.content
        if (content is Adjust) return adjusted(content.settings, base, under, k, x, y)
        if (content is Group && content.through && g.size == 1) return stack(content.layers, under, x, y).let { s -> Color(lerp(under.r, s.r, k), lerp(under.g, s.g, k), lerp(under.b, s.b, k), lerp(under.a, s.a, k)) }
        val empty = Color(0.0, 0.0, 0.0, 0.0)
        var top = if (content is Group) stack(content.layers, empty, x, y) else sample(content as Picture, x, y)
        for (l in g.drop(1)) if (l.visible) {
            val kl = (if (l.blend.filled) l.opacity else l.cover) * masked(l.mask, x, y)
            val c = l.content
            top = if (c is Adjust) adjusted(c.settings, l, top, kl, x, y) else {
                val s = if (c is Group) stack(c.layers, empty, x, y) else sample(c as Picture, x, y)
                val over = blended(l, s, top, s.a * kl, inside = true)
                over
            }
        }
        return blended(base, top, under, top.a * k, inside = false)
    }

    private fun adjusted(a: Adjustment, l: Layer, under: Color, k: Double, x: Int, y: Int): Color {
        val v = placed(a, under, x + 0.5, y + 0.5) ?: steps.getOrPut(a) { ColorSteps.of(a)!! }.apply(floatArrayOf(under.r.toFloat(), under.g.toFloat(), under.b.toFloat()))
        val m = mix(l, doubleArrayOf(v[0].toDouble(), v[1].toDouble(), v[2].toDouble()), doubleArrayOf(under.r, under.g, under.b))
        return Color(lerp(under.r, m[0], k), lerp(under.g, m[1], k), lerp(under.b, m[2], k), under.a)
    }

    /** Le due che dipendono dal posto, come in [net.maxeo.casadoc.photoedit.gl.Shaders.EFFECT]. */
    private fun placed(a: Adjustment, under: Color, x: Double, y: Double): FloatArray? {
        val b = doubleArrayOf(under.r, under.g, under.b)
        fun smooth(t: Double) = t.coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }
        return when (a) {
            is Vignette -> {
                val from = 0.05 + 0.6 * a.size
                val d = smooth((kotlin.math.hypot(x / width * 2 - 1, y / height * 2 - 1) / 1.4142 - from) / 0.8) * a.amount * 0.95
                FloatArray(3) { (if (d > 0) b[it] * (1 - d) else b[it] - (1 - b[it]) * d).toFloat() }
            }
            is Grain -> {
                val s = max(0.5, min(width, height) / 1400.0 * (0.5 + 3.5 * a.size))
                fun random(ix: Int, iy: Int) = java.util.Random(ix * 7919L + iy * 104729L).apply { nextInt() }.nextDouble()
                val (ix, iy) = floor(x / s).toInt() to floor(y / s).toInt()
                val (fx, fy) = smooth(x / s - ix) to smooth(y / s - iy)
                val n = lerp(lerp(random(ix, iy), random(ix + 1, iy), fx), lerp(random(ix, iy + 1), random(ix + 1, iy + 1), fx), fy) - 0.5
                val l = 0.2126 * b[0] + 0.7152 * b[1] + 0.0722 * b[2]
                FloatArray(3) { (b[it] + n * a.amount * 0.5 * (1 - 0.6 * abs(2 * l - 1))).coerceIn(0.0, 1.0).toFloat() }
            }
            else -> null
        }
    }

    private fun blended(l: Layer, top: Color, under: Color, a: Double, inside: Boolean): Color {
        val s = doubleArrayOf(top.r, top.g, top.b)
        val b = doubleArrayOf(under.r, under.g, under.b)
        val m = mix(l, s, b)
        val f = if (l.blend.filled) l.fill.toDouble() else 1.0
        if (inside) return Color(lerp(b[0], m[0], a), lerp(b[1], m[1], a), lerp(b[2], m[2], a), under.a)
        val out = under.a + a * f * (1 - under.a)
        if (out <= 0) return Color(0.0, 0.0, 0.0, 0.0)
        fun part(i: Int) = ((1 - under.a) * a * f * s[i] + under.a * a * m[i] + (1 - a) * under.a * b[i]) / out
        return Color(part(0), part(1), part(2), out)
    }

    private fun lerp(a: Double, b: Double, k: Double) = a + (b - a) * k

    private fun masked(m: Mask?, x: Int, y: Int) = if (m?.on != true) 1.0 else store.maskRows(m, x, y, 1, 1)[0] / 255.0

    private fun sample(c: Picture, x: Int, y: Int): Color {
        val from = c.place.inverse()
        val (px, py) = from.x(x + 0.5, y + 0.5) to from.y(x + 0.5, y + 0.5)
        val points = all(c.pixels)
        fun at(ix: Int, iy: Int) = if (ix !in 0 until c.pixels.width || iy !in 0 until c.pixels.height) 0 else points[iy * c.pixels.width + ix]
        if (c.place.exact) return at(floor(px).toInt(), floor(py).toInt()).let { p -> Color((p and 255) / 255.0, (p shr 8 and 255) / 255.0, (p shr 16 and 255) / 255.0, (p ushr 24) / 255.0) }
        val (ix, iy) = floor(px - 0.5).toInt() to floor(py - 0.5).toInt()
        val (fx, fy) = px - 0.5 - ix to py - 0.5 - iy
        val sum = DoubleArray(4)
        for (dy in 0..1) for (dx in 0..1) {
            val p = at(ix + dx, iy + dy)
            val a = (p ushr 24) / 255.0 * (if (dx == 0) 1 - fx else fx) * (if (dy == 0) 1 - fy else fy)
            for (i in 0..2) sum[i] += (p ushr i * 8 and 255) / 255.0 * a
            sum[3] += a
        }
        return if (sum[3] <= 0) Color(0.0, 0.0, 0.0, 0.0) else Color(sum[0] / sum[3], sum[1] / sum[3], sum[2] / sum[3], sum[3])
    }

    private fun light(c: DoubleArray) = 0.3 * c[0] + 0.59 * c[1] + 0.11 * c[2]

    private fun lit(c: DoubleArray, l: Double): DoubleArray {
        val by = l - light(c)
        var v = DoubleArray(3) { c[it] + by }
        val low = v.min()
        if (low < 0) v = DoubleArray(3) { l + (v[it] - l) * l / (l - low) }
        val high = v.max()
        if (high > 1) v = DoubleArray(3) { l + (v[it] - l) * (1 - l) / (high - l) }
        return v
    }

    private fun mix(l: Layer, s: DoubleArray, b: DoubleArray): DoubleArray = when (l.blend) {
        Blend.COLOR -> lit(s, light(b))
        Blend.LUMINOSITY -> lit(b, light(s))
        else -> DoubleArray(3) { one(l.blend, s[it], b[it], l.fill.toDouble()) }
    }

    private fun one(blend: Blend, top: Double, b: Double, fill: Double): Double {
        val s = when (blend) {
            Blend.DIFFERENCE, Blend.DODGE, Blend.ADD -> top * fill
            Blend.BURN, Blend.LINEAR_BURN -> lerp(1.0, top, fill)
            Blend.VIVID_LIGHT, Blend.LINEAR_LIGHT -> lerp(0.5, top, fill)
            else -> top
        }
        return if (blend == Blend.HARD_MIX) (if (fill < 1) ((b - fill + fill * s) / (1 - fill)).coerceIn(0.0, 1.0) else if (b + s >= 1) 1.0 else 0.0) else one(blend, s, b)
    }

    private fun dodge(s: Double, b: Double) = if (b <= 0) 0.0 else if (s >= 1) 1.0 else min(1.0, b / (1 - s))
    private fun burn(s: Double, b: Double) = if (b >= 1) 1.0 else if (s <= 0) 0.0 else 1 - min(1.0, (1 - b) / s)

    private fun one(blend: Blend, s: Double, b: Double): Double = when (blend) {
        Blend.NORMAL -> s
        Blend.MULTIPLY -> s * b
        Blend.SCREEN -> s + b - s * b
        Blend.OVERLAY -> if (b <= 0.5) 2 * s * b else 1 - 2 * (1 - s) * (1 - b)
        Blend.SOFT_LIGHT -> if (s <= 0.5) b - (1 - 2 * s) * b * (1 - b) else b + (2 * s - 1) * ((if (b <= 0.25) ((16 * b - 12) * b + 4) * b else sqrt(b)) - b)
        Blend.LIGHTEN -> max(s, b)
        Blend.DARKEN -> min(s, b)
        Blend.DIFFERENCE -> abs(s - b)
        Blend.DODGE -> dodge(s, b)
        Blend.BURN -> burn(s, b)
        Blend.ADD -> min(1.0, b + s)
        Blend.LINEAR_BURN -> max(0.0, b + s - 1)
        Blend.VIVID_LIGHT -> if (s < 0.5) burn(2 * s, b) else dodge(2 * s - 1, b)
        Blend.LINEAR_LIGHT -> (b + 2 * s - 1).coerceIn(0.0, 1.0)
        else -> error("fusione")
    }
}

/** L'immagine intera, un Int per punto. */
fun Drawing.whole(p: PhotoProject) = IntArray(p.width * p.height).also { all -> strips(p) { pixels, count, top -> System.arraycopy(pixels, 0, all, top * p.width, count * p.width) } }

/** Quanto sono diversi due punti stesi sul bianco, da 0 a 255. */
fun apart(a: Int, b: Int) = (0..16 step 8).maxOf { s -> abs(over(a, s) - over(b, s)) }
private fun over(c: Int, s: Int) = (c ushr 24).let { a -> ((c ushr s and 255) * a + 255 * (255 - a) + 127) / 255 }

fun moved(x: Int, y: Int) = Affine.move(x.toDouble(), y.toDouble())
