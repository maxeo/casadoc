package net.maxeo.casadoc.retouch

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.stream.IntStream
import kotlin.math.cos
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Chi scrive un'immagine a strisce, dall'alto in basso: Android sa scrivere solo quelle che stanno intere in memoria. */
interface StripWriter {
    /** Le prossime [count] righe, coi punti come in [LookTable]; nei JPEG a otto per volta, tranne le ultime. */
    fun rows(pixels: IntArray, count: Int)
    fun finish()
}

/** Un JPEG con i colori a piena risoluzione (4:4:4). Ogni fila di blocchi si comprime da sola, così ci lavorano tutti i processori. */
class JpegWriter(private val out: OutputStream, private val width: Int, private val height: Int, exif: ExifBlock?, profile: ByteArray?, quality: Int = 95, dpi: Int? = null) : StripWriter {
    private val scales = Array(2) { t -> FloatArray(64) }
    private var line = 0

    init {
        val percent = if (quality < 50) 5000 / quality else 200 - quality * 2
        val tables = arrayOf(LUMA, CHROMA).map { t -> IntArray(64) { ((t[it] * percent + 50) / 100).coerceIn(1, 255) } }
        for (t in 0..1) for (i in 0..63) scales[t][i] = 1f / (tables[t][i] * STEP[i / 8] * STEP[i % 8] * 8)
        marker(0xd8)
        val jfif = { units: Int, per: Int ->
            segment(0xe0, byteArrayOf('J'.code.toByte(), 'F'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 0, 1, 1, units.toByte(), (per shr 8).toByte(), per.toByte(), (per shr 8).toByte(), per.toByte(), 0, 0))
        }
        // i punti per pollice, se chiesti, stanno davanti a tutto
        if (dpi != null) jfif(1, dpi)
        if ((exif == null || !JpegFile.writeExif(out, exif)) && dpi == null) jfif(0, 1)
        if (profile != null) {
            val parts = profile.toList().chunked(65_000)
            parts.forEachIndexed { i, p -> segment(0xe2, "ICC_PROFILE".toByteArray() + byteArrayOf(0, (i + 1).toByte(), parts.size.toByte()) + p.toByteArray()) }
        }
        for (t in 0..1) segment(0xdb, byteArrayOf(t.toByte()) + ByteArray(64) { tables[t][ZIGZAG[it]].toByte() })
        segment(0xc0, byteArrayOf(8, (height shr 8).toByte(), height.toByte(), (width shr 8).toByte(), width.toByte(), 3, 1, 0x11, 0, 2, 0x11, 1, 3, 0x11, 1))
        for ((id, table) in listOf(0x00 to DC_LUMA, 0x10 to AC_LUMA, 0x01 to DC_CHROMA, 0x11 to AC_CHROMA)) segment(0xc4, byteArrayOf(id.toByte()) + table.lengths.map { it.toByte() } + table.values.map { it.toByte() })
        val interval = (width + 7) / 8
        segment(0xdd, byteArrayOf((interval shr 8).toByte(), interval.toByte()))
        segment(0xda, byteArrayOf(3, 1, 0, 2, 0x11, 3, 0x11, 0, 63, 0))
    }

    private fun marker(m: Int) {
        out.write(0xff)
        out.write(m)
    }

    private fun segment(m: Int, data: ByteArray) {
        marker(m)
        out.write(data.size + 2 shr 8)
        out.write(data.size + 2)
        out.write(data)
    }

    override fun rows(pixels: IntArray, count: Int) {
        val done = IntStream.range(0, (count + 7) / 8).parallel().mapToObj { Row(pixels, it * 8, count).encode() }.toArray()
        for (d in done) {
            if (line > 0) marker(0xd0 + (line - 1) % 8)
            (d as ByteArrayOutputStream).writeTo(out)
            line++
        }
    }

    override fun finish() = marker(0xd9)

