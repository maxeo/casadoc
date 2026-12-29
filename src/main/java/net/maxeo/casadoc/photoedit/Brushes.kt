package net.maxeo.casadoc.photoedit

import net.maxeo.casadoc.retouch.Affine
import java.util.stream.IntStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Che cosa fa il pennello dove passa. */
enum class Brush { HEAL, PATCH, CLONE, DODGE, BURN, BLUR, ERASE, PAINT }

/** Le pennellate sui punti di un livello: ne nasce un'immagine nuova, che riusa tutti i riquadri non toccati; quella di prima resta per annullare. */
class Brushes(private val store: PixelStore) {
    /** Quanto sono coperti i punti di un riquadro del livello: la pennellata, solo dove c'è la selezione. */
    private fun cover(s: Cover, selection: Mask?, x: Int, y: Int, w: Int, h: Int): IntArray {
        val out = IntArray(w * h)
        s.cover(out, x, y, w, h)
        if (selection != null) store.maskRows(selection, x, y, w, h).let { m -> for (i in out.indices) out[i] = (out[i] * m[i] + 127) / 255 }
        return out
    }

    private fun tiles(ref: PixelRef, s: Cover): List<Pair<Int, Int>> {
        val side = PixelFile.SIDE
        val b = s.box
        val (l, t) = max(0, floor(b.left).toInt()) / side to max(0, floor(b.top).toInt()) / side
        val (r, d) = min(ref.width - 1, ceil(b.right).toInt()) to min(ref.height - 1, ceil(b.bottom).toInt())
        if (r < 0 || d < 0 || b.left >= ref.width || b.top >= ref.height) return emptyList()
        return (t..d / side).flatMap { y -> (l..r / side).map { it to y } }
    }

    /**
     * [picture] dopo la pennellata [stroke], in punti dell'immagine intera, a [strength] da 0 a 1. [from]: per clonare e per la toppa, di quanto è lontano
     * il posto da cui si copia; [color]: per dipingere, come i punti dell'immagine. Null se non tocca niente.
     */
    fun paint(picture: Picture, stroke: Cover, brush: Brush, strength: Float, selection: Mask?, from: Spot? = null, color: Int = 0): PixelRef? {
        val ref = picture.pixels
        val back = picture.place.inverse()
        val s = stroke.moved(back)
        val chosen = selection?.let { it.copy(place = it.place.then(back)) }
        val places = tiles(ref, s)
        if (places.isEmpty()) return null
        val steps = when (brush) {
            Brush.DODGE -> ColorSteps.of(dodge(1f))
            Brush.BURN -> ColorSteps.of(dodge(-1f))
            else -> null
        }
        val (dx, dy) = if (from == null) 0 to 0 else (back.a * from.x + back.b * from.y).roundToInt() to (back.d * from.x + back.e * from.y).roundToInt()
        if (brush == Brush.HEAL || brush == Brush.PATCH) return heal(ref, s, chosen, places, if (from == null) null else dx to dy)
        return store.patch(ref, places) { tx, ty, w, h, pixels ->
            val (x, y) = tx * PixelFile.SIDE to ty * PixelFile.SIDE
            val k = cover(s, chosen, x, y, w, h)
            if (k.all { it == 0 }) return@patch
            when (brush) {
                Brush.ERASE -> for (i in pixels.indices) pixels[i] = pixels[i] and 0xffffff or (((pixels[i] ushr 24) * (1 - k[i] * strength / 255)).roundToInt() shl 24)
                Brush.PAINT -> for (i in pixels.indices) pixels[i] = mixed(pixels[i], color, k[i] * strength / 255)
                Brush.CLONE -> store.read(ref, 0, x + dx, y + dy, w, h).let { o -> for (i in pixels.indices) pixels[i] = mixed(pixels[i], o[i], k[i] * strength / 255) }
                Brush.BLUR -> blurred(ref, x, y, w, h, (s.radius * 0.35).roundToInt().coerceIn(1, 40)).let { o -> for (i in pixels.indices) pixels[i] = mixed(pixels[i], o[i], k[i] * strength / 255) }
                else -> for (i in pixels.indices) if (k[i] > 0) {
                    val p = pixels[i]
                    val c = steps!!.apply(floatArrayOf((p and 255) / 255f, (p ushr 8 and 255) / 255f, (p ushr 16 and 255) / 255f))
                    pixels[i] = mixed(p, packed(c[0], c[1], c[2], p ushr 24), k[i] * strength / 255)
                }
            }
        }
    }

