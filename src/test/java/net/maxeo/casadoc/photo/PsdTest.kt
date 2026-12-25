package net.maxeo.casadoc.photo

import net.maxeo.casadoc.photo.decode.Colors
import net.maxeo.casadoc.photo.decode.Decoders
import net.maxeo.casadoc.photo.decode.Input
import net.maxeo.casadoc.photo.decode.Pixels
import net.maxeo.casadoc.photo.decode.PsdDecoder
import net.maxeo.casadoc.photo.decode.argb
import net.maxeo.casadoc.photo.decode.gray
import net.maxeo.casadoc.photo.decode.rgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

/** File di Photoshop costruiti qui, in ogni modo di colore, profondità e compressione. */
class PsdTest {
    private val width = 23
    private val height = 11

    private class Layer(val left: Int, val top: Int, val width: Int, val height: Int, val color: Int, val alpha: Int, val opacity: Int = 255, val hidden: Boolean = false, val divider: Int = 0)

    // un valore diverso per canale e per punto
    private fun value(c: Int, x: Int, y: Int) = (x * (c + 3) * 5 + y * 17 + c * 40) and 255

    private fun out(block: DataOutputStream.() -> Unit) = ByteArrayOutputStream().also { DataOutputStream(it).block() }.toByteArray()

    private fun row(depth: Int, w: Int, sample: (Int) -> Int): ByteArray = when (depth) {
        1 -> ByteArray((w + 7) / 8) { b -> (0..7).fold(0) { v, i -> v shl 1 or if (b * 8 + i < w && sample(b * 8 + i) < 128) 1 else 0 }.toByte() }
        8 -> ByteArray(w) { sample(it).toByte() }
        16 -> out { for (x in 0 until w) writeShort(sample(x) * 257) }
        else -> out { for (x in 0 until w) writeFloat(sample(x) / 255f) }
    }

    private fun packed(row: ByteArray) = out { for (i in row.indices step 100) minOf(100, row.size - i).let { writeByte(it - 1); write(row, i, it) } }

    private fun differences(row: ByteArray, depth: Int): ByteArray = when (depth) {
        8 -> ByteArray(row.size) { (row[it] - if (it > 0) row[it - 1] else 0).toByte() }
        16 -> out {
            fun v(i: Int) = if (i < 0) 0 else (row[i].toInt() and 255 shl 8) or (row[i + 1].toInt() and 255)
            for (i in row.indices step 2) writeShort(v(i) - v(i - 2))
        }
        else -> ByteArray(row.size) { row[it % (row.size / 4) * 4 + it / (row.size / 4)] }.let { s -> ByteArray(s.size) { (s[it] - if (it > 0) s[it - 1] else 0).toByte() } }
    }

    private fun zip(b: ByteArray) = ByteArrayOutputStream().also { o -> DeflaterOutputStream(o, Deflater(6)).use { it.write(b) } }.toByteArray()

    private fun planes(depth: Int, compression: Int, rows: List<ByteArray>, large: Boolean) = out {
        writeShort(compression)
        when (compression) {
            0 -> rows.forEach(::write)
            1 -> rows.map(::packed).let { p ->
                p.forEach { if (large) writeInt(it.size) else writeShort(it.size) }
                p.forEach(::write)
            }
            2 -> write(zip(rows.fold(ByteArray(0), ByteArray::plus)))
            else -> write(zip(rows.map { differences(it, depth) }.fold(ByteArray(0), ByteArray::plus)))
        }
    }

