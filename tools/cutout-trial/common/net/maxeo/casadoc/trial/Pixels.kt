package net.maxeo.casadoc.trial

import android.graphics.Bitmap
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Rimpicciolire, normalizzare e le operazioni sulle maschere. */
object Pixels {
    /** A metà per volta, o rimpicciolendo molto si perdono dei punti. */
    fun resize(b: Bitmap, w: Int, h: Int): Bitmap {
        var now = b
        while (now.width >= w * 2 && now.height >= h * 2) now = Bitmap.createScaledBitmap(now, now.width / 2, now.height / 2, true)
        return Bitmap.createScaledBitmap(now, w, h, true)
    }

    /** I colori come li vuole il modello: (valore/[scale] - media) / scarto; [planar] mette i canali uno dopo l'altro. */
    fun tensor(b: Bitmap, planar: Boolean, scale: Float, mean: FloatArray, std: FloatArray, bgr: Boolean = false): FloatArray {
        val n = b.width * b.height
        val px = IntArray(n).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        val out = FloatArray(n * 3)
        for (c in 0..2) {
            val shift = if (bgr) c * 8 else 16 - c * 8
            val (m, s) = mean[c] to std[c]
            if (planar) for (i in 0 until n) out[c * n + i] = ((px[i] shr shift and 255) / scale - m) / s
            else for (i in 0 until n) out[i * 3 + c] = ((px[i] shr shift and 255) / scale - m) / s
        }
        return out
    }

    /** Il pezzo di maschera toccato: i motori che ne danno una sola non separano i soggetti, qui li separa il vuoto fra l'uno e l'altro. */
    fun touched(w: Int, h: Int, v: FloatArray, tap: Dot): Mask {
        val label = IntArray(w * h)
        val queue = IntArray(w * h)
        val sizes = ArrayList<Int>()
        fun fill(from: Int, id: Int, floor: Float, start: Int): Int {
            var end = start
            if (start == 0) { queue[end++] = from; label[from] = id }
            var at = 0
            while (at < end) {
                val p = queue[at++]
                val x = p % w
                fun go(q: Int) { if (label[q] == 0 && v[q] > floor) { label[q] = id; queue[end++] = q } }
                if (x > 0) go(p - 1)
                if (x < w - 1) go(p + 1)
                if (p >= w) go(p - w)
                if (p < w * (h - 1)) go(p + w)
            }
            return end
        }
        for (i in v.indices) if (label[i] == 0 && v[i] > .5f) sizes += fill(i, sizes.size + 1, .5f, 0)
        if (sizes.isEmpty()) return Mask(w, h, v, 0)
        val (tx, ty) = min(w - 1, (tap.x * w).toInt()) to min(h - 1, (tap.y * h).toInt())
        var chosen = label[ty * w + tx]
        if (chosen == 0) {
            var best = Float.MAX_VALUE
            for (i in v.indices) if (label[i] > 0 && sizes[label[i] - 1] > w * h / 200) {
                val d = hypot((i % w - tx).toFloat(), (i / w - ty).toFloat())
                if (d < best) { best = d; chosen = label[i] }
            }
        }
        if (chosen == 0) chosen = sizes.indexOf(sizes.max()) + 1
        // i bordi sfumati attaccati al pezzo scelto
        var end = 0
        for (i in v.indices) if (label[i] == chosen) queue[end++] = i
        fill(0, chosen, .02f, end)
        return Mask(w, h, FloatArray(v.size) { if (label[it] == chosen) v[it] else 0f }, sizes.count { it > w * h / 200 })
    }

    /** I pennelli dell'editor: si dipinge direttamente sulla maschera. [ratio] è larghezza / altezza della foto. */
    fun paint(m: Mask, strokes: List<Stroke>, ratio: Float): Mask {
        val v = m.values.copyOf()
        val (pw, ph) = if (ratio >= 1) 1f to 1 / ratio else ratio to 1f
        for (s in strokes) for (y in 0 until m.height) for (x in 0 until m.width) {
            val (px, py) = (x + .5f) / m.width * pw to (y + .5f) / m.height * ph
            var d = Float.MAX_VALUE
            for (i in s.dots.indices) {
                val a = s.dots[max(0, i - 1)]
                val b = s.dots[i]
                val (ax, ay) = a.x * pw to a.y * ph
                val (dx, dy) = b.x * pw - ax to b.y * ph - ay
                val l = dx * dx + dy * dy
                val t = if (l == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / l).coerceIn(0f, 1f)
                d = min(d, hypot(px - ax - t * dx, py - ay - t * dy))
            }
            if (d < s.width / 2) v[y * m.width + x] = if (s.keep) 1f else 0f
        }
        return Mask(m.width, m.height, v, m.subjects)
    }

    fun bitmap(m: Mask, w: Int, h: Int): Bitmap {
        val small = Bitmap.createBitmap(IntArray(m.values.size) { val a = (m.values[it].coerceIn(0f, 1f) * 255 + .5f).toInt(); (255 shl 24) or (a * 0x010101) },
            m.width, m.height, Bitmap.Config.ARGB_8888)
        return Bitmap.createScaledBitmap(small, w, h, true)
    }

    private fun overlap(a: Face, b: Face): Float {
        val i = max(0f, min(a.right, b.right) - max(a.left, b.left)) * max(0f, min(a.bottom, b.bottom) - max(a.top, b.top))
        val (sa, sb) = (a.right - a.left) * (a.bottom - a.top) to (b.right - b.left) * (b.bottom - b.top)
        return max(i / (sa + sb - i), if (min(sa, sb) > 0) i / min(sa, sb) * .6f else 0f)
    }

    /** Un volto trovato più volte (riquadri vicini, o in due pezzi della foto) resta uno. */
    fun single(all: List<Face>): List<Face> {
        val out = ArrayList<Face>()
        for (f in all.sortedByDescending { it.score }) if (out.none { overlap(it, f) > .4f }) out += f
        return out
    }
}
