package net.maxeo.casadoc.view.xps

import net.maxeo.casadoc.view.Layout
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.book.Books
import net.maxeo.casadoc.view.book.u16
import net.maxeo.casadoc.view.book.u32
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.random.Random

class XpsReaderTest {
    private val guid = "01234567-89AB-CDEF-0123-456789ABCDEF"

    /** Tre disegni larghi uguali; «A» è il primo, «B» il secondo. */
    private fun font(): ByteArray {
        val tables = sortedMapOf(
            "head" to Books.Bytes().u32(0x10000, 0, 0, 0x5F0F3CF5).u16(0, 1000).zeros(50).u16(0, 0).toByteArray(),
            "hhea" to Books.Bytes().u32(0x10000).u16(800, 0xFF38).zeros(34).u16(1).toByteArray(),
            "maxp" to Books.Bytes().u32(0x10000).u16(3).zeros(32).toByteArray(),
            "hmtx" to Books.Bytes().u16(500, 0, 0, 0).toByteArray(),
            "loca" to Books.Bytes().u16(0, 0, 0, 0).toByteArray(),
            "glyf" to ByteArray(4),
            "cmap" to Books.Bytes().u16(0, 1, 3, 1).u32(12).u16(4, 32, 0, 4, 4, 1, 0, 66, 0xFFFF, 0, 65, 0xFFFF, 0xFFC0, 1, 0, 0).toByteArray(),
        )
        val out = Books.Bytes().u32(0x10000).u16(tables.size, 0, 0, 0)
        var at = 12 + tables.size * 16
        for ((name, t) in tables) {
            out.text(name).u32(0, at.toLong(), t.size.toLong())
            at += (t.size + 3) / 4 * 4
        }
        for (t in tables.values) out.bytes(t).zeros((out.size + 3) / 4 * 4)
        return out.toByteArray()
    }

    private fun hidden(b: ByteArray): ByteArray {
        val key = guid.replace("-", "").chunked(2).map { it.toInt(16) }.reversed()
        return b.copyOf().also { for (i in 0 until 32) it[i] = (it[i].toInt() xor key[i % 16]).toByte() }
    }

    private fun document(vararg pages: String, more: List<Pair<String, Any>> = emptyList()): ByteArray = Books.zip(
        "_rels/.rels" to "<Relationships><Relationship Id='r' Type='http://schemas.microsoft.com/xps/2005/06/fixedrepresentation' Target='/Seq.fdseq'/></Relationships>",
        "Seq.fdseq" to "<FixedDocumentSequence><DocumentReference Source='Documents/1/Doc.fdoc'/></FixedDocumentSequence>",
        "Documents/1/Doc.fdoc" to "<FixedDocument>${pages.indices.joinToString("") { "<PageContent Source='Pages/${it + 1}.fpage' Width='400' Height='600'/>" }}</FixedDocument>",
        "Resources/$guid.odttf" to hidden(font()), "Resources/a.png" to Books.PNG,
        *pages.mapIndexed { i, p -> "Documents/1/Pages/${i + 1}.fpage" to "<FixedPage xmlns:x='http://x' Width='400' Height='${600 + i * 100}'>$p</FixedPage>" }.toTypedArray(), *more.toTypedArray(),
    )

    private fun open(bytes: ByteArray) = XpsReader.open(Books.file(bytes, "xps"), "a.xps")

    private fun draw(page: String) = open(document(page)).use { it.html(0) }

    private fun glyphs(attributes: String) = draw("<Glyphs FontUri='/Resources/$guid.odttf' FontRenderingEmSize='20' OriginX='10' OriginY='50' Fill='#FF102030' $attributes/>")

    @Test fun pages() = open(document("<Path/>", "<Path/>")).use {
        assertEquals(Layout.SLIDES, it.info.layout)
        assertEquals(listOf("Pagina 1", "Pagina 2"), it.info.parts)
        assertEquals(400.0, it.info.width, 0.0)
        assertEquals(600.0, it.info.height, 0.0)
        assertTrue(it.html(1), "viewBox=\"0 0 400 700\"" in it.html(1))
    }

