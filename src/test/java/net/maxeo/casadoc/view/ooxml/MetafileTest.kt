package net.maxeo.casadoc.view.ooxml

import net.maxeo.casadoc.view.UnreadableException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.GZIPOutputStream
import java.util.zip.InflaterInputStream

class MetafileTest {
    private fun ints(vararg v: Int): ByteArray = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { v.forEach(::putInt) }.array()

    private fun shorts(vararg v: Int): ByteArray = ByteBuffer.allocate(v.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply { v.forEach { putShort(it.toShort()) } }.array()

    private fun float(v: Double) = v.toFloat().toRawBits()

    // ------------------------------------------------------------ EMF: 100 × 50 punti, un punto = 0,3 mm

    private fun emf(vararg records: ByteArray): ByteArray {
        val end = ints(14, 20, 0, 16, 20)
        return ints(1, 88, 0, 0, 99, 49, 0, 0, 3000, 1500, 0x464D4520, 0x10000, 88 + records.sumOf { it.size } + 20, records.size + 2, 1, 0, 0, 0, 1000, 500, 300, 150) + records.fold(ByteArray(0)) { a, b -> a + b } + end
    }

    private fun r(type: Int, vararg v: Int, data: ByteArray = ByteArray(0)) = ints(type, 8 + v.size * 4 + data.size) + ints(*v) + data

    private fun svg(vararg records: ByteArray) = Metafile.toSvg(emf(*records)).also { if (it != null) Xml.parse(it) }

    private fun has(svg: String?, vararg pieces: String) = pieces.forEach { assertTrue("manca «$it» in $svg", svg != null && it in svg) }

    private val red = r(39, 1, 0, 0x0000FF, 0) + r(37, 1)

    private fun text(value: String, x: Int, y: Int, options: Int = 0, step: Int = 0): ByteArray {
        val data = value.toByteArray(Charsets.UTF_16LE).let { it.copyOf((it.size + 3) / 4 * 4) }
        val dx = if (step == 0) ByteArray(0) else ints(*IntArray(value.length) { step })
        return r(84, 0, 0, 0, 0, 1, 0, 0, x, y, value.length, 76, options, 0, 0, 50, 20, if (step == 0) 0 else 76 + data.size, data = data + dx)
    }

    private fun font(height: Int, face: String, angle: Int = 0, charset: Int = 0) =
        r(82, 2, height, 0, angle, angle, 700, charset shl 24 or 1, 0, data = face.toByteArray(Charsets.UTF_16LE).copyOf(64)) + r(37, 2)

    @Test fun patternBlitFillsWithTheBrush() {
        val s = svg(red, r(76, 0, 0, 99, 49, 10, 20, 30, 40, 0x00F00021, *IntArray(14)))
        has(s, "viewBox=\"0 0 100 50\"", "M10 20 L40 20 40 60 10 60 Z\" fill=\"#ff0000\"")
    }

    @Test fun nothingToDrawIsNull() {
        assertNull(svg())
        assertNull(Metafile.toSvg(byteArrayOf(1, 2, 3, 4)))
        assertNull(Metafile.toSvg(ByteArray(200)))
        assertNull(Metafile.toSvg(ByteArray(0)))
    }

    @Test fun measuresFollowWindowAndWorld() {
        // 1000 unità = 100 punti, con lo zero spostato
        val s = svg(r(17, 8), r(9, 1000, 1000), r(11, 100, 100), r(10, 100, 0), red, r(43, 200, 100, 300, 200))
        has(s, "M10 10 L20 10 20 20 10 20 Z")
        // in millimetri le altezze vanno verso l'alto
        has(svg(r(17, 2), r(12, 0, 50), red, r(43, 0, 0, 30, 30)), "M0 50 L10 50 10 40 0 40 Z")
        has(svg(r(33), r(35, float(2.0), 0, 0, float(2.0), float(5.0), 0), red, r(43, 0, 0, 10, 10), r(34, -1), r(43, 0, 0, 10, 10)), "M5 0 L25 0 25 20 5 20 Z", "M0 0 L10 0 10 10 0 10 Z")
    }

    @Test fun linesAndPensJoin() {
        val s = svg(r(38, 3, 1, 2, 0, 0xFF0000) + r(37, 3), r(27, 1, 1), r(54, 5, 1), r(54, 5, 5))
        has(s, "M1 1 L5 1 L5 5\" fill=\"none\" stroke=\"#0000ff\" stroke-width=\"2\" stroke-dasharray=\"12 6\"")
    }

    @Test fun curvesArcsAndPaths() {
        val small = r(85, 0, 0, 0, 0, 4, data = shorts(0, 0, 0, 10, 10, 10, 10, 0))
        has(svg(small), "M0 0 C0 10 10 10 10 0")
        // da destra all'alto, in senso antiorario: un quarto
        has(svg(red, r(47, 0, 0, 20, 20, 20, 10, 10, 0)), "M20 10 C20 4.477 15.523 0 10 0 L10 10 Z")
        has(svg(r(59), r(27, 0, 0), r(54, 10, 0), r(54, 10, 10), r(61), r(60), red, r(62, 0, 0, 0, 0)), "M0 0 L10 0 L10 10 Z\" fill=\"#ff0000\"")
    }

    @Test fun clipping() {
        val s = svg(red, r(30, 0, 0, 20, 20), r(30, 10, 10, 40, 40), r(43, 0, 0, 50, 50), r(75, 0, 5), r(43, 1, 1, 2, 2))
        has(s, "M10 10H20V20H10Z", "clip-path=\"url(#g1)\"")
        assertEquals(1, "clip-path=".toRegex().findAll(s!!.substringAfter("</defs>")).count())
        val region = ints(32, 1, 2, 32, 0, 0, 30, 30, 0, 0, 10, 10, 20, 20, 30, 30)
        has(svg(red, r(75, region.size, 5, data = region), r(43, 0, 0, 50, 50)), "M0 0H10V10H0ZM20 20H30V30H20Z")
        // un buco in mezzo lascia quattro strisce
        has(svg(red, r(30, 0, 0, 30, 30), r(29, 10, 10, 20, 20), r(43, 0, 0, 50, 50)), "M0 0H30V10H0ZM0 10H10V20H0ZM20 10H30V20H20ZM0 20H30V30H0Z")
    }

    @Test fun texts() {
        val s = svg(r(24, 0x00FF00), font(-12, "Ari\"al"), r(22, 24), text("Però <1>\u0001", 5, 20, step = 6))
        has(s, ">Però &lt;1&gt;</text>", "x=\"5\" y=\"20\"", "font-size=\"12\"", "fill=\"#00ff00\"", "textLength=\"54\"", "font-weight=\"bold\"", "&#39;Ari&quot;al&#39;")
        has(svg(font(-12, "Arial", 900), r(22, 24), text("su", 5, 20)), "rotate(-90 5 20)")
        has(svg(font(-12, "Symbol", 0, 2), text("p", 5, 20)), ">π</text>")
        // coi numeri dei disegni non si sa che lettere siano
        assertNull(svg(text("abc", 5, 20, options = 0x10)))
    }

    private fun dib(width: Int, height: Int, depth: Int) = ints(40, width, height, depth shl 16 or 1, 0, 0, 0, 0, 0, 0)

    /** I punti del PNG incorporato, come argb; sul classpath di Android javax.imageio non c'è. */
    private fun pixels(svg: String?): (Int, Int) -> String {
        val data = Regex("data:image/png;base64,([^\"]+)").find(svg!!)!!.groupValues[1].let(Base64.getDecoder()::decode)
        val b = ByteBuffer.wrap(data)
        val width = b.getInt(16)
        val channels = if (data[25].toInt() == 6) 4 else 3
        val rows = InflaterInputStream(ByteArrayInputStream(data, 41, b.getInt(33))).readBytes()
        return { x, y ->
            val at = y * (1 + width * channels) + 1 + x * channels
            fun hex(i: Int) = "%02x".format(rows[at + i])
            (if (channels == 4) hex(3) else "ff") + hex(0) + hex(1) + hex(2)
        }
    }

    @Test fun bitmaps() {
        // 2 × 2 a 24 bit, scritta dal basso: sotto rosso e verde, sopra blu e bianco
        val rows = byteArrayOf(0, 0, -1, 0, -1, 0, 0, 0, -1, 0, 0, -1, -1, -1, 0, 0)
        fun stretch(info: ByteArray, bits: ByteArray, rop: Int, sy: Int = 0, sh: Int = 2) =
            r(81, 0, 0, 99, 49, 10, 10, 0, sy, 2, sh, 80, info.size, 80 + info.size, bits.size, 0, rop, 40, 20, data = info + bits)
        val s = svg(stretch(dib(2, 2, 24), rows, 0x00CC0020))
        has(s, "matrix(20 0 0 10 10 10)")
        val image = pixels(s)
        assertEquals(listOf("ff0000ff", "ffffffff", "ffff0000", "ff00ff00"), listOf(0 to 0, 1 to 0, 0 to 1, 1 to 1).map { (x, y) -> image(x, y) })
        has(svg(stretch(dib(2, 2, 24), rows, 0x008800C6)), "mix-blend-mode:multiply")
        // la prima riga contando dal basso è l'ultima dell'immagine
        has(svg(stretch(dib(2, 2, 24), rows, 0x00CC0020, 0, 1)), "viewBox=\"0 1 2 1\"")
        // compressa a corse: resta un BMP
        val packed = dib(2, 2, 8).also { it[16] = 1 } + ByteArray(1024)
        has(svg(stretch(packed, byteArrayOf(2, 1, 0, 0, 2, 2, 0, 1), 0x00CC0020)), "data:image/bmp;base64,Qk")
        // AlphaBlend: rosso a metà, già moltiplicato
        val blend = r(114, 0, 0, 9, 9, 0, 0, 10, 10, 0x01FF0000, 0, 0, float(1.0), 0, 0, float(1.0), 0, 0, 0, 0, 108, 40, 148, 4, 1, 1, data = dib(1, 1, 32) + ints(0x80800000.toInt()))
        assertEquals("80ff0000", pixels(svg(blend))(0, 0))
    }

    @Test fun compressed() {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(emf(red, r(43, 0, 0, 5, 5))) }
        has(Metafile.toSvg(out.toByteArray()), "#ff0000")
    }