    private fun packed(r: Float, g: Float, b: Float, a: Int): Int {
        fun part(v: Float) = (v * 255).roundToInt().coerceIn(0, 255)
        return part(r) or (part(g) shl 8) or (part(b) shl 16) or (a shl 24)
    }

    /** Da [a] a [b], pesando i colori con la loro trasparenza. */
    private fun mixed(a: Int, b: Int, t: Float): Int {
        if (t <= 0f) return a
        val x = (a ushr 24) * (1 - t)
        val y = (b ushr 24) * t
        val sum = x + y
        if (sum <= 0f) return a and 0xffffff
        fun part(s: Int) = (((a ushr s and 255) * x + (b ushr s and 255) * y) / sum).roundToInt() shl s
        return part(0) or part(8) or part(16) or (sum.roundToInt().coerceAtMost(255) shl 24)
    }

    private fun blurred(ref: PixelRef, x: Int, y: Int, w: Int, h: Int, r: Int): IntArray {
        val m = r * 2 + 1
        val (bw, bh) = w + 2 * m to h + 2 * m
        val all = edged(ref, x - m, y - m, bw, bh)
        val planes = List(4) { c -> IntArray(all.size) { i -> val p = all[i]; if (c == 3) p ushr 24 else (p ushr c * 8 and 255) * (p ushr 24) / 255 * 16 }.also { a -> repeat(2) { Selections.blur(a, bw, bh, r) } } }
        return IntArray(w * h) { i ->
            val at = (i / w + m) * bw + i % w + m
            val a = planes[3][at]
            if (a == 0) 0 else (0..2).fold(a shl 24) { o, c -> o or ((planes[c][at] * 255 / 16 / a).coerceAtMost(255) shl c * 8) }
        }
    }

    /** I punti di [ref], con quelli del bordo ripetuti fuori. */
    private fun edged(ref: PixelRef, left: Int, top: Int, w: Int, h: Int): IntArray {
        val out = store.read(ref, 0, left, top, w, h)
        val (l, r) = (-left).coerceIn(0, w) to (ref.width - left).coerceIn(0, w)
        val (t, b) = (-top).coerceIn(0, h) to (ref.height - top).coerceIn(0, h)
        if (l >= r || t >= b) return out
        for (y in t until b) {
            out.fill(out[y * w + l], y * w, y * w + l)
            out.fill(out[y * w + r - 1], y * w + r, (y + 1) * w)
        }
        for (y in 0 until t) System.arraycopy(out, t * w, out, y * w, w)
        for (y in b until h) System.arraycopy(out, (b - 1) * w, out, y * w, w)
        return out
    }

    // ---------------------------------------------------------------- togliere le macchie