    /** Una fila di blocchi. */
    private inner class Row(private val pixels: IntArray, private val top: Int, private val count: Int) {
        private val bytes = ByteArrayOutputStream(width * 4)
        private var bits = 0
        private var held = 0
        private val planes = Array(3) { FloatArray(64) }
        private val levels = IntArray(64)
        private val last = IntArray(3)

        fun encode(): ByteArrayOutputStream {
            val (py, pb, pr) = planes
            for (left in 0 until width step 8) {
                for (y in 0..7) {
                    // oltre il bordo si ripete l'ultimo punto
                    val row = minOf(top + y, count - 1) * width
                    for (x in 0..7) {
                        val p = pixels[row + minOf(left + x, width - 1)]
                        val r = (p and 255).toFloat()
                        val g = (p shr 8 and 255).toFloat()
                        val b = (p shr 16 and 255).toFloat()
                        val i = y * 8 + x
                        py[i] = 0.299f * r + 0.587f * g + 0.114f * b - 128
                        pb[i] = -0.168736f * r - 0.331264f * g + 0.5f * b
                        pr[i] = 0.5f * r - 0.418688f * g - 0.081312f * b
                    }
                }
                for (c in 0..2) block(c)
            }
            if (held > 0) put(0x7f, 7)
            return bytes
        }

        private fun put(code: Int, size: Int) {
            bits = bits shl size or (code and (1 shl size) - 1)
            held += size
            while (held >= 8) {
                val b = bits shr held - 8 and 255
                bytes.write(b)
                if (b == 0xff) bytes.write(0)
                held -= 8
            }
            bits = bits and (1 shl held) - 1
        }

        private fun number(v: Int, size: Int) = put(if (v < 0) v - 1 else v, size)

        private fun block(c: Int) {
            val d = planes[c]
            for (i in 0..7) turn(d, i * 8, 1)
            for (i in 0..7) turn(d, i, 8)
            val scale = scales[if (c == 0) 0 else 1]
            for (i in 0..63) (d[i] * scale[i]).let { levels[i] = if (it < 0) (it - 0.5f).toInt() else (it + 0.5f).toInt() }
            val dc = if (c == 0) DC_LUMA else DC_CHROMA
            val ac = if (c == 0) AC_LUMA else AC_CHROMA
            val step = levels[0] - last[c]
            last[c] = levels[0]
            val size = sizeOf(step)
            put(dc.code[size], dc.size[size])
            if (size > 0) number(step, size)
            var zeros = 0
            for (i in 1..63) {
                val v = levels[ZIGZAG[i]].coerceIn(-1023, 1023)
                if (v == 0) {
                    zeros++
                    continue
                }
                while (zeros > 15) {
                    put(ac.code[0xf0], ac.size[0xf0])
                    zeros -= 16
                }
                val n = sizeOf(v)
                val symbol = zeros shl 4 or n
                put(ac.code[symbol], ac.size[symbol])
                number(v, n)
                zeros = 0
            }
            if (zeros > 0) put(ac.code[0], ac.size[0])
        }

        private fun sizeOf(v: Int) = 32 - Integer.numberOfLeadingZeros(if (v < 0) -v else v)

        /** La trasformata coseno di otto valori (Arai, Agui e Nakajima); le scale che le mancano stanno in [scales]. */
        private fun turn(d: FloatArray, at: Int, by: Int) {
            val a0 = d[at] + d[at + 7 * by]
            val a7 = d[at] - d[at + 7 * by]
            val a1 = d[at + by] + d[at + 6 * by]
            val a6 = d[at + by] - d[at + 6 * by]
            val a2 = d[at + 2 * by] + d[at + 5 * by]
            val a5 = d[at + 2 * by] - d[at + 5 * by]
            val a3 = d[at + 3 * by] + d[at + 4 * by]
            val a4 = d[at + 3 * by] - d[at + 4 * by]
            val b0 = a0 + a3
            val b3 = a0 - a3
            val b1 = a1 + a2
            val b2 = a1 - a2
            d[at] = b0 + b1
            d[at + 4 * by] = b0 - b1
            val z1 = (b2 + b3) * 0.70710678f
            d[at + 2 * by] = b3 + z1
            d[at + 6 * by] = b3 - z1
            val c0 = a4 + a5
            val c1 = a5 + a6
            val c2 = a6 + a7
            val z5 = (c0 - c2) * 0.38268343f
            val z2 = 0.5411961f * c0 + z5
            val z4 = 1.306563f * c2 + z5
            val z3 = c1 * 0.70710678f
            val e1 = a7 + z3
            val e2 = a7 - z3
            d[at + 5 * by] = e2 + z2
            d[at + 3 * by] = e2 - z2
            d[at + by] = e1 + z4
            d[at + 7 * by] = e1 - z4
        }
    }

