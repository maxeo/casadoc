package net.maxeo.casadoc.pages

import net.maxeo.casadoc.retouch.Look
import net.maxeo.casadoc.retouch.LookTable
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Un'immagine in memoria: un intero per punto, come li dà una bitmap Android (trasparenza, rosso, verde, blu dal byte più alto). */
class Pixels(val width: Int, val height: Int, val argb: IntArray = IntArray(width * height)) {
    init {
        require(argb.size >= width * height)
    }
}

/**
 * Il motore unico delle pagine: dalla foto alla pagina regolata, uguale per l'anteprima (su una copia ridotta) e per il PDF. Nessuna classe
 * di Android, così si prova sul computer.
 */
object PageRender {
    /** Le misure della pagina fatta da una foto di [width] × [height], girata di [turn] gradi, al più [side] punti di lato, senza ingrandire. */
    fun size(width: Int, height: Int, turn: Int, look: PageLook, side: Int): Pair<Int, Int> {
        val corners = look.corners?.takeUnless { it.whole }
        val (w, h) = if (corners == null) width to height else Perspective.size(corners.points.map { Spot(it.x * width, it.y * height) })
        val scale = min(1.0, side.toDouble() / max(w, h))
        val sw = (w * scale).roundToInt().coerceAtLeast(1)
        val sh = (h * scale).roundToInt().coerceAtLeast(1)
        return if (turn % 180 != 0) sh to sw else sw to sh
    }

    /** La parte della foto che serve, nella sua larghezza o altezza più lunga, da 0 a 1: per leggerla abbastanza grande. */
    fun share(look: PageLook): Double {
        val c = look.corners?.takeUnless { it.whole } ?: return 1.0
        val xs = c.points.map { it.x }
        val ys = c.points.map { it.y }
        return max(xs.max() - xs.min(), ys.max() - ys.min()).coerceIn(0.05, 1.0)
    }

    /** La pagina regolata, al più [side] punti di lato. */
    fun render(source: Pixels, turn: Int, look: PageLook, side: Int): Pixels {
        val (outW, outH) = size(source.width, source.height, turn, look, side)
        val out = Pixels(outW, outH)
        warp(source, turn, look.corners?.takeUnless { it.whole }, out)
        when (look.appearance) {
            Appearance.ORIGINAL -> {}
            Appearance.DOCUMENT -> Appearances.document(out)
            Appearance.GREY -> Appearances.grey(out)
            Appearance.BLACK_WHITE -> Appearances.blackWhite(out)
            Appearance.VIVID -> Appearances.vivid(out)
        }
        // con calore e saturazione a zero i tre canali hanno la stessa curva: l'ordine dei byte non conta
        if (look.light != 0f || look.contrast != 0f) LookTable(Look(look.light, look.contrast)).apply(out.argb, end = outW * outH)
        return out
    }

    /** Riempie [out] con la parte della foto dentro [corners] (o tutta), raddrizzata e girata di [turn] gradi in senso orario. */
    private fun warp(source: Pixels, turn: Int, corners: Corners?, out: Pixels) {
        val quarters = ((turn / 90) % 4 + 4) % 4
        val sw = source.width
        val sh = source.height
        val perspective = corners?.let { c -> Perspective(c.points.map { Spot(it.x * sw, it.y * sh) }) }
        // quanti punti della foto per punto della pagina: oltre uno e mezzo si fa la media di quattro campioni, che non sgrana
        val (flatW, flatH) = if (quarters % 2 == 0) out.width to out.height else out.height to out.width
        val ratio = if (corners == null) max(sw.toDouble() / flatW, sh.toDouble() / flatH) else Perspective.size(corners.points.map { Spot(it.x * sw, it.y * sh) }).let { (w, h) -> max(w.toDouble() / flatW, h.toDouble() / flatH) }
        val samples = if (ratio > 1.5) 2 else 1
        val at = DoubleArray(2)
        val src = source.argb
        val dst = out.argb
        for (oy in 0 until out.height) for (ox in 0 until out.width) {
            var r = 0
            var g = 0
            var b = 0
            for (sy in 0 until samples) for (sx in 0 until samples) {
                val px = ox + (sx + 0.5) / samples
                val py = oy + (sy + 0.5) / samples
                // dalla pagina girata a quella dritta, in parti
                val fx = when (quarters) { 1 -> py; 2 -> out.width - px; 3 -> out.height - py; else -> px }
                val fy = when (quarters) { 1 -> out.width - px; 2 -> out.height - py; 3 -> px; else -> py }
                val u = fx / flatW
                val v = fy / flatH
                if (perspective == null) {
                    at[0] = u * sw
                    at[1] = v * sh
                } else perspective.map(u, v, at)
                val p = bilinear(src, sw, sh, at[0] - 0.5, at[1] - 0.5)
                r += p shr 16 and 255
                g += p shr 8 and 255
                b += p and 255
            }
            val n = samples * samples
            dst[oy * out.width + ox] = -0x1000000 or (r / n shl 16) or (g / n shl 8) or (b / n)
        }
    }

    private fun bilinear(src: IntArray, w: Int, h: Int, x: Double, y: Double): Int {
        val cx = x.coerceIn(0.0, w - 1.0)
        val cy = y.coerceIn(0.0, h - 1.0)
        val x0 = floor(cx).toInt()
        val y0 = floor(cy).toInt()
        val x1 = min(x0 + 1, w - 1)
        val y1 = min(y0 + 1, h - 1)
        val ax = ((cx - x0) * 256).toInt()
        val ay = ((cy - y0) * 256).toInt()
        val p00 = src[y0 * w + x0]
        val p10 = src[y0 * w + x1]
        val p01 = src[y1 * w + x0]
        val p11 = src[y1 * w + x1]
        fun mix(shift: Int): Int {
            val top = (p00 shr shift and 255) * (256 - ax) + (p10 shr shift and 255) * ax
            val bottom = (p01 shr shift and 255) * (256 - ax) + (p11 shr shift and 255) * ax
            return (top * (256 - ay) + bottom * ay + 32768) shr 16
        }
        return (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }
}