    private fun psd(mode: Int, depth: Int, channels: Int, compression: Int, large: Boolean = false, palette: ByteArray = ByteArray(0), layers: List<Layer> = emptyList(), composite: Boolean = true, transparent: Boolean = false): ByteArray = out {
        // sul flusso di chi la chiama: i blocchi sono uno dentro l'altro
        fun DataOutputStream.size(n: Int) = if (large) writeLong(n.toLong()) else writeInt(n)
        writeBytes("8BPS")
        writeShort(if (large) 2 else 1)
        write(ByteArray(6))
        writeShort(channels)
        writeInt(height)
        writeInt(width)
        writeShort(depth)
        writeShort(mode)
        writeInt(palette.size)
        write(palette)
        val resources = out {
            writeBytes("8BIM")
            writeShort(1057)
            writeShort(0)
            writeInt(5)
            writeInt(1)
            writeByte(if (composite) 1 else 0)
            writeByte(0)
        }
        writeInt(resources.size)
        write(resources)
        val info = if (layers.isEmpty() && !transparent) ByteArray(0) else out {
            writeShort(if (transparent) -layers.size else layers.size)
            val data = layers.map { l -> (-1..2).map { c -> planes(depth, compression, List(l.height) { row(depth, l.width) { x -> if (c < 0) l.alpha else l.color shr (16 - c * 8) and 255 } }, large) } }
            for ((l, d) in layers.zip(data)) {
                writeInt(l.top); writeInt(l.left); writeInt(l.top + l.height); writeInt(l.left + l.width)
                writeShort(4)
                for (c in 0..3) { writeShort(c - 1); size(d[c].size) }
                writeBytes("8BIMnorm")
                writeByte(l.opacity); writeByte(0); writeByte(if (l.hidden) 2 else 0); writeByte(0)
                val extra = out {
                    writeInt(0); writeInt(0)
                    writeByte(4); writeBytes("nome"); write(ByteArray(3))
                    if (l.divider > 0) { writeBytes("8BIMlsct"); writeInt(4); writeInt(l.divider) }
                }
                writeInt(extra.size)
                write(extra)
            }
            data.flatten().forEach(::write)
        }
        val section = out {
            if (depth <= 8) { size(info.size); write(info); writeInt(0) } else {
                size(0); writeInt(0)
                writeBytes("8BIM" + if (depth == 16) "Lr16" else "Lr32")
                size(info.size)
                write(info)
            }
        }
        size(if (info.isEmpty()) 0 else section.size)
        if (info.isNotEmpty()) write(section)
        write(planes(depth, compression, (0 until channels).flatMap { c -> List(height) { y -> row(depth, width) { value(c, it, y) } } }, large))
    }

    private fun read(b: ByteArray, max: Int = 100_000): Pixels = Input(b).let { Decoders.decode(PsdDecoder, it, onPc, max) }

    private fun check(b: ByteArray, tolerance: Int = 0, color: (Int, Int) -> Int) {
        val d = distance(read(b), Pixels(width, height, IntArray(width * height) { color(it % width, it / width) }))
        assertTrue("scarto $d", d <= tolerance)
    }

    @Test fun everyDepthAndCompression() {
        for (large in listOf(false, true)) for (depth in listOf(8, 16)) for (compression in 0..3) check(psd(3, depth, 3, compression, large)) { x, y -> rgb(value(0, x, y), value(1, x, y), value(2, x, y)) }
        for (compression in 0..3) check(psd(3, 32, 3, compression)) { x, y -> rgb(Colors.tone(value(0, x, y) / 255f), Colors.tone(value(1, x, y) / 255f), Colors.tone(value(2, x, y) / 255f)) }
    }

    @Test fun everyColorMode() {
        check(psd(0, 1, 1, 1)) { x, y -> if (value(0, x, y) < 128) gray(0) else gray(255) }
        check(psd(1, 8, 1, 1)) { x, y -> gray(value(0, x, y)) }
        check(psd(8, 8, 1, 0)) { x, y -> gray(value(0, x, y)) }
        check(psd(2, 8, 1, 1, palette = ByteArray(768) { (it * 7).toByte() })) { x, y -> value(0, x, y).let { rgb(it * 7 and 255, (it + 256) * 7 and 255, (it + 512) * 7 and 255) } }
        check(psd(4, 8, 4, 1)) { x, y -> Colors.cmyk(255 - value(0, x, y), 255 - value(1, x, y), 255 - value(2, x, y), 255 - value(3, x, y)) }
        check(psd(9, 8, 3, 1)) { x, y -> Colors.lab(value(0, x, y) / 2.55f, value(1, x, y) - 128f, value(2, x, y) - 128f) }
    }

