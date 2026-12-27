package net.maxeo.casadoc.export

import net.maxeo.casadoc.convert.media.gifCompress
import net.maxeo.casadoc.retouch.StripWriter
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

/** Un PNG a tavolozza, a strisce: da 1 a 8 bit per punto secondo i colori. */
class IndexedPngWriter(private val out: OutputStream, private val width: Int, height: Int, palette: FewColors, edge: Int, dither: Int, dpi: Int?, level: Int = 9) : StripWriter {
    private val bits = if (palette.size <= 2) 1 else if (palette.size <= 4) 2 else if (palette.size <= 16) 4 else 8
    private val indexer = FewColors.Indexer(width, palette, edge, dither)
    private val line = ByteArray((width * bits + 7) / 8)
    private val deflater = Deflater(level)
    private val data = object : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
        override fun write(b: ByteArray, off: Int, len: Int) = chunk("IDAT", b.copyOfRange(off, off + len))
    }
    private val packed = DeflaterOutputStream(data, deflater, 1 shl 16)

    init {
        out.write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10))
        chunk("IHDR", int(width) + int(height) + byteArrayOf(bits.toByte(), 3, 0, 0, 0))
        if (dpi != null) chunk("pHYs", density(dpi))
        val shift = if (palette.clear) 1 else 0
        chunk("PLTE", ByteArray(palette.size * 3) { i ->
            val c = palette.colors.getOrElse(i / 3 - shift) { 0 }
            (c shr 16 - 8 * (i % 3)).toByte()
        })
        if (palette.clear) chunk("tRNS", byteArrayOf(0))
    }

    private fun int(v: Int) = ByteArray(4) { (v ushr 24 - 8 * it).toByte() }
    private fun density(dpi: Int) = int(perMeter(dpi)) + int(perMeter(dpi)) + byteArrayOf(1)

    private fun chunk(name: String, bytes: ByteArray) {
        val head = name.toByteArray()
        out.write(int(bytes.size))
        out.write(head)
        out.write(bytes)
        out.write(int(CRC32().apply { update(head); update(bytes) }.value.toInt()))
    }

    override fun rows(pixels: IntArray, count: Int) {
        for (y in 0 until count) {
            indexer.row(pixels, y * width)
            line.fill(0)
            for (x in 0 until width) {
                val at = x * bits
                line[at / 8] = (line[at / 8].toInt() or ((indexer.indices[x].toInt() and 255) shl 8 - bits - at % 8)).toByte()
            }
            packed.write(0)
            packed.write(line)
        }
    }

    override fun finish() {
        packed.finish()
        deflater.end()
        chunk("IEND", ByteArray(0))
    }
}

/** Una GIF di un'immagine ferma. */
class StillGifWriter(private val out: OutputStream, private val width: Int, height: Int, palette: FewColors, edge: Int, dither: Int) : StripWriter {
    private val indexer = FewColors.Indexer(width, palette, edge, dither)
    private val codes = ShortArray(width * height)
    private val bits = generateSequence(2) { it + 1 }.first { 1 shl it >= palette.size }
    private var line = 0

    init {
        out.write("GIF89a".toByteArray())
        short(width)
        short(height)
        out.write(0xF0 or (bits - 1))
        out.write(0)
        out.write(0)
        val shift = if (palette.clear) 1 else 0
        for (i in 0 until (1 shl bits)) {
            val c = palette.colors.getOrElse(i - shift) { 0 }
            out.write(c shr 16)
            out.write(c shr 8)
            out.write(c)
        }
        // il primo colore è il trasparente
        if (palette.clear) out.write(byteArrayOf(0x21, 0xF9.toByte(), 4, 1, 0, 0, 0, 0))
        out.write(0x2C)
        short(0)
        short(0)
        short(width)
        short(height)
        out.write(0)
    }

    private fun short(n: Int) {
        out.write(n)
        out.write(n shr 8)
    }

    override fun rows(pixels: IntArray, count: Int) {
        for (y in 0 until count) {
            indexer.row(pixels, y * width)
            for (x in 0 until width) codes[line * width + x] = (indexer.indices[x].toInt() and 255).toShort()
            line++
        }
    }

    override fun finish() {
        gifCompress(out, codes, bits)
        out.write(0x3B)
        out.flush()
    }
}

/** Un BMP a 24 bit, scritto dall'alto in basso (l'altezza negativa lo dice). I punti arrivano già opachi. */
class BmpWriter(private val out: OutputStream, private val width: Int, height: Int) : StripWriter {
    private val line = ByteArray((width * 3 + 3) / 4 * 4)

    init {
        val size = line.size.toLong() * height
        out.write('B'.code)
        out.write('M'.code)
        int((54 + size).toInt())
        int(0)
        int(54)
        int(40)
        int(width)
        int(-height)
        out.write(byteArrayOf(1, 0, 24, 0))
        int(0)
        int(size.toInt())
        int(2835)
        int(2835)
        int(0)
        int(0)
    }

    private fun int(v: Int) {
        for (i in 0..3) out.write(v ushr 8 * i)
    }

    override fun rows(pixels: IntArray, count: Int) {
        for (y in 0 until count) {
            for (x in 0 until width) {
                val p = pixels[y * width + x]
                line[x * 3] = (p shr 16).toByte()
                line[x * 3 + 1] = (p shr 8).toByte()
                line[x * 3 + 2] = p.toByte()
            }
            out.write(line)
        }
    }

    override fun finish() = out.flush()
}

/** Un TGA senza compressione, a 24 bit o a 32 con la trasparenza, dall'alto in basso. */
class TgaWriter(private val out: OutputStream, private val width: Int, height: Int, private val alpha: Boolean) : StripWriter {
    private val step = if (alpha) 4 else 3
    private val line = ByteArray(width * step)

    init {
        val head = ByteArray(18)
        head[2] = 2
        head[12] = width.toByte()
        head[13] = (width shr 8).toByte()
        head[14] = height.toByte()
        head[15] = (height shr 8).toByte()
        head[16] = (step * 8).toByte()
        head[17] = (if (alpha) 0x28 else 0x20).toByte()
        out.write(head)
    }

    override fun rows(pixels: IntArray, count: Int) {
        for (y in 0 until count) {
            for (x in 0 until width) {
                val p = pixels[y * width + x]
                line[x * step] = (p shr 16).toByte()
                line[x * step + 1] = (p shr 8).toByte()
                line[x * step + 2] = p.toByte()
                if (alpha) line[x * step + 3] = (p ushr 24).toByte()
            }
            out.write(line)
        }
    }

    override fun finish() {
        // la firma della seconda versione: dice che il quarto canale è trasparenza
        out.write(ByteArray(8) + "TRUEVISION-XFILE.".toByteArray() + byteArrayOf(0))
        out.flush()
    }
}

internal fun perMeter(dpi: Int) = Math.round(dpi / 0.0254).toInt()