    /**
     * Copre la pennellata con un pezzo preso da [from], o lì vicino, quello che ai bordi somiglia di più, corretto perché il colore continui da un bordo all'altro:
     * la differenza sul contorno si stende dentro, sempre più dolce.
     */
    private fun heal(ref: PixelRef, s: Cover, selection: Mask?, places: List<Pair<Int, Int>>, from: Pair<Int, Int>?): PixelRef? {
        val full = if (s is Stroke) s.copy(hardness = max(s.hardness, 0.6)) else s
        val b = full.box
        // le macchie grandi si cercano in piccolo: a grandezza vera si fa solo l'ultimo passo
        var level = 0
        while (max(b.width, b.height) / (1 shl level) > 160 && level + 1 < store.file(ref.name).levelCount) level++
        val (dx, dy) = from ?: source(ref, full as Stroke, level) ?: return null
        val ring = max(3, (s.radius * 0.3).roundToInt().coerceAtMost(200))
        val (l, t) = floor(b.left).toInt() - ring to floor(b.top).toInt() - ring
        val (w, h) = ceil(b.right).toInt() + ring - l to ceil(b.bottom).toInt() + ring - t
        // la correzione cambia piano: per una pennellata lunga basta calcolarla più in piccolo
        var small = 0
        while ((w shr small) * (h shr small) > 250_000) small++
        val step = 1 shl small
        val (sw, sh) = w / step + 1 to h / step + 1
        val here = edged(ref, small, l, t, sw, sh)
        val there = edged(ref, small, l + dx, t + dy, sw, sh)
        val k = IntArray(sw * sh).also { full.moved(Affine.move(-l.toDouble(), -t.toDouble()).then(Affine.scale(1.0 / step))).cover(it, 0, 0, sw, sh) }
        val weight = FloatArray(sw * sh) { i -> if (k[i] == 0 && here[i] ushr 24 > 0 && there[i] ushr 24 > 0) 1f else 0f }
        val gap = List(3) { c -> FloatArray(sw * sh) { i -> if (weight[i] > 0) ((here[i] ushr c * 8 and 255) - (there[i] ushr c * 8 and 255)).toFloat() else 0f } }
        val smooth = spread(gap, weight, sw, sh)
        return store.patch(ref, places) { tx, ty, tw, th, pixels ->
            val (x, y) = tx * PixelFile.SIDE to ty * PixelFile.SIDE
            val cover = cover(full, selection, x, y, tw, th)
            if (cover.all { it == 0 }) return@patch
            val o = edged(ref, 0, x + dx, y + dy, tw, th)
            for (i in pixels.indices) if (cover[i] > 0) {
                val px = ((x + i % tw - l) / step.toFloat()).coerceIn(0f, sw - 1.001f)
                val py = ((y + i / tw - t) / step.toFloat()).coerceIn(0f, sh - 1.001f)
                val at = py.toInt() * sw + px.toInt()
                val fx = px - px.toInt()
                val fy = py - py.toInt()
                var v = o[i] and 0xff000000.toInt()
                for (c in 0..2) {
                    val g = smooth[c]
                    val add = (g[at] * (1 - fx) + g[at + 1] * fx) * (1 - fy) + (g[at + sw] * (1 - fx) + g[at + sw + 1] * fx) * fy
                    v = v or (((o[i] ushr c * 8 and 255) + add).roundToInt().coerceIn(0, 255) shl c * 8)
                }
                // al centro copre tutto, e solo l'orlo sfuma
                pixels[i] = mixed(pixels[i], v, (cover[i] / 200f).coerceAtMost(1f))
            }
        }
    }

    /** Come [edged], di un'immagine ridotta [level] volte: ([left], [top]) sono in punti veri. */
    private fun edged(ref: PixelRef, level: Int, left: Int, top: Int, w: Int, h: Int): IntArray {
        if (level == 0) return edged(ref, left, top, w, h)
        val f = store.file(ref.name)
        val n = min(level, f.levelCount - 1)
        val (pw, ph) = f.widthAt(n) to f.heightAt(n)
        val (l, t) = Math.floorDiv(left, 1 shl n) to Math.floorDiv(top, 1 shl n)
        val out = IntArray(w * h)
        val line = IntArray(w)
        for (y in 0 until h) {
            store.read(ref, n, l, (t + y).coerceIn(0, ph - 1), w, 1, line)
            val (a, b) = (-l).coerceIn(0, w - 1) to (pw - 1 - l).coerceIn(0, w - 1)
            line.fill(line[a], 0, a)
            line.fill(line[b], b, w)
            System.arraycopy(line, 0, out, y * w, w)
        }
        return out
    }