    @Test fun text() {
        assertTrue(glyphs("UnicodeString='AB'").contains("y=\"50\" x=\"10 20\">AB</text>"))
        // avanzamento e spostamenti sono centesimi della grandezza
        assertTrue(glyphs("UnicodeString='AB' Indices=',100;,,10,20'").run { contains("x=\"10\">A<") && contains("y=\"46\" x=\"32\">B<") })
        // una legatura: due caratteri e un disegno, che non ha un carattere suo
        val ligature = glyphs("UnicodeString='ABA' Indices='(2:1)2;1'")
        assertTrue(ligature, "x=\"10\">${String(Character.toChars(XpsFont.PRIVATE + 2))}</text>" in ligature && "x=\"20\">A</text>" in ligature)
        assertTrue(glyphs("UnicodeString='{}&lt;A' Indices='1'"), "&lt;" !in glyphs("UnicodeString='{}&lt;A' Indices='1'"))
        assertTrue(glyphs("UnicodeString='A' StyleSimulations='ItalicSimulation'"), "translate(0 50) skewX(-20)" in glyphs("UnicodeString='A' StyleSimulations='ItalicSimulation'"))
        assertTrue(glyphs("UnicodeString='A' IsSideways='true'"), "rotate(-90)" in glyphs("UnicodeString='A' IsSideways='true'"))
        assertTrue("class=\"plain\"" in draw("<Glyphs FontUri='/no.odttf' FontRenderingEmSize='20' OriginX='1' OriginY='5' Fill='#000' UnicodeString='ciao'/>"))
    }

    @Test fun fonts() {
        assertArrayEquals(font(), XpsFonts.readable(hidden(font()), "/Resources/$guid.odttf"))
        open(document("<Glyphs FontUri='/Resources/$guid.odttf' FontRenderingEmSize='20' OriginX='1' OriginY='5' Fill='#000' UnicodeString='A'/>")).use { page ->
            val address = page.html(0).substringAfter("src:url(res/").substringBefore(')')
            val web = page.resource(address)!!.bytes
            val again = XpsFont(web)
            assertEquals(listOf(1, 2, 0, 2), listOf(65, 66, 67, XpsFont.PRIVATE + 2).map(again::glyph))
            assertEquals(setOf("OS/2", "cmap", "glyf", "head", "hhea", "hmtx", "loca", "maxp", "name", "post"), (0 until web.u16(4)).map { String(web, 12 + it * 16, 4) }.toSet())
            assertTrue((0 until web.u16(4)).all { web.u32(20 + it * 16) % 4 == 0L })
        }
    }

    @Test fun shapes() {
        val out = draw("""<FixedPage.Resources><ResourceDictionary><SolidColorBrush x:Key='b' Color='#80FF0000'/><MatrixTransform x:Key='m' Matrix='1,0,0,1,5,6'/></ResourceDictionary></FixedPage.Resources>
            <Canvas RenderTransform='2,0,0,2,0,0' Opacity='0.5' Clip='M 0,0 L 9,0 9,9 z'><Path Data='F1 M 0,0 L 10,10 A 5,5 0 0 1 3,3 z' Fill='{StaticResource b}' RenderTransform='{StaticResource m}'/></Canvas>
            <Path Stroke='sc#1,0,0' StrokeThickness='2' StrokeDashArray='1 2'><Path.Data><PathGeometry><PathFigure StartPoint='1,2' IsClosed='true'><PolyLineSegment Points='3,4 5,6'/><ArcSegment Size='1,1' Point='9,9' SweepDirection='Clockwise'/></PathFigure></PathGeometry></Path.Data></Path>""")
        assertTrue(out, "transform=\"matrix(2 0 0 2 0 0)\" clip-path=\"url(#x0-0)\" opacity=\"0.5\"" in out && "transform=\"matrix(1 0 0 1 5 6)\"" in out)
        assertTrue(out, "<path d=\" M 0 0 L 10 10 A 5 5 0 0 1 3 3 z\" fill=\"#FF0000\" fill-opacity=\"0.502\"/>" in out)
        assertTrue(out, "d=\"M1 2L3 4 5 6A1 1 0 0 1 9 9Z\" fill=\"none\" stroke=\"rgb(255 0 0)\" stroke-width=\"2\"" in out && "stroke-dasharray=\"2 4\"" in out)
    }

    @Test fun brushes() {
        val gradient = draw("<Path Data='M 0,0 L 9,9 9,0 z'><Path.Fill><RadialGradientBrush MappingMode='Absolute' Center='5,5' GradientOrigin='5,7' RadiusX='4' RadiusY='2'><RadialGradientBrush.GradientStops><GradientStop Color='#FFF' Offset='0'/><GradientStop Color='#00000000' Offset='1'/></RadialGradientBrush.GradientStops></RadialGradientBrush></Path.Fill></Path>")
        assertTrue(gradient, "fy=\"9\" r=\"4\"" in gradient && "scale(1 0.5)" in gradient && "fill=\"url(#x0-0)\"" in gradient && "stop-opacity=\"0\"" in gradient)
        val image = draw("<Path Data='M 0,0 L 9,9 9,0 z'><Path.Fill><ImageBrush ImageSource='/Resources/a.png' Viewbox='0,0,1,1' Viewport='0,0,9,9' ViewboxUnits='Absolute'/></Path.Fill></Path>")
        assertTrue(image, "<image href=\"res/image/" in image && "viewBox=\"0 0 1 1\"" in image && "clip-path" in image)
        val visual = draw("<Path Data='M 0,0 L 9,9 9,0 z'><Path.Fill><VisualBrush TileMode='FlipX' Viewbox='0,0,1,1' Viewport='0,0,2,2'><VisualBrush.Visual><Path Data='M 0,0 L 1,1' Fill='#123456'/></VisualBrush.Visual></VisualBrush></Path.Fill></Path>")
        assertTrue(visual, "<pattern" in visual && "width=\"4\" height=\"2\"" in visual && "#123456" in visual.substringBefore("</defs>") && "#123456" !in visual.substringAfter("</defs>"))
    }

