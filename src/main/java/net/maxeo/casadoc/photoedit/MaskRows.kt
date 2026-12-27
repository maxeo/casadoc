package net.maxeo.casadoc.photoedit

import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.Box
import kotlin.math.ceil
import kotlin.math.floor

/** I valori di una maschera nei punti dell'immagine, da 0 a 255: le righe da [top] per [h], da [left] per [w]. Gli stessi conti degli shader. */
fun PixelStore.maskRows(m: Mask, left: Int, top: Int, w: Int, h: Int, into: IntArray = IntArray(w * h)): IntArray {
    if (m.place.exact) return read(m.pixels, 0, left - Math.round(m.place.c).toInt(), top - Math.round(m.place.f).toInt(), w, h, into, m.outside)
    val file = file(m.pixels.name)
    var level = 0
    while (level + 1 < file.levelCount && m.place.zoom * (2 shl level) <= 1.0001) level++
    val s = 1.0 / (1 shl level)
    val back = m.place.inverse().then(Affine.scale(s))
    val area = back.around(Box(left.toDouble(), top.toDouble(), left + w.toDouble(), top + h.toDouble()))
    val (pw, ph) = file.widthAt(level) to file.heightAt(level)
    val x0 = (floor(area.left).toInt() - 1).coerceIn(0, pw - 1)
    val y0 = (floor(area.top).toInt() - 1).coerceIn(0, ph - 1)
    val x1 = (ceil(area.right).toInt() + 1).coerceIn(x0 + 1, pw)
    val y1 = (ceil(area.bottom).toInt() + 1).coerceIn(y0 + 1, ph)
    val part = read(m.pixels, level, x0, y0, x1 - x0, y1 - y0)
    fun at(x: Int, y: Int) = part[(y.coerceIn(0, ph - 1).coerceIn(y0, y1 - 1) - y0) * (x1 - x0) + x.coerceIn(0, pw - 1).coerceIn(x0, x1 - 1) - x0]
    val (stepX, stepY) = kotlin.math.hypot(back.a, back.b) to kotlin.math.hypot(back.d, back.e)
    for (y in 0 until h) for (x in 0 until w) {
        val px = back.x(left + x + 0.5, top + y + 0.5)
        val py = back.y(left + x + 0.5, top + y + 0.5)
        val edge = (minOf(px, pw - px) / stepX + 0.5).coerceIn(0.0, 1.0) * (minOf(py, ph - py) / stepY + 0.5).coerceIn(0.0, 1.0)
        val value = if (edge <= 0) 0.0 else {
            val ix = floor(px - 0.5).toInt()
            val iy = floor(py - 0.5).toInt()
            val fx = px - 0.5 - ix
            val fy = py - 0.5 - iy
            (at(ix, iy) * (1 - fx) + at(ix + 1, iy) * fx) * (1 - fy) + (at(ix, iy + 1) * (1 - fx) + at(ix + 1, iy + 1) * fx) * fy
        }
        into[y * w + x] = Math.round(m.outside + (value - m.outside) * edge).toInt()
    }
    return into
}
