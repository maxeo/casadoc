package net.maxeo.casadoc.export

import net.maxeo.casadoc.retouch.StripWriter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.Deflater

/**
 * Un TIFF per la stampa: RGB a 8 bit, con la trasparenza se [alpha], compresso senza perdere niente se [compress]. Scrive su un file perché
 * l'indice, in fondo, va segnato in cima.
 */
class TiffWriter(
    file: File, private val width: Int, private val height: Int, private val alpha: Boolean, private val compress: Boolean, private val dpi: Int?, private val profile: ByteArray?,
) : StripWriter, AutoCloseable {
    private val step = if (alpha) 4 else 3
    private val out = RandomAccessFile(file, "rw").apply { setLength(0) }
    // strisce di circa un quarto di megabyte
    private val perStrip = ((1 shl 18) / (width * step)).coerceAtLeast(1)
    private val strip = ByteArray(perStrip * width * step)
    private var held = 0
    private val offsets = ArrayList<Long>()
    private val sizes = ArrayList<Long>()

    init {
        out.write(byteArrayOf('I'.code.toByte(), 'I'.code.toByte(), 42, 0, 0, 0, 0, 0))
    }

    override fun rows(pixels: IntArray, count: Int) {
        for (y in 0 until count) {
            var i = held * width * step
            for (x in 0 until width) {
                val p = pixels[y * width + x]
                strip[i++] = p.toByte()
                strip[i++] = (p shr 8).toByte()
                strip[i++] = (p shr 16).toByte()
                if (alpha) strip[i++] = (p ushr 24).toByte()
            }
            if (++held == perStrip) flush()
        }
    }

    private fun flush() {
        if (held == 0) return
        val size = held * width * step
        offsets += out.filePointer
        if (compress) {
            val deflater = Deflater(6)
            deflater.setInput(strip, 0, size)
            deflater.finish()
            val packed = ByteArrayOutputStream(size / 2)
            val part = ByteArray(1 shl 15)
            while (!deflater.finished()) packed.write(part, 0, deflater.deflate(part))
            deflater.end()
            out.write(packed.toByteArray())
            sizes += packed.size().toLong()
        } else {
            out.write(strip, 0, size)
            sizes += size.toLong()
        }
        held = 0
    }

    private class Field(val tag: Int, val type: Int, val count: Int, val data: ByteArray)

    private fun bytes(values: List<Long>, size: Int) = ByteArray(values.size * size) { (values[it / size] ushr 8 * (it % size)).toByte() }
    private fun short(tag: Int, vararg v: Int) = Field(tag, 3, v.size, bytes(v.map { it.toLong() }, 2))
    private fun long(tag: Int, vararg v: Long) = Field(tag, 4, v.size, bytes(v.toList(), 4))
    private fun ratio(tag: Int, top: Int) = Field(tag, 5, 1, bytes(listOf(top.toLong(), 1L), 4))

    private fun even() {
        if (out.filePointer % 2 != 0L) out.write(0)
    }

    override fun finish() {
        flush()
        val fields = listOfNotNull(
            long(256, width.toLong()), long(257, height.toLong()),
            short(258, *IntArray(step) { 8 }), short(259, if (compress) 8 else 1), short(262, 2),
            long(273, *offsets.toLongArray()), short(277, step), long(278, perStrip.toLong()), long(279, *sizes.toLongArray()),
            ratio(282, dpi ?: 72), ratio(283, dpi ?: 72), short(284, 1), short(296, 2),
            // la trasparenza non è già moltiplicata nei colori
            short(338, 2).takeIf { alpha },
            profile?.let { Field(34675, 7, it.size, it) },
        )
        // i valori che non stanno nei quattro byte del campo vanno prima dell'indice
        val at = fields.map { f ->
            if (f.data.size <= 4) return@map null
            even()
            out.filePointer.also { out.write(f.data) }
        }
        even()
        val index = out.filePointer
        out.write(bytes(listOf(fields.size.toLong()), 2))
        fields.forEachIndexed { i, f ->
            out.write(bytes(listOf(f.tag.toLong(), f.type.toLong()), 2))
            out.write(bytes(listOf(f.count.toLong()), 4))
            val where = at[i]
            out.write(if (where != null) bytes(listOf(where), 4) else f.data.copyOf(4))
        }
        out.write(ByteArray(4))
        out.seek(4)
        out.write(bytes(listOf(index), 4))
    }

    override fun close() = out.close()
}