    @Test fun hostile() {
        val out = draw("""<Path Data='M 0,0&quot; onload=&quot;x()' Fill='#000&quot;/&gt;&lt;script&gt;'/><script>x()</script><Path Data='M0,0' Fill='#000' FixedPage.NavigateUri='javascript:x()'/>
            <Path Data='M0,0 L1,1' Fill='#000' FixedPage.NavigateUri='https://a.it/&quot;x'/><Glyphs FontRenderingEmSize='9' OriginX='1' OriginY='1' Fill='#000' UnicodeString='&lt;script&gt;'/>""")
        assertFalse(out, "<script" in out || "onload" in out || "javascript" in out)
        assertTrue(out, "<a href=\"https://a.it/&quot;x\">" in out && "&lt;script&gt;" in out)
        // un pennello che contiene sé stesso
        draw("<FixedPage.Resources><ResourceDictionary><VisualBrush x:Key='v' Viewbox='0,0,1,1' Viewport='0,0,2,2'><VisualBrush.Visual><Path Data='M 0,0 L 1,1' Fill='{StaticResource v}'/></VisualBrush.Visual></VisualBrush></ResourceDictionary></FixedPage.Resources><Path Data='M 0,0 L 1,1' Fill='{StaticResource v}'/>")
    }

    @Test fun piecesAndDamage() {
        val page = "<FixedPage Width='100' Height='200'><Path Data='M 0,0 L 1,1' Fill='#ABCDEF'/></FixedPage>"
        val split = Books.zip("a.fdseq" to "<FixedDocumentSequence><DocumentReference Source='/a.fdoc'/></FixedDocumentSequence>", "a.fdoc" to "<FixedDocument><PageContent Source='1.fpage'/></FixedDocument>",
            "1.fpage/[1].last.piece" to page.drop(40), "1.fpage/[0].piece" to page.take(40))
        open(split).use {
            assertEquals(100.0, it.info.width, 0.0)
            assertTrue("#ABCDEF" in it.html(0))
        }
        assertThrows(UnreadableException::class.java) { open(Books.zip("a.txt" to "x")) }
        open(document("<Path")).use { assertTrue("danneggiata" in it.html(0)) }

        val random = Random(3)
        repeat(300) {
            val broken = font().also { b -> repeat(3) { b[random.nextInt(b.size)] = random.nextInt().toByte() } }
            runCatching { XpsFont(broken).web() }.onFailure { assertTrue(it.stackTraceToString(), it is UnreadableException || it is IndexOutOfBoundsException) }
        }
        val whole = document("<Path/>")
        for (cut in 0 until whole.size step 60) runCatching { open(whole.copyOf(cut)).close() }.onFailure { assertTrue(it.toString(), it is UnreadableException || it is IOException) }
    }

    @Test(timeout = 10_000) fun overlappingCharacterRanges() {
        val groups = 20_000
        val sizes = listOf("cmap" to 28 + groups * 12, "glyf" to 4, "head" to 54, "hhea" to 36, "hmtx" to 4, "maxp" to 6)
        val b = java.nio.ByteBuffer.allocate(12 + sizes.size * 16 + sizes.sumOf { it.second })
        b.putInt(0x10000).putShort(sizes.size.toShort()).position(12)
        val at = HashMap<String, Int>()
        var next = 12 + sizes.size * 16
        for ((name, size) in sizes) {
            b.put(name.toByteArray()).putInt(0).putInt(next).putInt(size)
            at[name] = next
            next += size
        }
        b.putShort(at["head"]!! + 18, 1000).putShort(at["hhea"]!! + 34, 1).putShort(at["maxp"]!! + 4, -1)
        val cmap = at["cmap"]!!
        b.putShort(cmap + 2, 1).putShort(cmap + 4, 3).putShort(cmap + 6, 10).putInt(cmap + 8, 12).putShort(cmap + 12, 12).putInt(cmap + 24, groups)
        for (i in 0 until groups) b.putInt(cmap + 28 + i * 12, 0).putInt(cmap + 32 + i * 12, 0x10FFFF).putInt(cmap + 36 + i * 12, 1)
        assertEquals(66, XpsFont(b.array()).glyph(65))
    }
}
