package net.maxeo.casadoc.convert.media

import java.io.OutputStream

/** I colori di una GIF, scelti fra quelli che ci sono davvero: si divide in due, ogni volta, il gruppo che ne ha di più diversi. */
internal class Palette private constructor(val colors: IntArray) {
    // il colore più vicino a ognuno dei 32768 che si distinguono, cercato la prima volta che serve
    private val nearest = ShortArray(1 shl 15) { -1 }

    fun indexOf(rgb: Int): Int {
        val key = key(rgb)
        if (nearest[key] >= 0) return nearest[key].toInt()
        val r = (key shr 10) * 255 / 31
        val g = (key shr 5 and 31) * 255 / 31
        val b = (key and 31) * 255 / 31
        var best = 0
        var least = Int.MAX_VALUE
        for (i in colors.indices) {
            val dr = r - (colors[i] shr 16 and 255)
            val dg = g - (colors[i] shr 8 and 255)
            val db = b - (colors[i] and 255)
            val d = dr * dr * 3 + dg * dg * 6 + db * db
            if (d < least) {
                least = d
                best = i
            }
        }
        nearest[key] = best.toShort()
        return best
    }

    /** Conta i colori dei fotogrammi e ne fa una tavolozza. */
    class Counter {
        private val counts = IntArray(1 shl 15)

        fun add(pixels: IntArray) {
            for (p in pixels) counts[key(p)]++
        }

        fun palette(size: Int): Palette {
            var boxes = listOf(counts.indices.filter { counts[it] > 0 })
            while (boxes.size < size) {
                val split = boxes.filter { it.size > 1 }.maxByOrNull { box -> box.sumOf { counts[it].toLong() }.let { Math.sqrt(it.toDouble()) } * spread(box).second } ?: break
                val shift = spread(split).first
                val sorted = split.sortedBy { it shr shift and 31 }
                val half = sorted.sumOf { counts[it].toLong() } / 2
                var sum = 0L
                val cut = sorted.indexOfFirst { sum += counts[it]; sum > half }.coerceIn(1, sorted.size - 1)
                boxes = boxes.filter { it !== split } + listOf(sorted.subList(0, cut), sorted.subList(cut, sorted.size))
            }
            return Palette(IntArray(boxes.size) { i ->
                val all = boxes[i].sumOf { counts[it].toLong() }.coerceAtLeast(1)
                fun mean(shift: Int) = (boxes[i].sumOf { counts[it].toLong() * ((it shr shift and 31) * 255 / 31) } / all).toInt()
                mean(10) shl 16 or (mean(5) shl 8) or mean(0)
            })
        }

        /** Il canale in cui i colori di [box] sono più distanti, e quanto. */
        private fun spread(box: List<Int>): Pair<Int, Int> = listOf(10, 5, 0).map { s ->
            var low = 31
            var high = 0
            for (c in box) {
                low = minOf(low, c shr s and 31)
                high = maxOf(high, c shr s and 31)
            }
            s to (high - low) * (if (s == 5) 3 else 2)
        }.maxBy { it.second }
    }

    private companion object {
        fun key(rgb: Int) = (rgb shr 19 and 31 shl 10) or (rgb shr 11 and 31 shl 5) or (rgb shr 3 and 31)
    }
}

/**
 * Scrive una GIF che si ripete, un fotogramma alla volta. I punti che non cambiano restano trasparenti: pesa molto meno e lo sfondo fermo non
 * sfarfalla. Le sfumature si fanno con una trama fissa, che da un fotogramma all'altro non si muove.
 */
internal class GifWriter(private val out: OutputStream, private val width: Int, private val height: Int, private val palette: Palette) {
    // l'ultimo indice è il trasparente
    private val clear = palette.colors.size
    private val bits = generateSequence(2) { it + 1 }.first { 1 shl it > clear }
    private val shown = ShortArray(width * height) { -1 }
    private val source = IntArray(width * height)

    init {
        out.write("GIF89a".toByteArray())
        short(width)
        short(height)
        out.write(0xF0 or (bits - 1))
        out.write(0)
        out.write(0)
        for (i in 0 until (1 shl bits)) {
            val c = palette.colors.getOrElse(i) { 0 }
            out.write(c shr 16)
            out.write(c shr 8)
            out.write(c)
        }
        // si ripete per sempre
        out.write(byteArrayOf(0x21, 0xFF.toByte(), 11) + "NETSCAPE2.0".toByteArray() + byteArrayOf(3, 1, 0, 0, 0))
    }

