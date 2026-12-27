package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.cfb.i32
import net.maxeo.casadoc.view.legacy.PptSample.Companion.BOX
import net.maxeo.casadoc.view.legacy.PptSample.Companion.PLAIN
import net.maxeo.casadoc.view.legacy.PptSample.Companion.SCHEME
import net.maxeo.casadoc.view.legacy.PptSample.Companion.anchor
import net.maxeo.casadoc.view.legacy.PptSample.Companion.childAnchor
import net.maxeo.casadoc.view.legacy.PptSample.Companion.container
import net.maxeo.casadoc.view.legacy.PptSample.Companion.drawing
import net.maxeo.casadoc.view.legacy.PptSample.Companion.file
import net.maxeo.casadoc.view.legacy.PptSample.Companion.group
import net.maxeo.casadoc.view.legacy.PptSample.Companion.placeholder
import net.maxeo.casadoc.view.legacy.PptSample.Companion.properties
import net.maxeo.casadoc.view.legacy.PptSample.Companion.record
import net.maxeo.casadoc.view.legacy.PptSample.Companion.shape
import net.maxeo.casadoc.view.legacy.PptSample.Companion.slide
import net.maxeo.casadoc.view.legacy.PptSample.Companion.slideAtom
import net.maxeo.casadoc.view.legacy.PptSample.Companion.text
import net.maxeo.casadoc.view.powerpoint.PptxSample
import net.maxeo.casadoc.view.powerpoint.model.Geometry
import net.maxeo.casadoc.view.powerpoint.model.GroupElement
import net.maxeo.casadoc.view.powerpoint.model.Link
import net.maxeo.casadoc.view.powerpoint.model.PictureElement
import net.maxeo.casadoc.view.powerpoint.model.ShapeElement
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PptReaderTest {
    private fun title(text: String) = shape(1, BOX, PLAIN, text(0, text))

    private fun s(n: Int) = n.toShort()

    private fun ShapeElement.words() = text!!.paragraphs.map { p -> p.runs.joinToString("") { it.text } }

    @Test fun `titoli, misure, note, e di una slide salvata due volte vale l'ultima`() {
        val sample = PptSample(slide(title("Gita\u000Bal lago"), atom = slideAtom(notes = PptSample.NOTES)), slide(title("Versione vecchia")), slide())
        sample.notes = container(PptRecord.NOTES, drawing(shape(1, BOX, text(0, "non io")), shape(1, BOX, text(2, "Prima\rSeconda"))))
        val later = mapOf(1 to slide(title("Versione nuova")))
        for (user in listOf(true, false)) sample.use(sample.bytes(later, user = user)) { p ->
            assertEquals(listOf("Gita al lago", "Versione nuova", ""), p.titles)
            assertEquals(960.0, p.width, 0.01)
            assertEquals("Prima\nSeconda", p.slide(0).notes)
            assertEquals(listOf("Versione nuova"), (p.slide(1).elements.single() as ShapeElement).words())
        }
    }

    @Test fun `il testo eredita dal mastro livello per livello`() {
        // corpo: primo livello col punto, 24 punti e rosso di schema; il secondo cambia rientro e misura
        val levels = record(
            PptRecord.MASTER_STYLE, s(2),
            0x0D81 or 0x2000, s(1), s(0x2022), s(1), s(-80), s(240), s(0), 0x60001, s(1), s(24), 0x05000000,
            0x0500, s(600), s(400), 0x20000, s(20), instance = 1,
        )
        val style = record(PptRecord.TEXT_STYLE, 4, s(0), 0, 4, s(1), 0x800, s(2), 3, 0, 5, 0x40002, s(2), 0xFE00FF00.toInt())
        val sample = PptSample(slide(shape(1, BOX, PLAIN, text(1, "uno\rdue", style))))
        sample.master = container(PptRecord.MAIN_MASTER, slideAtom(), levels, SCHEME, drawing())
        val (first, second) = sample.only<ShapeElement>().text!!.paragraphs
        assertEquals("•", first.bullet)
        assertEquals("center", first.align)
        assertEquals(24.0, first.sizePt, 0.0)
        assertEquals(10.0, first.spaceBeforePt, 0.01)
        assertEquals(40.0, first.marginLeft, 0.01)
        assertEquals(-40.0, first.indent, 0.01)
        assertEquals("uno", first.runs.single().text)
        assertTrue(first.runs.single().bold)
        assertEquals("#ff0000", first.runs.single().color)
        assertEquals("right", second.align)
        assertEquals(100.0, second.marginLeft, 0.01)
        assertEquals(20.0, second.sizePt, 0.0)
        assertEquals("#00ff00", second.runs.single().color)
        assertTrue(second.runs.single().italic && second.runs.single().bold)
    }

    @Test fun `gli elenchi numerati contano da dove devono`() {
        fun numbered(on: Int, start: Int) = record(0, 0x3000000, s(on), s(3), s(start), 0, 0).drop(8).toByteArray()
        val numbers = record(PptRecord.TEXT_STYLE_9, record(0, 0, 0, 0).drop(8).toByteArray(), numbered(1, 4))
        val tags = container(PptRecord.CLIENT_DATA, container(PptRecord.TAGS, container(PptRecord.TAG, record(PptRecord.STRING, "___PPT9"), record(PptRecord.TAG_DATA, numbers))))
        // il secondo pezzo di testo rimanda alla voce uno (quattro bit in alto nello stile)
        val style = record(PptRecord.TEXT_STYLE, 8, s(0), 0, 2, 0, 6, 0x3C00, s(1 shl 10))
        val paragraphs = PptSample(slide(shape(1, BOX, tags, text(4, "a\rb\rc\r", style)))).only<ShapeElement>().text!!.paragraphs
        assertEquals(listOf(null, "4.\u00A0", "5.\u00A0", null), paragraphs.map { it.bullet })
    }

    @Test fun `forme, colori di schema, bordi e testo in mezzo`() {
        val sample = PptSample(
            slide(
                shape(3, anchor(600, 1200, 1200, 1800), properties(0x87 to 1, 0x181 to 0x8000005, 0x1C0 to 0x0000FF, 0x1CB to 19050, 0x1CE to 6), text(4, "dentro")),
                shape(2, BOX, PLAIN),
                shape(20, anchor(0, 0, 600, 0), properties(0x1D1 to 1), flags = 0x80),
                shape(2, BOX, properties(0x147 to 10800, 0x1FF to 0x80000)),
                shape(1, BOX, properties(0x3BF to 0x20002)),
                shape(1, BOX, flags = 8),
            )
        )
        val (ellipse, line, round) = sample.use { it.slide(0).elements.map { e -> e as ShapeElement } }.also { assertEquals(3, it.size) }
        assertEquals(Geometry.ELLIPSE, ellipse.geometry)
        assertEquals(listOf(100.0, 200.0, 100.0, 100.0), ellipse.frame.run { listOf(x, y, width, height) })
        assertEquals("#ff0000", ellipse.fill)
        assertEquals("2.0 #ff0000 dashed", ellipse.line!!.run { "$width $color ${dash.css}" })
        assertEquals("CENTER", ellipse.text!!.anchor.name)
        assertEquals(Geometry.LINE, line.geometry)
        assertTrue(line.tailArrow && !line.headArrow && line.frame.flipV)
        assertEquals(50.0, round.cornerRadius, 0.01)
        assertNull(round.line)
    }

    @Test fun `sfumature e tracciati a mano`() {
        fun array(size: Int, vararg values: Any, count: Int) = record(0, s(count), s(count), s(size), *values).drop(8).toByteArray()
        val gradient = properties(0x180 to 7, 0x181 to 0x0000FF, 0x183 to 0xFF0000, 0x18C to 100)
        val vertices = array(0xFFF0, s(0), s(0), s(100), s(0), s(50), s(100), count = 3)
        val segments = array(2, s(0x4000), s(0x0002), s(0x6001), s(0x8000), count = 4)
        val free = properties(0x142 to 100, 0x143 to 100, 0x145 to vertices, 0x146 to segments)
        val (shaded, drawn) = PptSample(slide(shape(1, BOX, gradient), shape(0, BOX, free))).use { it.slide(0).elements.map { e -> e as ShapeElement } }
        assertEquals("linear-gradient(180deg, #ff0000 0%, #0000ff 100%)", shaded.fill)
        assertEquals("M0,0L100,0L50,100Z", drawn.paths.single().data)
    }

    @Test fun `i gruppi stirano i figli e una forma girata su un fianco torna dritta`() {
        val sample = PptSample(
            slide(
                group(
                    anchor(600, 600, 1800, 1200), 0, 0, 100, 100,
                    shape(1, childAnchor(50, 50, 100, 100)),
                    group(childAnchor(0, 0, 50, 50), 10, 10, 20, 20, shape(1, childAnchor(10, 10, 15, 20))),
                ),
                shape(1, anchor(600, 600, 720, 1200), properties(4 to (90 shl 16))),
            )
        )
        sample.use { p ->
            val (outer, turned) = p.slide(0).elements
            assertEquals(200.0, outer.frame.width, 0.01)
            val (child, inner) = (outer as GroupElement).children
            assertEquals(listOf(100.0, 50.0, 100.0, 50.0), child.frame.run { listOf(x, y, width, height) })
            assertEquals(listOf(0.0, 0.0, 50.0, 50.0), (inner as GroupElement).children.single().frame.run { listOf(x, y, width, height) })
            assertEquals(listOf(60.0, 140.0, 100.0, 20.0, 90.0), turned.frame.run { listOf(x, y, width, height, rotation) })
        }
    }

    @Test fun `le immagini si trovano dal loro numero`() {
        val dib = record(0, 40, 1, 1, s(1), s(24), 0, 4, 0, 0, 0, 0, 0).drop(8).toByteArray()
        val png = record(0xF01E, ByteArray(17), PptxSample.PNG, instance = 0x6E0)
        val sample = PptSample(slide(shape(75, BOX, properties(0x4104 to 1, 0x102 to 0x4000)), shape(75, BOX, properties(0x4104 to 2)), shape(75, BOX, properties(0x4104 to 9))))
        fun entry(kind: Int, at: Int) = record(PptRecord.BLIP_ENTRY, kind.toByte(), kind.toByte(), ByteArray(18), 0, 1, at, 0, instance = kind)
        sample.drawingGroup = container(PptRecord.BLIP_STORE, entry(6, 0), entry(7, png.size), instance = 2)
        sample.pictures = png + record(0xF01F, ByteArray(17), dib, instance = 0x7A8)
        sample.use { p ->
            val (first, second, missing) = p.slide(0).elements.map { it as PictureElement }
            assertEquals(0.25, first.crop!!.left, 0.001)
            assertNull(first.line)
            assertArrayEquals(PptxSample.PNG, p.resource(first.source!!.removePrefix("res/"))!!.bytes)
            val bitmap = p.resource(second.source!!.removePrefix("res/"))!!
            assertEquals("image/bmp", bitmap.type)
            assertEquals(54, bitmap.bytes.i32(10))
            assertNull(missing.source)
            assertNull(p.resource("immagine-99"))
        }
    }

    @Test fun `collegamenti di una forma e di una parola`() {
        fun action(kind: Int, link: Int, jump: Int = 0) = container(PptRecord.INTERACTIVE, record(PptRecord.INTERACTIVE_ATOM, 0, link, kind.toByte(), 0.toByte(), jump.toByte(), 0.toByte(), 0))
        fun link(id: Int, vararg strings: ByteArray) = container(PptRecord.LINK, record(PptRecord.LINK_ATOM, id), *strings)
        val word = text(4, "vai al sito", action(4, 1), record(PptRecord.TEXT_RANGE, 7, 11))
        val sample = PptSample(
            slide(shape(1, BOX, PLAIN, word), shape(1, BOX, container(PptRecord.CLIENT_DATA, action(4, 2))), shape(1, BOX, container(PptRecord.CLIENT_DATA, action(3, 0, 1)))),
            slide(), slide(),
        )
        sample.documentExtra = container(PptRecord.EXTERNAL_LIST, link(1, record(PptRecord.STRING, "https://example.org/", instance = 1)), link(2, record(PptRecord.STRING, "258,3,Titolo", instance = 3)))
        val (sentence, far, next) = sample.use { it.slide(0).elements.map { e -> e as ShapeElement } }
        val runs = sentence.text!!.paragraphs.single().runs
        assertEquals(listOf("vai al ", "sito"), runs.map { it.text })
        assertEquals("https://example.org/", (runs[1].link as Link.Web).address)
        assertEquals("#0102ff", runs[1].color)
        assertEquals(2, (far.link as Link.ToSlide).index)
        assertEquals(1, (next.link as Link.ToSlide).index)
    }

    @Test fun `dal mastro arrivano sfondo, disegni e campi, non i segnaposto`() {
        val background = shape(1, BOX, properties(0x181 to 0x8000007), flags = 0x400)
        val fields = container(PptRecord.HEADERS_FOOTERS, record(PptRecord.HEADERS_FOOTERS_ATOM, s(0), s(0x28)), record(PptRecord.STRING, "Piede", instance = 2), instance = 3)
        val sample = PptSample(slide(), slide(atom = slideAtom(follows = 2)))
        sample.documentExtra = fields
        sample.master = container(
            PptRecord.MAIN_MASTER, slideAtom(), SCHEME,
            drawing(
                shape(1, BOX, placeholder(1), text(0, "Fare clic")), shape(3, BOX), shape(1, BOX, PLAIN, placeholder(8), text(4, "n. *", record(PptRecord.SLIDE_NUMBER, 3))),
                shape(1, BOX, PLAIN, placeholder(9), text(4, "*", record(PptRecord.FOOTER_CHAR, 0))), shape(1, BOX, PLAIN, placeholder(7), text(4, "*", record(PptRecord.GENERIC_DATE, 0))),
                background = background,
            ),
        )
        sample.use { p ->
            val slide = p.slide(0)
            assertEquals("#ffff00", slide.background)
            assertEquals(listOf(null, listOf("n. 1"), listOf("Piede")), slide.elements.map { e -> (e as ShapeElement).takeIf { it.text != null }?.words() })
            assertEquals("#ffffff", p.slide(1).background)
            assertTrue(p.slide(1).elements.isEmpty())
        }
    }

    @Test fun `file cifrati, tagliati o in tondo danno un messaggio`() {
        val sample = PptSample(slide(title("Uno")), slide(title("Due")))
        fun message(bytes: ByteArray) = assertThrows(UnreadableException::class.java) { PptReader.open(file(bytes), "x.ppt") }.message
        assertEquals("Il file è protetto da una password.", message(sample.bytes(token = 0xF3D1C4DF.toInt())))
        assertEquals("La presentazione è vuota.", message(PptSample().bytes()))
        // un salvataggio che dice di venire dopo sé stesso
        assertEquals(listOf("Uno", "Due"), sample.use(sample.bytes(previous = 1 shl 20)) { it.titles })
        val whole = sample.bytes()
        for (size in 0 until whole.size step 211) try {
            PptReader.open(file(whole.copyOf(size)), "x.ppt").use { page -> repeat(page.info.parts.size) { page.html(it) } }
        } catch (e: UnreadableException) {
            assertTrue(e.message!!.endsWith("."))
        }
        // byte cambiati a caso: mai un errore che non sia un messaggio
        val random = kotlin.random.Random(7)
        repeat(300) {
            val broken = whole.clone()
            repeat(12) { broken[random.nextInt(512, broken.size)] = random.nextInt().toByte() }
            try {
                PptReader.open(file(broken), "x.ppt").use { page -> repeat(page.info.parts.size) { page.html(it) } }
            } catch (e: UnreadableException) {
                assertTrue(e.message!!.isNotEmpty())
            }
        }
    }

    @Test fun `una slide rovinata non toglie le altre`() {
        val sample = PptSample(slide(title("Uno")), record(0, 1), slide(title("Tre")), slide(shape(1, record(PptRecord.CLIENT_ANCHOR, 5)), title("Quattro")))
        PptReader.open(file(sample.bytes()), "x.ppt").use { page ->
            assertTrue("danneggiata" in page.html(1))
            assertTrue("Tre" in page.html(2))
            assertTrue(page.html(3).let { "Quattro" in it && "manca una forma" in it })
        }
    }

    /** Tanti salvataggi che danno tutti lo stesso indice, di qualche mega: si legge quanto il file, non una volta per salvataggio. */
    @Test(timeout = 10_000) fun manySavesWithTheSameDirectory() {
        val stream = java.io.ByteArrayOutputStream()
        stream.write(record(PptRecord.PERSIST_DIRECTORY, ByteArray(8 shl 20)))
        var last = 0
        repeat(5_000) {
            val at = stream.size()
            stream.write(record(PptRecord.USER_EDIT, 0, 0, last, 0, 1, 100, 0))
            last = at
        }
        val bytes = net.maxeo.casadoc.view.cfb.CompoundBuilder.build("PowerPoint Document" to stream.toByteArray(), "Current User" to record(4086, 20, 0xE391C05F.toInt(), last, 0, 0))
        assertThrows(UnreadableException::class.java) { PptReader.open(file(bytes), "x.ppt") }
    }
}