    @Test fun knownColors() {
        fun near(expected: Int, actual: Int, by: Int) = assertTrue("%08x invece di %08x".format(actual, expected), (0..2).all { kotlin.math.abs((expected shr it * 8 and 255) - (actual shr it * 8 and 255)) <= by })
        near(0xffffff, Colors.cmyk(0, 0, 0, 0), 1)
        near(0x000000, Colors.cmyk(255, 255, 255, 255), 14)
        // gli inchiostri pieni della stampa SWOP: il polinomio ci va vicino, e sul blu del giallo si scosta di 61
        near(0x00aeef, Colors.cmyk(255, 0, 0, 0), 12)
        near(0xec008c, Colors.cmyk(0, 255, 0, 0), 50)
        near(0xfff200, Colors.cmyk(0, 0, 255, 0), 62)
        near(0xffffff, Colors.lab(100f, 0f, 0f), 1)
        near(0x777777, Colors.lab(50f, 0f, 0f), 1)
        // rosso, verde e blu sRGB portati al bianco D50
        near(0xff0000, Colors.lab(54.29f, 80.81f, 69.89f), 2)
        near(0x0000ff, Colors.lab(29.57f, 68.30f, -112.03f), 2)
    }

    /** La trasparenza c'è solo se il numero dei livelli è negativo; la composita si toglie dal bianco. */
    @Test fun transparency() {
        val clear = read(psd(3, 8, 4, 1, layers = listOf(Layer(0, 0, 4, 4, 0, 255)), transparent = true))
        for (i in clear.argb.indices) assertEquals(value(3, i % width, i / width), clear.argb[i] ushr 24)
        assertTrue(read(psd(3, 8, 4, 1)).argb.all { it ushr 24 == 255 })
    }

    @Test fun layersWithoutComposite() {
        val layers = listOf(
            Layer(0, 0, width, height, 0x204060, 255),
            Layer(-3, -2, 10, 8, 0xff0000, 255, opacity = 128),
            Layer(5, 5, 100, 3, 0x00ff00, 51),
            Layer(0, 0, width, height, 0xffffff, 255, hidden = true),
            // un gruppo nascosto nasconde quello che ha dentro; i gruppi si leggono dall'alto
            Layer(0, 0, 0, 0, 0, 0, divider = 3), Layer(0, 0, width, height, 0xffff00, 255), Layer(0, 0, 0, 0, 0, 0, hidden = true, divider = 1),
        )
        fun mix(top: Int, under: Int, a: Int) = (top * a + under * (255 - a)) / 255
        for (depth in listOf(8, 16)) for (compression in 0..3) for (large in listOf(false, true)) check(psd(3, depth, 3, compression, large, layers = layers, composite = false), 2) { x, y ->
            var (r, g, b) = Triple(0x20, 0x40, 0x60)
            if (x < 7 && y < 6) { r = mix(255, r, 128); g = mix(0, g, 128); b = mix(0, b, 128) }
            if (x >= 5 && y in 5..7) { r = mix(0, r, 51); g = mix(255, g, 51); b = mix(0, b, 51) }
            rgb(r, g, b)
        }
        assertEquals(argb(128, 255, 0, 0), read(psd(3, 8, 3, 1, layers = layers.subList(1, 2), composite = false)).argb[0])
    }

    @Test fun huge() {
        val b = psd(3, 8, 3, 0)
        for (i in 14..21) b[i] = 0x7f
        assertTrue(runCatching { read(b) }.exceptionOrNull()!!.message!!.contains("troppo grande"))
        // dichiara 20000 × 20000 ma i dati finiscono subito: si riduce mentre legge e si tiene quello che c'è
        val c = psd(3, 8, 3, 0)
        for (at in listOf(14, 18)) { c[at + 2] = 0x4e; c[at + 3] = 0x20 }
        read(c).let { assertTrue(it.partial && it.width * it.height <= 100_000 && it.sourceWidth == 20_000) }
    }
}