    /** Aggiunge un fotogramma che resta per [delay] centesimi di secondo. */
    fun frame(pixels: IntArray, delay: Int) {
        val codes = ShortArray(width * height)
        var left = width
        var right = -1
        var top = height
        var bottom = -1
        for (y in 0 until height) for (x in 0 until width) {
            val i = y * width + x
            // il rumore del video non è un cambiamento
            if (shown[i] >= 0 && near(pixels[i], source[i])) {
                codes[i] = clear.toShort()
                continue
            }
            source[i] = pixels[i]
            val index = palette.indexOf(dithered(pixels[i], TRAMA[(y and 7) * 8 + (x and 7)]))
            if (shown[i].toInt() == index) {
                codes[i] = clear.toShort()
                continue
            }
            shown[i] = index.toShort()
            codes[i] = index.toShort()
            left = minOf(left, x)
            right = maxOf(right, x)
            top = minOf(top, y)
            bottom = maxOf(bottom, y)
        }
        if (right < 0) {
            left = 0
            right = 0
            top = 0
            bottom = 0
        }
        out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0x05))
        short(delay)
        out.write(clear)
        out.write(0)
        out.write(0x2C)
        short(left)
        short(top)
        short(right - left + 1)
        short(bottom - top + 1)
        out.write(0)
        val area = ShortArray((right - left + 1) * (bottom - top + 1))
        for (y in top..bottom) System.arraycopy(codes, y * width + left, area, (y - top) * (right - left + 1), right - left + 1)
        compress(area)
    }

    fun finish() {
        out.write(0x3B)
        out.flush()
    }

    private fun near(a: Int, b: Int) = a == b || diff(a shr 16, b shr 16) <= NOISE && diff(a shr 8, b shr 8) <= NOISE && diff(a, b) <= NOISE

    private fun diff(a: Int, b: Int) = Math.abs((a and 255) - (b and 255))

    private fun dithered(rgb: Int, by: Int): Int {
        fun c(shift: Int) = ((rgb shr shift and 255) + by).coerceIn(0, 255) shl shift
        return c(16) or c(8) or c(0)
    }

    private fun short(n: Int) {
        out.write(n)
        out.write(n shr 8)
    }

    /** LZW, come lo vuole la GIF: codici sempre più lunghi, a blocchi di 255 byte. */
    private fun compress(codes: ShortArray) {
        out.write(bits)
        val reset = 1 shl bits
        val table = IntArray(TABLE) { -1 }
        val values = IntArray(TABLE)
        val block = ByteArray(255)
        var filled = 0
        var waiting = 0
        var held = 0
        var size = bits + 1
        var next = reset + 2
        fun byte(b: Int) {
            block[filled++] = b.toByte()
            if (filled == 255) {
                out.write(255)
                out.write(block)
                filled = 0
            }
        }
        fun code(c: Int) {
            waiting = waiting or (c shl held)
            held += size
            while (held >= 8) {
                byte(waiting and 255)
                waiting = waiting ushr 8
                held -= 8
            }
        }
        code(reset)
        var prefix = codes[0].toInt()
        for (i in 1 until codes.size) {
            val c = codes[i].toInt()
            val key = prefix shl 8 or c
            var slot = (key * 0x9E3779B1.toInt() ushr 19) and TABLE - 1
            while (table[slot] >= 0 && table[slot] != key) slot = slot + 1 and TABLE - 1
            if (table[slot] == key) {
                prefix = values[slot]
                continue
            }
            code(prefix)
            prefix = c
            if (next < 4096) {
                table[slot] = key
                values[slot] = next
                if (next == 1 shl size && size < 12) size++
                next++
            } else {
                code(reset)
                table.fill(-1)
                size = bits + 1
                next = reset + 2
            }
        }
        code(prefix)
        // chi legge ha aggiunto una voce anche per l'ultimo codice
        if (next == 1 shl size && size < 12) size++
        code(reset + 1)
        if (held > 0) byte(waiting and 255)
        if (filled > 0) {
            out.write(filled)
            out.write(block, 0, filled)
        }
        out.write(0)
    }

    private companion object {
        const val NOISE = 5
        const val TABLE = 1 shl 13

        /** La trama di Bayer 8×8, da -10 a 10. */
        val TRAMA = IntArray(64) { i ->
            val x = i and 7
            val y = i shr 3
            var v = 0
            for (b in 0..2) v = v or ((x xor y shr b and 1) shl (5 - b * 2)) or ((y shr b and 1) shl (4 - b * 2))
            (v * 21 / 64) - 10
        }
    }
}
