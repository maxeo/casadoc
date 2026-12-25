package net.maxeo.casadoc.photo.decode.jp2

import java.util.stream.IntStream

/** I coefficienti di una componente di una piastrella: interi con la trasformata 5/3, con la virgola con la 9/7. */
internal class Plane(val width: Int, val height: Int, val exact: Boolean) {
    val ints = if (exact) IntArray(width * height) else IntArray(0)
    val floats = if (exact) FloatArray(0) else FloatArray(width * height)

    /** Rimette insieme il livello largo [w] e alto [h]; [oddX] e [oddY]: comincia su un punto dispari. */
    fun join(w: Int, h: Int, oddX: Int, oddY: Int) {
        IntStream.range(0, (h + ROWS - 1) / ROWS).parallel().forEach { part ->
            val line = FloatArray(if (exact) 0 else w)
            val whole = IntArray(if (exact) w else 0)
            val low = (w + 1 - oddX) / 2
            for (y in part * ROWS until minOf(h, (part + 1) * ROWS)) {
                val at = y * width
                if (exact) {
                    for (i in 0 until low) whole[2 * i + oddX] = ints[at + i]
                    for (i in 0 until w - low) whole[2 * i + 1 - oddX] = ints[at + low + i]
                    lift53(whole, 1, w, oddX)
                    System.arraycopy(whole, 0, ints, at, w)
                } else {
                    for (i in 0 until low) line[2 * i + oddX] = floats[at + i]
                    for (i in 0 until w - low) line[2 * i + 1 - oddX] = floats[at + low + i]
                    lift97(line, 1, w, oddX)
                    System.arraycopy(line, 0, floats, at, w)
                }
            }
        }
        // le colonne a mazzi, che una alla volta salterebbero per tutta la memoria
        IntStream.range(0, (w + COLUMNS - 1) / COLUMNS).parallel().forEach { part ->
            val from = part * COLUMNS
            val n = minOf(COLUMNS, w - from)
            val low = (h + 1 - oddY) / 2
            fun place(y: Int) = if (y < low) 2 * y + oddY else 2 * (y - low) + 1 - oddY
            if (exact) {
                val some = IntArray(h * n)
                for (y in 0 until h) System.arraycopy(ints, y * width + from, some, place(y) * n, n)
                lift53(some, n, h, oddY)
                for (y in 0 until h) System.arraycopy(some, y * n, ints, y * width + from, n)
            } else {
                val some = FloatArray(h * n)
                for (y in 0 until h) System.arraycopy(floats, y * width + from, some, place(y) * n, n)
                lift97(some, n, h, oddY)
                for (y in 0 until h) System.arraycopy(some, y * n, floats, y * width + from, n)
            }
        }
    }

    // [n] file parallele di [size] valori, intrecciate; [odd] = 1: il primo è un valore alto
    private fun lift53(a: IntArray, n: Int, size: Int, odd: Int) {
        if (size == 1) {
            if (odd == 1) for (i in 0 until n) a[i] = a[i] shr 1
            return
        }
        for (p in odd until size step 2) {
            val l = (if (p > 0) p - 1 else p + 1) * n
            val r = (if (p < size - 1) p + 1 else p - 1) * n
            for (i in 0 until n) a[p * n + i] -= (a[l + i] + a[r + i] + 2) shr 2
        }
        for (p in 1 - odd until size step 2) {
            val l = (if (p > 0) p - 1 else p + 1) * n
            val r = (if (p < size - 1) p + 1 else p - 1) * n
            for (i in 0 until n) a[p * n + i] += (a[l + i] + a[r + i]) shr 1
        }
    }

    private fun lift97(a: FloatArray, n: Int, size: Int, odd: Int) {
        if (size == 1) {
            if (odd == 1) for (i in 0 until n) a[i] = a[i] / 2
            return
        }
        for (p in 0 until size) {
            val k = if (p and 1 == odd) K else 1 / K
            for (i in p * n until (p + 1) * n) a[i] *= k
        }
        for ((step, factor) in STEPS.withIndex()) for (p in (if (step % 2 == 0) odd else 1 - odd) until size step 2) {
            val l = (if (p > 0) p - 1 else p + 1) * n
            val r = (if (p < size - 1) p + 1 else p - 1) * n
            for (i in 0 until n) a[p * n + i] -= factor * (a[l + i] + a[r + i])
        }
    }

    private companion object {
        const val ROWS = 64
        const val COLUMNS = 16
        const val K = 1.230174105f
        val STEPS = floatArrayOf(0.443506852f, 0.882911075f, -0.052980118f, -1.586134342f)
    }
}
