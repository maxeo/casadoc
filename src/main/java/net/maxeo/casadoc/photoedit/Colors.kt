package net.maxeo.casadoc.photoedit

import java.util.stream.IntStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Una regolazione dei colori pronta da applicare: prima [curves], poi [matrix], poi [cube]; quello che non serve è null. */
class ColorSteps(
    /** [CURVE] valori per rosso, verde e blu, uno dopo l'altro. */
    val curves: FloatArray? = null,
    /** Tre righe di rosso, verde, blu e costante. */
    val matrix: FloatArray? = null,
    /** Un cubo di lato [CUBE], col rosso che cambia più in fretta: rosso, verde e blu di ogni punto. */
    val cube: FloatArray? = null,
) {
    /** Il conto su un colore, per le prove e le miniature: lo stesso degli shader. */
    fun apply(c: FloatArray): FloatArray = c.copyOf().also { applyTo(it, FloatArray(3)) }

    /** Come [apply], sopra [v] stesso: chi ne fa centinaia di migliaia non lascia memoria da raccogliere. [room] è un appoggio di tre posti. */
    fun applyTo(v: FloatArray, room: FloatArray) {
        curves?.let { t ->
            for (i in 0..2) v[i] = at(t, i * CURVE, v[i])
        }
        matrix?.let { m ->
            for (r in 0..2) room[r] = (m[r * 4] * v[0] + m[r * 4 + 1] * v[1] + m[r * 4 + 2] * v[2] + m[r * 4 + 3]).coerceIn(0f, 1f)
            room.copyInto(v, 0, 0, 3)
        }
        cube?.let { t ->
            for (i in 0..2) room[i] = v[i].coerceIn(0f, 1f) * (CUBE - 1)
            val r = min(room[0].toInt(), CUBE - 2)
            val g = min(room[1].toInt(), CUBE - 2)
            val b = min(room[2].toInt(), CUBE - 2)
            val rf = room[0] - r
            val gf = room[1] - g
            val bf = room[2] - b
            for (channel in 0..2) {
                var sum = 0f
                for (corner in 0..7) {
                    val weight = (if (corner and 1 == 1) rf else 1 - rf) * (if (corner and 2 == 2) gf else 1 - gf) * (if (corner and 4 == 4) bf else 1 - bf)
                    if (weight > 0) sum += weight * t[(((b + (corner shr 2 and 1)) * CUBE + g + (corner shr 1 and 1)) * CUBE + r + (corner and 1)) * 3 + channel]
                }
                v[channel] = sum
            }
        }
    }

    private fun at(t: FloatArray, from: Int, v: Float): Float {
        val p = v.coerceIn(0f, 1f) * (CURVE - 1)
        val i = min(p.toInt(), CURVE - 2)
        return t[from + i] + (t[from + i + 1] - t[from + i]) * (p - i)
    }

    companion object {
        /** Multiplo di 255 più uno: i 256 valori di un'immagine cadono proprio su un punto della tabella. */
        const val CURVE = 1021
        const val CUBE = 52

        fun of(a: Adjustment): ColorSteps? = when (a) {
            is Light -> light(a)
            is Levels -> curves { c, v -> range(a.all, range(listOf(a.red, a.green, a.blue)[c], v)) }
            is Curves -> {
                val own = listOf(a.red, a.green, a.blue).map(Spline::of)
                val all = Spline.of(a.all)
                curves { c, v -> all.at(own[c].at(v)) }
            }
            is Exposure -> curves { _, v -> (v.pow(2.2f) * 2f.pow(a.exposure) + a.offset).coerceAtLeast(0f).pow(1 / (a.gamma * 2.2f)) }
            Invert -> curves { _, v -> 1 - v }
            is Mixer -> ColorSteps(matrix = FloatArray(12) { a.rows[it / 4][it % 4] / 100f })
            is HueSaturation -> cube { hue(a, it) }
            is Balance -> balance(a)
            is BlackWhite -> cube { gray(a, it) }
            is Filter -> cube { a.mood.apply(it) }
            is Effect -> null
        }

        internal fun curves(f: (Int, Float) -> Float) = ColorSteps(FloatArray(CURVE * 3) { f(it / CURVE, (it % CURVE) / (CURVE - 1f)).coerceIn(0f, 1f) })

        internal fun cube(f: (FloatArray) -> FloatArray): ColorSteps {
            val out = FloatArray(CUBE * CUBE * CUBE * 3)
            val top = CUBE - 1f
            IntStream.range(0, CUBE).parallel().forEach { b ->
                for (g in 0 until CUBE) for (r in 0 until CUBE) f(floatArrayOf(r / top, g / top, b / top)).let { c -> for (i in 0..2) out[(b * CUBE * CUBE + g * CUBE + r) * 3 + i] = c[i].coerceIn(0f, 1f) }
            }
            return ColorSteps(cube = out)
        }

        /** Come [net.maxeo.casadoc.retouch.LookTable], con ombre e luci prima del contrasto. Nero e bianco restano fermi. */
        private fun light(a: Light): ColorSteps {
            val gains = listOf(1 + 0.22f * a.warmth, 1 + 0.03f * a.warmth, 1 - 0.22f * a.warmth)
            val s = 1 + a.saturation
            val weights = listOf(218 / 1024f, 732 / 1024f, 74 / 1024f)
            return ColorSteps(curves { c, v ->
                var x = (v * gains[c]).coerceAtMost(1f)
                x = x.pow(2f.pow(-a.light * 1.3f))
                x += 0.95f * a.shadows * x * (1 - x) * (1 - x) + 0.95f * a.highlights * x * x * (1 - x)
                val soft = x * x * (3 - 2 * x)
                if (a.contrast >= 0) x + (soft - x) * a.contrast else 0.5f + (x - 0.5f) * (1 + a.contrast * 0.6f)
            }.curves, if (a.saturation == 0f) null else FloatArray(12) { i -> if (i % 4 == 3) 0f else weights[i % 4] * (1 - s) + if (i / 4 == i % 4) s else 0f })
        }

        private fun range(r: Range, v: Float): Float {
            val x = ((v * 255 - r.black) / max(1, r.white - r.black)).coerceIn(0f, 1f)
            return (r.outBlack + x.pow(1 / r.gamma) * (r.outWhite - r.outBlack)) / 255
        }

        // ---------------------------------------------------------------- tinta e saturazione

        /** Tinta in gradi, saturazione e luminosità da 0 a 1. */
        internal fun hsl(c: FloatArray): FloatArray {
            val high = max(c[0], max(c[1], c[2]))
            val low = min(c[0], min(c[1], c[2]))
            val l = (high + low) / 2
            val d = high - low
            if (d < 1e-6f) return floatArrayOf(0f, 0f, l)
            val s = if (l < 0.5f) d / (high + low) else d / (2 - high - low)
            val h = when (high) {
                c[0] -> (c[1] - c[2]) / d
                c[1] -> (c[2] - c[0]) / d + 2
                else -> (c[0] - c[1]) / d + 4
            } * 60
            return floatArrayOf((h + 360) % 360, s, l)
        }

        internal fun rgb(h: Float, s: Float, l: Float): FloatArray {
            val a = s * min(l, 1 - l)
            fun part(n: Float): Float {
                val k = (n + h / 30) % 12
                return l - a * max(-1f, min(min(k - 3, 9 - k), 1f))
            }
            return floatArrayOf(part(0f), part(8f), part(4f))
        }

        /** Quanto la tinta [h] sta nella banda [b], sfumata ai lati. */
        internal fun inside(b: List<Int>, h: Float): Float {
            fun from(a: Int, x: Float) = ((x - a) % 360 + 360) % 360
            val p = from(b[0], h)
            val (rise, flat, end) = Triple(from(b[0], b[1].toFloat()), from(b[0], b[2].toFloat()), from(b[0], b[3].toFloat()))
            return when {
                p >= end -> 0f
                p < rise -> p / rise
                p <= flat -> 1f
                else -> (end - p) / max(1e-3f, end - flat)
            }
        }

        private fun saturated(s: Float, by: Float) = if (by <= 0) s * (1 + by) else min(1f, s / max(1e-3f, 1 - by))
        private fun lighter(c: FloatArray, by: Float) = FloatArray(3) { if (by < 0) c[it] * (1 + by) else c[it] + (1 - c[it]) * by }

        private fun hue(a: HueSaturation, c: FloatArray): FloatArray {
            var v = hsl(c)
            if (a.colorize) return rgb(a.all.hue.mod(360).toFloat(), a.all.saturation / 100f, (a.all.lightness / 100f).let { by -> if (by < 0) v[2] * (1 + by) else v[2] + (1 - v[2]) * by })
            var shift = 0f
            var saturation = 0f
            var light = 0f
            if (v[1] > 0) for ((i, x) in a.each.withIndex()) {
                if (x == Shift()) continue
                val w = inside(a.bands[i], v[0])
                shift += x.hue * w
                saturation += x.saturation * w
                light += x.lightness * w
            }
            v = floatArrayOf((v[0] + shift + a.all.hue + 1080) % 360, saturated(saturated(v[1], (saturation / 100).coerceIn(-1f, 1f)), a.all.saturation / 100f), v[2])
            val out = rgb(v[0], v[1], v[2])
            // la luminosità di un colore solo va verso il suo canale più forte, o il più debole: i grigi restano fermi
            val to = if (light > 0) out.max() else out.min()
            for (i in 0..2) out[i] += (to - out[i]) * abs(light / 100).coerceAtMost(1f)
            return lighter(out, a.all.lightness / 100f)
        }

        // ---------------------------------------------------------------- bilanciamento, bianco e nero

        /** Per ogni canale le ombre spostano il nero, le luci il bianco e tutti e tre la curva; per tenere la luce i tre canali si spostano insieme. */
        private fun balance(a: Balance): ColorSteps {
            val down = if (a.keepLight) a.shadows.max() else 0
            val up = if (a.keepLight) a.highlights.min() else 0
            val middle = (a.midtones.max() + a.midtones.min()) / 2f
            return curves { c, v ->
                val black = max(0, down - a.shadows[c]) / 255f
                val white = 1 - max(0, a.highlights[c] - up) / 255f
                val bend = if (a.keepLight) a.midtones[c] - middle else a.midtones[c] + (a.shadows[c] + a.highlights[c]) / 2f
                ((v - black) / (white - black)).coerceIn(0f, 1f).pow(2f.pow(-bend / 100))
            }
        }

        private fun gray(a: BlackWhite, c: FloatArray): FloatArray {
            val order = listOf(0, 1, 2).sortedByDescending { c[it] }
            val (high, middle, low) = order.map { c[it] }
            // il colore puro più vicino, e quello doppio (giallo, ciano, magenta) fra i due canali più forti
            val pure = order[0] * 2
            val pair = when (order[2]) { 2 -> 1; 0 -> 3; else -> 5 }
            val g = (low + (middle - low) * a.each[pair] / 100f + (high - middle) * a.each[pure] / 100f).coerceIn(0f, 1f)
            val t = a.tint ?: return floatArrayOf(g, g, g)
            return lit(floatArrayOf((t shr 16 and 255) / 255f, (t shr 8 and 255) / 255f, (t and 255) / 255f), g)
        }

        /** [c] portato alla luce [l], tenendo la tinta: come la fusione «colore». */
        private fun lit(c: FloatArray, l: Float): FloatArray {
            fun light(v: FloatArray) = 0.3f * v[0] + 0.59f * v[1] + 0.11f * v[2]
            val by = l - light(c)
            var v = FloatArray(3) { c[it] + by }
            val low = v.min()
            if (low < 0) v = FloatArray(3) { l + (v[it] - l) * l / (l - low) }
            val high = v.max()
            if (high > 1) v = FloatArray(3) { l + (v[it] - l) * (1 - l) / (high - l) }
            return v
        }
    }
}

