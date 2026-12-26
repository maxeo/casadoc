package net.maxeo.casadoc.format

import net.maxeo.casadoc.Samples
import net.maxeo.casadoc.format.Markdown.Block
import net.maxeo.casadoc.format.Markdown.Inline
import net.maxeo.casadoc.library.Search
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** JSON, Brotli non compresso, Markdown, dialogo, ricerca, pagine Ogg. */
class TextTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun jsonIsStrictAndKeepsNumbers() {
        val source = """{"b":1.50,"a":[1e3,-0,12345678901234567890,true,null],"s":"à\n\"\\ \u0001"}"""
        val value = Json.parse(source) as JsonObject
        assertEquals(source, Json.compact(value))
        assertEquals(value, Json.parse(Json.write(value)))
        assertEquals(listOf("b", "z", "s"), value.without("a").with("z", JsonNull).without("s").with("s", JsonBool(true)).fields.keys.toList())
        for (bad in listOf("", "{", "{a:1}", "{'a':1}", "[1,]", "[01]", "[1 2]", "\"\n\"", "[.5]", "[+1]", "nul", "{} x", "[NaN]", "\"\\x\"", "[".repeat(100)))
            assertThrows(bad, JsonException::class.java) { Json.parse(bad) }
        // metà di una coppia: resta un'escape, non un punto interrogativo
        assertTrue("\\ud83d" in Json.write(Json.parse("\"\\ud83d\"")))
    }

    @Test fun storedBrotliIsReadBack() {
        for (size in listOf(0, 1, 65535, 65536, 65537, 300_000)) {
            val data = ByteArray(size) { (it * 31 + it / 256).toByte() }
            val out = ByteArrayOutputStream()
            StoredBrotliOutputStream(out).use { b -> data.toList().chunked(50_021).forEach { b.write(it.toByteArray()) } }
            assertArrayEquals(data, org.brotli.dec.BrotliInputStream(ByteArrayInputStream(out.toByteArray())).readBytes())
        }
    }

    @Test fun blocks() {
        val text = "# Titolo ##\n\nuna riga\nun'altra\n---\n- a\n  segue\n* b\n3. tre\n9. quattro\n\n> cita\nsegue\n> > dentro\n> - [x] fatta\n\n<b>no</b>\n#no\n-no"
        assertEquals(listOf(
            Block.Heading(1, "Titolo", 0), Block.Paragraph("una riga un'altra", 0), Block.Rule(0),
            Block.Bullet("a segue", 0), Block.Bullet("b", 0), Block.Numbered(3, "tre", 0), Block.Numbered(4, "quattro", 0),
            Block.Paragraph("cita segue", 1), Block.Paragraph("dentro", 2), Block.Checkbox(0, true, "fatta", 1),
            Block.Paragraph("<b>no</b> #no -no", 0),
        ), Markdown.parse(text))
    }

    @Test fun checkboxes() {
        val boxes = Markdown.parse(Samples.TEXT).filterIsInstance<Block.Checkbox>()
        assertEquals(listOf(false, true, false), boxes.map { it.done })
        assertEquals(listOf(0, 1, 2), boxes.map { it.index })
        val done = Markdown.setCheckbox(Samples.TEXT, 2, "Casella nella citazione", true)!!
        assertTrue("> - [x] Casella nella citazione" in done)
        assertEquals(Samples.TEXT, Markdown.setCheckbox(done, 2, "Casella nella citazione", false))
        assertNull(Markdown.setCheckbox(Samples.TEXT, 0, "Un'altra voce", true))
        assertNull(Markdown.setCheckbox(Samples.TEXT, 9, "x", true))
        // gli a capo di Windows restano, e la voce che continua sulla riga dopo va bene
        assertEquals("a\r\n- [x] uno\r\n  due\r\n", Markdown.setCheckbox("a\r\n- [ ] uno\r\n  due\r\n", 0, "uno due", true))
    }

    @Test fun inlineForms() {
        fun t(s: String) = Markdown.inline(s, setOf("a.webp"))
        assertEquals(listOf(Inline.Text("a "), Inline.Text("b", bold = true), Inline.Text(" "), Inline.Text("c", italic = true)), t("a **b** *c*"))
        assertEquals(listOf(Inline.Text("qui", link = "https://esempio.it/x")), t("[qui](https://esempio.it/x)"))
        assertEquals(listOf(Inline.Text("qui")), t("[qui](javascript:alert(1))").take(1))
        assertEquals(listOf(Inline.Text("qui")), t("[qui](file:///etc/passwd)"))
        assertEquals(listOf(Inline.Image("a.webp", "foto")), t("![foto](images/a.webp)"))
        assertEquals(listOf(Inline.Text("foto")), t("![foto](images/manca.webp)"))
        assertEquals(listOf(Inline.Text("foto")), t("![foto](https://esempio.it/a.webp)"))
        assertEquals(listOf(Inline.Text("*no* <script> [x")), t("\\*no\\* <script> \\[x"))
        assertEquals(listOf(Inline.Text("2 * 3 * 4")), t("2 * 3 * 4"))
        assertEquals(listOf(Inline.Text("a "), Inline.Text("b c", highlight = true), Inline.Text(".")), t("a ==b c==."))
        assertEquals(listOf(Inline.Text("a", underline = true), Inline.Text("b", strike = true), Inline.Text("c", bold = true, highlight = true)), t("++a++~~b~~**==c==**"))
        assertEquals(listOf(Inline.Text("a == b == c, x+=1, ==")), t("a == b == c, x+=1, =="))
        assertEquals(listOf(Inline.Text("==a==")), t("\\=\\=a\\=\\="))
    }

    @Test(timeout = 5000) fun hostileTextIsFast() {
        val million = 1_000_000
        for (s in listOf("#".repeat(million), "# " + "#".repeat(million) + "x", "- ".repeat(million / 2), "> ".repeat(million / 2), "\n".repeat(million),
            "1. x\n".repeat(million / 5), "- [ ] x\n".repeat(million / 8))) Markdown.parse(s)
        for (s in listOf("*", "**a", "==a", "++", "~~a", "[", "![", "*a", "[a](", "\\")) Markdown.inline(s.repeat(4000 / s.length))
        Markdown.preview("*".repeat(million), 160)
    }

    @Test fun dialogueTextAndJson() {
        val c = CasadocReader().read(Samples.visit().inputStream())
        val d = Dialogue(c.manifest, c.visit!!)
        assertEquals(DialogueVersion.entries, d.versions())
        assertEquals("Visita in due parti\n18 dicembre 2026\nDialogo fedele\n\nPrima parte\n\n[00:00] Persona A: Ehm, nella prima parte.\n\n" +
            "Seconda parte\n\n[00:01] Persona B: Nella seconda parte.\n", d.text(DialogueVersion.VERBATIM))
        val json = Json.parse(d.json(DialogueVersion.CLEAN)) as JsonObject
        assertEquals(listOf("formato", "versione", "titolo", "data", "dialogo", "persone", "registrazioni", "interventi"), json.fields.keys.toList())
        val second = (json["interventi"] as JsonArray).items[1] as JsonObject
        assertEquals("""{"audio":"seconda","inizio_s":1.5,"fine_s":5,"persona":"b","nome":"Persona B","testo":"Nella seconda\n parte."}""", Json.compact(second))
    }

    @Test fun search() {
        assertEquals(listOf(0..5, 10..15), Search.find("Perché e, PERCHE", "perche"))
        assertTrue(Search.matches("La città è bella", "bella citta"))
        assertEquals(emptyList<IntRange>(), Search.find("abc", "  "))
    }

    // una pagina Ogg senza somma di controllo: qui non si guarda
    private fun page(granule: Long, body: ByteArray): ByteArray {
        val h = ByteArray(27)
        "OggS".toByteArray().copyInto(h)
        for (i in 0 until 8) h[6 + i] = (granule ushr (8 * i)).toByte()
        val lacing = ByteArray(body.size / 255 + 1) { if (it < body.size / 255) -1 else (body.size % 255).toByte() }
        h[26] = lacing.size.toByte()
        return h + lacing + body
    }

    @Test fun interruptedRecordingIsCut() {
        val head = "OpusHead".toByteArray() + byteArrayOf(1, 1, 0x38, 1) + ByteArray(7)
        val whole = page(0, head) + page(0, "OpusTags".toByteArray()) + page(48000 + 312, ByteArray(4000)) + page(96000 + 312, ByteArray(4000))
        val file = temp.newFile()
        file.writeBytes(whole + page(144000, ByteArray(4000)).copyOf(1000))
        assertEquals(2.0, OggFile.repair(file)!!, 0.0001)
        assertEquals(whole.size.toLong(), file.length())
        file.writeBytes(page(0, head))
        assertNull(OggFile.repair(file))
        file.writeBytes(ByteArray(0))
        assertNull(OggFile.repair(file))
    }
}