    // ------------------------------------------------------------ WMF

    private fun w(function: Int, vararg v: Int, data: ByteArray = ByteArray(0)) = ints(3 + v.size + data.size / 2) + shorts(function, *v) + data

    private fun wmf(vararg records: ByteArray, placeable: Boolean = false): ByteArray {
        val body = records.fold(ByteArray(0)) { a, b -> a + b } + w(0)
        val head = if (placeable) ints(0x9AC6CDD7.toInt()) + shorts(0, 0, 0, 200, 100, 1440, 0, 0, 0) else ByteArray(0)
        return head + shorts(1, 9, 0x300) + ints((18 + body.size) / 2) + shorts(4) + ints(100) + shorts(0) + body
    }

    private fun words(s: String) = s.toByteArray(Charsets.ISO_8859_1).let { it.copyOf((it.size + 1) / 2 * 2) }

    @Test fun oldMetafiles() {
        val draw = arrayOf(w(0x02FA, 0, 4, 0, 0, 0), w(0x02FC, 0, 0x00FF, 0, 0), w(0x012D, 0), w(0x012D, 1), w(0x041B, 60, 80, 20, 40))
        val s = Metafile.toSvg(wmf(*draw, placeable = true))
        has(s, "viewBox=\"0 0 200 100\"", "width=\"13.333\"", "M40 20 L80 20 80 60 40 60 Z\" fill=\"#ff0000\"", "stroke=\"#000000\" stroke-width=\"4\"")
        // con la finestra spostata, e senza intestazione
        has(Metafile.toSvg(wmf(w(0x020B, 10, 10), w(0x020C, 100, 200), *draw)), "viewBox=\"0 0 200 100\"", "M30 10 L70 10")
        // senza nessuna misura vale quello che si è disegnato
        has(Metafile.toSvg(wmf(*draw)), "viewBox=\"40 20 40 40\"")
    }