/** La curva morbida che passa per i punti di [Curves]: una spline cubica naturale, come negli altri programmi; prima del primo e dopo l'ultimo è piatta. */
class Spline private constructor(private val x: FloatArray, private val y: FloatArray, private val bend: FloatArray) {
    fun at(v: Float): Float {
        val p = v * 255
        if (p <= x.first()) return y.first() / 255
        if (p >= x.last()) return y.last() / 255
        var i = 0
        while (p > x[i + 1]) i++
        val h = x[i + 1] - x[i]
        val b = (p - x[i]) / h
        val a = 1 - b
        return ((a * y[i] + b * y[i + 1] + ((a * a * a - a) * bend[i] + (b * b * b - b) * bend[i + 1]) * h * h / 6) / 255).coerceIn(0f, 1f)
    }

    companion object {
        fun of(knots: List<Knot>): Spline {
            val k = knots.sortedBy { it.x }.distinctBy { it.x }.ifEmpty { Curves.LINE }
            val n = k.size
            val x = FloatArray(n) { k[it].x.toFloat() }
            val y = FloatArray(n) { k[it].y.toFloat() }
            val bend = FloatArray(n)
            val u = FloatArray(n)
            for (i in 1 until n - 1) {
                val part = (x[i] - x[i - 1]) / (x[i + 1] - x[i - 1])
                val p = part * bend[i - 1] + 2
                bend[i] = (part - 1) / p
                u[i] = (6 * ((y[i + 1] - y[i]) / (x[i + 1] - x[i]) - (y[i] - y[i - 1]) / (x[i] - x[i - 1])) / (x[i + 1] - x[i - 1]) - part * u[i - 1]) / p
            }
            for (i in n - 2 downTo 0) bend[i] = bend[i] * bend[i + 1] + u[i]
            return Spline(x, y, bend)
        }

        /** I punti con cui [f], da 0 a 1, si scrive come una curva: al più [most], dove serve di più. */
        fun fit(most: Int = Curves.MOST, f: (Float) -> Float): List<Knot> {
            fun knot(i: Int) = Knot(i, (f(i / 255f) * 255).roundToInt().coerceIn(0, 255))
            var knots = listOf(knot(0), knot(255))
            while (knots.size < most) {
                val s = of(knots)
                val worst = (0..255).filter { i -> knots.none { abs(it.x - i) < 4 } }.maxByOrNull { abs(s.at(it / 255f) - f(it / 255f)) } ?: break
                if (abs(s.at(worst / 255f) - f(worst / 255f)) * 255 < 0.6f) break
                knots = (knots + knot(worst)).sortedBy { it.x }
            }
            return knots
        }

        /** La stessa curva con non più di [Curves.MOST] punti: si tolgono quelli che contano meno, e gli altri si aggiustano per ricalcarla. */
        fun few(knots: List<Knot>): List<Knot> {
            var k = knots.sortedBy { it.x }.distinctBy { it.x }
            if (k.size <= Curves.MOST) return knots
            val whole = of(k).let { s -> FloatArray(256) { s.at(it / 255f) * 255 } }
            // conta soprattutto il punto più lontano
            fun far(l: List<Knot>): Double {
                val s = of(l)
                return (0..255).sumOf { i -> (s.at(i / 255f) * 255 - whole[i]).toDouble().let { it * it * it * it } }
            }
            while (k.size > Curves.MOST) k = (1 until k.lastIndex).map { i -> k.filterIndexed { n, _ -> n != i } }.minBy(::far)
            var now = far(k)
            repeat(60) {
                val before = now
                for (i in k.indices) for ((dx, dy) in listOf(0 to 1, 0 to -1, 1 to 0, -1 to 0, 4 to 0, -4 to 0, 1 to 1, -1 to -1)) {
                    val q = Knot(k[i].x + dx, k[i].y + dy)
                    if (q.y !in 0..255 || dx != 0 && (i == 0 || i == k.lastIndex || q.x <= k[i - 1].x || q.x >= k[i + 1].x)) continue
                    val next = k.mapIndexed { n, o -> if (n == i) q else o }
                    far(next).let { if (it < now) { now = it; k = next } }
                }
                if (now == before) return k
            }
            return k
        }
    }
}