    private class Codes(val lengths: IntArray, val values: IntArray) {
        val code = IntArray(256)
        val size = IntArray(256)

        init {
            var next = 0
            var i = 0
            for (n in 1..16) {
                repeat(lengths[n - 1]) {
                    code[values[i]] = next++
                    size[values[i++]] = n
                }
                next = next shl 1
            }
        }
    }

    private companion object {
        /** Le scale della trasformata: 1, poi √2·cos(kπ/16). */
        val STEP = FloatArray(8) { if (it == 0) 1f else (sqrt(2.0) * cos(it * PI / 16)).toFloat() }

        val ZIGZAG = intArrayOf(0, 1, 8, 16, 9, 2, 3, 10, 17, 24, 32, 25, 18, 11, 4, 5, 12, 19, 26, 33, 40, 48, 41, 34, 27, 20, 13, 6, 7, 14, 21, 28, 35, 42, 49, 56, 57, 50, 43, 36, 29, 22, 15, 23, 30, 37, 44, 51, 58, 59, 52, 45, 38, 31, 39, 46, 53, 60, 61, 54, 47, 55, 62, 63)

        // le tabelle consigliate dalla norma (ITU T.81, allegato K), quelle che usano quasi tutti
        val LUMA = intArrayOf(16, 11, 10, 16, 24, 40, 51, 61, 12, 12, 14, 19, 26, 58, 60, 55, 14, 13, 16, 24, 40, 57, 69, 56, 14, 17, 22, 29, 51, 87, 80, 62, 18, 22, 37, 56, 68, 109, 103, 77, 24, 35, 55, 64, 81, 104, 113, 92, 49, 64, 78, 87, 103, 121, 120, 101, 72, 92, 95, 98, 112, 100, 103, 99)
        val CHROMA = IntArray(64) { 99 }.also { t -> intArrayOf(17, 18, 24, 47, 18, 21, 26, 66, 24, 26, 56, 99, 47, 66, 99, 99).forEachIndexed { i, v -> t[i / 4 * 8 + i % 4] = v } }
        val DC_LUMA = Codes(intArrayOf(0, 1, 5, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0), IntArray(12) { it })
        val DC_CHROMA = Codes(intArrayOf(0, 3, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0), IntArray(12) { it })
        val AC_LUMA = Codes(intArrayOf(0, 2, 1, 3, 3, 2, 4, 3, 5, 5, 4, 4, 0, 0, 1, 125), hex(
            "01020300041105122131410613516107227114328191a1082342b1c11552d1f02433627282090a161718191a25262728292a3435363738393a434445464748494a535455565758595a636465666768696a73747576777879" +
                "7a838485868788898a92939495969798999aa2a3a4a5a6a7a8a9aab2b3b4b5b6b7b8b9bac2c3c4c5c6c7c8c9cad2d3d4d5d6d7d8d9dae1e2e3e4e5e6e7e8e9eaf1f2f3f4f5f6f7f8f9fa"))
        val AC_CHROMA = Codes(intArrayOf(0, 2, 1, 2, 4, 4, 3, 4, 7, 5, 4, 4, 0, 1, 2, 119), hex(
            "000102031104052131061241510761711322328108144291a1b1c109233352f0156272d10a162434e125f11718191a262728292a35363738393a434445464748494a535455565758595a636465666768696a737475767778" +
                "797a82838485868788898a92939495969798999aa2a3a4a5a6a7a8a9aab2b3b4b5b6b7b8b9bac2c3c4c5c6c7c8c9cad2d3d4d5d6d7d8d9dae2e3e4e5e6e7e8e9eaf2f3f4f5f6f7f8f9fa"))

        fun hex(s: String) = s.chunked(2).map { it.toInt(16) }.toIntArray()
    }
}