    @Test fun oldTextsAndFreedObjects() {
        val symbol = w(0x02FB, -20, 0, 0, 0, 400, 0, 2 shl 8, 0, 0, data = words("Symbol\u0000\u0000"))
        val s = Metafile.toSvg(wmf(w(0x020C, 100, 200), w(0x02FC, 0, 0, 0, 0), w(0x01F0, 0), symbol, w(0x012D, 0), w(0x012E, 24), w(0x0521, 1, data = words("a") + shorts(30, 10)), w(0x0A32, 40, 10, 2, 0, data = words("bg") + shorts(9, 9))))
        has(s, ">α</text>", "x=\"10\" y=\"30\"", ">βγ</text>", "textLength=\"18\"")
    }

    @Test fun oldBitmaps() {
        val image = w(0x0F43, 0x0020, 0x00CC, 0, 1, 2, 0, 0, 50, 100, 5, 5, data = dib(2, 1, 1) + ints(0x0000FF, 0x00FF00) + ints(0x40))
        val s = Metafile.toSvg(wmf(w(0x020C, 100, 200), image))
        has(s, "matrix(50 0 0 50 5 5)")
        assertEquals(listOf("ff0000ff", "ff00ff00"), (0..1).map { pixels(s)(it, 0) })
    }

    /** Un disegno rovinato dà null o un SVG sano: mai una caduta, mai un'attesa senza fine. */
    @Test(timeout = 40_000) fun brokenFiles() {
        val good = listOf(
            emf(red, r(33), r(30, 0, 0, 20, 20), r(43, 0, 0, 50, 50), font(-12, "Arial"), text("prova", 1, 1, 6, 4), r(47, 0, 0, 20, 20, 20, 10, 10, 0), r(34, -1), r(85, 0, 0, 0, 0, 4, data = shorts(0, 0, 0, 10, 10, 10, 10, 0)),
                r(81, 0, 0, 99, 49, 10, 10, 0, 0, 2, 2, 80, 40, 120, 16, 0, 0x00CC0020, 40, 20, data = dib(2, 2, 24) + ByteArray(16))),
            wmf(w(0x020C, 100, 200), w(0x02FC, 0, 0xFF, 0, 0), w(0x012D, 0), w(0x041B, 60, 80, 20, 40), w(0x0324, 3, 0, 0, 9, 9, 0, 9), w(0x0521, 1, data = words("a") + shorts(30, 10)), placeable = true),
        )
        val random = java.util.Random(5)
        for (g in good) repeat(4000) {
            val bad = g.copyOf(if (it % 4 == 0) random.nextInt(g.size) else g.size)
            if (bad.isNotEmpty()) repeat(1 + it % 5) { bad[random.nextInt(bad.size)] = random.nextInt().toByte() }
            val s = Metafile.toSvg(bad) ?: return@repeat
            try {
                Xml.parse(s)
            } catch (e: UnreadableException) {
                throw AssertionError(s, e)
            }
            assertFalse(s, "NaN" in s)
        }
    }

    @Test(timeout = 10_000) fun manyClipsOfManyBoxes() {
        val region = Region(List(2_000) { doubleArrayOf(it * 2.0, 0.0, it * 2.0 + 1, 1.0) })
        MetafileCanvas().run {
            clipRegion(region, 5)
            repeat(3_000) { clipRegion(region, 1) }
        }
    }
}