/** Quanto guarda lontano un effetto: lo scarto della sfocatura in proporzione al lato corto dell'immagine; 0 se non guarda i vicini. */
val Effect.sigma: Double
    get() = when (this) {
        is Blur -> if (radius == 0f) 0.0 else 0.0004 + radius * radius * 0.03
        is Sharpen -> (0.4 + radius * 3) / 1500
        is Grain, is Vignette -> 0.0
        is Style -> when (kind) {
            Trick.GLOW -> 0.003 + 0.03 * size
            Trick.SKETCH -> 0.001 + 0.006 * size
            Trick.PIXELS, Trick.MOSAIC, Trick.DOTS -> cell * 0.3
            Trick.SPLIT, Trick.POSTER -> 0.0
        }
    }

/** Quanto è grande un pezzo dell'effetto, o quanto si staccano i colori, in proporzione al lato corto. */
internal val Style.cell: Double
    get() = when (kind) {
        Trick.PIXELS, Trick.MOSAIC -> 0.006 + 0.08 * size * size
        Trick.DOTS -> 0.005 + 0.03 * size * size
        Trick.SPLIT -> 0.001 + 0.02 * size
        else -> 0.0
    }

/** Quanto lontano da un punto guarda un effetto, in proporzione al lato corto. */
internal val Effect.reach get() = sigma * 3 + if (this is Style) cell * 1.6 else 0.0