    /** Di quanto spostarsi per trovare il pezzo che sul contorno della pennellata somiglia di più a quello che c'è; null se la foto è troppo piccola. */
    private fun source(ref: PixelRef, s: Stroke, level: Int): Pair<Int, Int>? {
        val f = store.file(ref.name)
        val (pw, ph) = f.widthAt(level) to f.heightAt(level)
        val step = 1 shl level
        val o = s.moved(Affine.scale(1.0 / step))
        val ring = max(3, (o.radius * 0.5).roundToInt())
        val b = o.box
        val (l, t) = floor(b.left).toInt() - ring to floor(b.top).toInt() - ring
        val (w, h) = ceil(b.right).toInt() + ring - l to ceil(b.bottom).toInt() + ring - t
        val k = IntArray(w * h).also { o.cover(it, l, t, w, h) }
        // quello che è appena fuori dalla pennellata
        val near = IntArray(w * h).also { o.copy(radius = o.radius + ring).cover(it, l, t, w, h) }
        val spots = (0 until w * h).filter { i -> k[i] == 0 && near[i] > 0 && l + i % w in 0 until pw && t + i / w in 0 until ph }.let { all -> if (all.size > 1500) all.filterIndexed { i, _ -> i % (all.size / 1500 + 1) == 0 } else all }
        if (spots.isEmpty()) return null
        val inside = (0 until w * h).filter { k[it] > 100 }.let { all -> all.filterIndexed { i, _ -> i % (all.size / 60 + 1) == 0 } }
        val far = (w + h) * 2
        val (al, at) = max(0, l - far) to max(0, t - far)
        val (aw, ah) = min(pw, l + w + far) - al to min(ph, t + h + far) - at
        val area = store.read(ref, level, al, at, aw, ah)
        val here = IntArray(spots.size) { i -> area[(t + spots[i] / w - at) * aw + l + spots[i] % w - al] }
        fun cost(dx: Int, dy: Int, best: Long): Long {
            // il pezzo deve stare tutto nella foto e non toccare la macchia
            for (i in inside) {
                val x = l + i % w + dx
                val y = t + i / w + dy
                if (x !in 0 until pw || y !in 0 until ph) return Long.MAX_VALUE
                val qx = x - l
                val qy = y - t
                if (qx in 0 until w && qy in 0 until h && k[qy * w + qx] > 0) return Long.MAX_VALUE
            }
            var sum = 0L
            for ((n, i) in spots.withIndex()) {
                val x = l + i % w + dx - al
                val y = t + i / w + dy - at
                if (x !in 0 until aw || y !in 0 until ah) {
                    sum += 3000
                    continue
                }
                val p = here[n]
                val q = area[y * aw + x]
                for (c in 0..3) ((p ushr c * 8 and 255) - (q ushr c * 8 and 255)).let { sum += it * it }
                if (sum > best) return Long.MAX_VALUE
            }
            // a parità, il più vicino
            return sum + (abs(dx) + abs(dy)) * spots.size / 40L
        }
        var best = Long.MAX_VALUE
        var found: Pair<Int, Int>? = null
        val base = max(2.0, o.radius)
        for (r in listOf(2.2, 2.8, 3.6, 4.6, 6.0, 8.0)) for (a in 0 until 24) {
            val (dx, dy) = (cos(a * PI / 12) * base * r).roundToInt() to (sin(a * PI / 12) * base * r).roundToInt()
            val c = cost(dx, dy, best)
            if (c < best) {
                best = c
                found = dx to dy
            }
        }
        // poi intorno al migliore, un punto per volta
        var around = max(1, (base / 3).roundToInt())
        while (found != null && around >= 1) {
            val (fx, fy) = found
            for (y in -1..1) for (x in -1..1) {
                val c = cost(fx + x * around, fy + y * around, best)
                if (c < best) {
                    best = c
                    found = fx + x * around to fy + y * around
                }
            }
            if (found == fx to fy) around /= 2
        }
        return found?.let { it.first * step to it.second * step }
    }

