package net.maxeo.casadoc.retouch

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.math.abs

/** Un PNG scritto a strisce, a 8 bit per colore; con la trasparenza solo se [alpha]. */
class PngWriter(private val out: OutputStream, private val width: Int, height: Int, private val alpha: Boolean, exif: ExifBlock?, profile: ByteArray?, level: Int = 6, dpi: Int? = null) : StripWriter {
    private val step = if (alpha) 4 else 3
    private var before = ByteArray(width * step)
    private var now = ByteArray(width * step)
    private val tries = Array(4) { ByteArray(width * step) }
    private val deflater = Deflater(level)
    private val data = object : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
        override fun write(b: ByteArray, from: Int, size: Int) = chunk("IDAT", b.copyOfRange(from, from + size))
    }
    private val packed = DeflaterOutputStream(data, deflater, 1 shl 16)

    init {
        out.write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10))
        chunk("IHDR", int(width) + int(height) + byteArrayOf(8, if (alpha) 6 else 2, 0, 0, 0))
        if (profile != null) chunk("iCCP", "ICC".toByteArray() + byteArrayOf(0, 0) + ByteArrayOutputStream().also { b -> DeflaterOutputStream(b).use { it.write(profile) } }.toByteArray())
        if (exif != null) chunk("eXIf", exif.bytes)
        if (dpi != null) Math.round(dpi / 0.0254).toInt().let { chunk("pHYs", int(it) + int(it) + byteArrayOf(1)) }
    }

    private fun int(v: Int) = ByteArray(4) { (v ushr 24 - 8 * it).toByte() }

    private fun chunk(name: String, bytes: ByteArray) {
        val head = name.toByteArray()
        out.write(int(bytes.size))
        out.write(head)
        out.write(bytes)
        out.write(int(CRC32().apply { update(head); update(bytes) }.value.toInt()))
    }

    override fun rows(pixels: IntArray, count: Int) {
        for (y in 0 until count) {
            var i = 0
            for (x in 0 until width) {
                val p = pixels[y * width + x]
                now[i++] = p.toByte()
                now[i++] = (p shr 8).toByte()
                now[i++] = (p shr 16).toByte()
                if (alpha) now[i++] = (p ushr 24).toByte()
            }
            row()
            before = now.also { now = before }
        }
    }

    /** Per ogni riga il filtro che lascia i numeri più piccoli: di solito è quello che si comprime meglio. */
    private fun row() {
        val sums = IntArray(4)
        for (i in now.indices) {
            val v = now[i].toInt() and 255
            val left = if (i < step) 0 else now[i - step].toInt() and 255
            val up = before[i].toInt() and 255
            val corner = if (i < step) 0 else before[i - step].toInt() and 255
            val p = left + up - corner
            val dl = abs(p - left)
            val du = abs(p - up)
            val dc = abs(p - corner)
            val near = if (dl <= du && dl <= dc) left else if (du <= dc) up else corner
            set(0, i, v, sums)
            set(1, i, v - left, sums)
            set(2, i, v - up, sums)
            set(3, i, v - near, sums)
        }
        val best = sums.indices.minBy { sums[it] }
        packed.write(if (best == 3) 4 else best)
        packed.write(tries[best])
    }

    private fun set(filter: Int, i: Int, v: Int, sums: IntArray) {
        val b = v.toByte()
        tries[filter][i] = b
        sums[filter] += abs(b.toInt())
    }

    override fun finish() {
        packed.finish()
        deflater.end()
        chunk("IEND", ByteArray(0))
    }
}
