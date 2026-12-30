package net.maxeo.casadoc.camera

import java.util.stream.IntStream

/**
 * Un cubo di colori come quelli di [net.maxeo.casadoc.video.Grade.cube], da passare su molti punti: gli stessi conti dello shader, fatti con gli interi.
 * [side] è il suo lato.
 */
internal class ColorTable(private val cube: IntArray, private val side: Int) {
    // per ogni valore da 0 a 255 il punto del cubo che gli sta sotto, e quanto è lontano da lui in [PARTS]
    private val low = IntArray(256) { minOf(it * (side - 1) / 255, side - 2) }
    private val part = IntArray(256) { (it * (side - 1) * PARTS + 127) / 255 - low[it] * PARTS }

    /** Cambia i primi [count] di [pixels], scritti come 0xAARRGGBB, dividendo il lavoro fra i processori. */
    fun apply(pixels: IntArray, count: Int = pixels.size) {
        val chunks = (count + CHUNK - 1) / CHUNK
        IntStream.range(0, chunks).parallel().forEach { run(pixels, it * CHUNK, minOf(count, (it + 1) * CHUNK)) }
    }

    private fun run(pixels: IntArray, from: Int, to: Int) {
        val up = side
        val deep = side * side
        for (i in from until to) {
            val p = pixels[i]
            val r = p shr 16 and 255
            val g = p shr 8 and 255
            val b = p and 255
            val at = (low[b] * side + low[g]) * side + low[r]
            val x = part[r]
            val y = part[g]
            val z = part[b]
            val a0 = cube[at]
            val a1 = cube[at + 1]
            val b0 = cube[at + up]
            val b1 = cube[at + up + 1]
            val c0 = cube[at + deep]
            val c1 = cube[at + deep + 1]
            val d0 = cube[at + deep + up]
            val d1 = cube[at + deep + up + 1]
            var out = p and -0x1000000
            var shift = 16
            while (shift >= 0) {
                val near = ((a0 shr shift and 255) * (PARTS - x) + (a1 shr shift and 255) * x) * (PARTS - y) + ((b0 shr shift and 255) * (PARTS - x) + (b1 shr shift and 255) * x) * y
                val far = ((c0 shr shift and 255) * (PARTS - x) + (c1 shr shift and 255) * x) * (PARTS - y) + ((d0 shr shift and 255) * (PARTS - x) + (d1 shr shift and 255) * x) * y
                out = out or ((near * (PARTS - z) + far * z + HALF) / WHOLE shl shift)
                shift -= 8
            }
            pixels[i] = out
        }
    }

    private companion object {
        const val PARTS = 128
        const val WHOLE = PARTS * PARTS * PARTS
        const val HALF = WHOLE / 2
        const val CHUNK = 4096
    }
}