    /** Riempie i vuoti di [planes], dove [weight] è zero, con quello che c'è intorno: prima si rimpicciolisce mescolando, poi si torna su. */
    internal fun spread(planes: List<FloatArray>, weight: FloatArray, w: Int, h: Int): List<FloatArray> {
        if (w <= 2 && h <= 2 || weight.all { it >= 1f }) {
            val sum = weight.sum()
            return planes.map { p -> (if (sum > 0) p.indices.sumOf { (p[it] * weight[it]).toDouble() } / sum else 0.0).toFloat().let { m -> FloatArray(p.size) { i -> if (weight[i] > 0) p[i] else m } } }
        }
        val (sw, sh) = (w + 1) / 2 to (h + 1) / 2
        val less = FloatArray(sw * sh)
        val low = planes.map { FloatArray(sw * sh) }
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            val j = y / 2 * sw + x / 2
            less[j] += weight[i]
            for (c in planes.indices) low[c][j] += planes[c][i] * weight[i]
        }
        for (j in less.indices) if (less[j] > 0) {
            for (c in low.indices) low[c][j] /= less[j]
            less[j] = min(1f, less[j])
        }
        val under = spread(low, less, sw, sh)
        val out = planes.mapIndexed { c, p ->
            FloatArray(w * h) { i ->
                if (weight[i] >= 1f) p[i] else {
                    val px = (i % w - 0.5f) / 2
                    val py = (i / w - 0.5f) / 2
                    val x0 = floor(px).toInt()
                    val y0 = floor(py).toInt()
                    val fx = px - x0
                    val fy = py - y0
                    fun at(x: Int, y: Int) = under[c][y.coerceIn(0, sh - 1) * sw + x.coerceIn(0, sw - 1)]
                    val v = (at(x0, y0) * (1 - fx) + at(x0 + 1, y0) * fx) * (1 - fy) + (at(x0, y0 + 1) * (1 - fx) + at(x0 + 1, y0 + 1) * fx) * fy
                    p[i] * weight[i] + v * (1 - weight[i])
                }
            }
        }
        // qualche giro di medie toglie le tracce dei quadretti
        for (p in out) repeat(12) { turn -> IntStream.range(0, h).filter { it % 2 == turn % 2 }.parallel().forEach { y ->
            for (x in 0 until w) {
                val i = y * w + x
                if (weight[i] < 1f) p[i] = (p[y * w + max(0, x - 1)] + p[y * w + min(w - 1, x + 1)] + p[max(0, y - 1) * w + x] + p[min(h - 1, y + 1) * w + x]) / 4
            }
        } }
        return out
    }

    /** La maschera [m] dopo che il pennello ci ha messo [value] (255 mostra, 0 nasconde). [size] sono le misure dell'immagine. */
    fun mask(m: Mask?, stroke: Cover, value: Int, strength: Float, selection: Mask?, size: Pair<Int, Int>): Mask {
        // una maschera nuova, o grande quanto un punto, prima diventa grande come l'immagine
        val whole = if (m != null && m.place.exact && m.pixels.width >= size.first && m.pixels.height >= size.second) m else store.create(size.first, size.second, 1).use { w ->
            val line = IntArray(size.first * 64) { 255 }
            for (top in 0 until size.second step 64) minOf(64, size.second - top).let { n ->
                if (m != null) store.maskRows(m, 0, top, size.first, n, line)
                w.rows(line, n)
            }
            Mask(w.finish(), STILL, m?.outside ?: 255)
        }
        val back = whole.place.inverse()
        val s = stroke.moved(back)
        val chosen = selection?.let { it.copy(place = it.place.then(back)) }
        val places = tiles(whole.pixels, s).ifEmpty { return whole }
        return whole.copy(on = true, pixels = store.patch(whole.pixels, places) { tx, ty, w, h, pixels ->
            val k = cover(s, chosen, tx * PixelFile.SIDE, ty * PixelFile.SIDE, w, h)
            for (i in pixels.indices) pixels[i] = (pixels[i] + (value - pixels[i]) * k[i] * strength / 255).roundToInt()
        })
    }

    companion object {
        /** Schiarisce o scurisce i mezzi toni, senza toccare nero e bianco: [by] da -1 a 1. */
        fun dodge(by: Float) = Curves(all = listOf(Knot(0, 0), Knot(64, 64 + (34 * by).roundToInt()), Knot(128, 128 + (44 * by).roundToInt()), Knot(192, 192 + (30 * by).roundToInt()), Knot(255, 255)))
    }
}
