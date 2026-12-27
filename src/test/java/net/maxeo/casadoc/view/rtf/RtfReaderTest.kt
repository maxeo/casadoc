package net.maxeo.casadoc.view.rtf

import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.word.PageText
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class RtfReaderTest {
    private val head = "{\\rtf1\\ansi\\ansicpg1252\\deff0{\\fonttbl{\\f0 Arial;}{\\f1\\fcharset204 Courier New;}{\\f2\\fcharset128 MS Mincho;}{\\f3\\fcharset2 Symbol;}}{\\colortbl;\\red255\\green0\\blue0;\\red0\\green128\\blue255;}"

    private fun open(text: String) = RtfReader.open(PageText.file(".rtf", text.toByteArray(Charsets.ISO_8859_1)), "prova.rtf")

    private fun read(body: String) = PageText.of(open("$head$body}"))

    @Test fun textAndFormats() {
        val page = read("\\pard\\qc\\li720\\fi-360\\sb240 Piano {\\b forte\\i\\fs48 grande}{\\cf1\\ul rosso}\\par\\pard dopo\\line a capo\\tab fine\\par")
        assertEquals(listOf("Piano fortegranderosso", "dopo↵a capo→fine"), page.paragraphs)
        assertEquals("font-weight:700;", page.runCss("forte").substringBefore("font-size"))
        assertTrue(page.runCss("grande"), page.runCss("grande").startsWith("font-weight:700;font-style:italic;font-size:24pt;"))
        assertTrue(page.runCss("rosso"), page.runCss("rosso").startsWith("text-decoration:underline;color:#ff0000;"))
        val css = page.paragraphCss("Piano")
        assertTrue(css, "text-align:center" in css && "48px" in css && "-24px" in css && "16px" in css)
        assertTrue("text-align:center" !in page.paragraphCss("dopo"))
    }

    @Test fun codePages() {
        // byte della tabella generale, di quella del carattere (cirillico, giapponese a due byte) e caratteri Unicode coi loro ripieghi
        val page = read("citt\\'e0 \\'80 {\\f1 \\'e4\\'e0} {\\f2 \\'93\\'fa\\'96\\'7b} \\u8364?\\uc2\\u945\\'61\\'62!\\uc0\\u946 \\u-10179\\u-8704\\par")
        assertEquals("città € да 日本 €α!β😀", page.paragraphs[0])
        assertEquals("— “a” \u00A0• –", read("\\emdash  \\ldblquote a\\rdblquote  \\~\\bullet  \\endash\\par").paragraphs[0])
        assertEquals("è", PageText.of(open("{\\rtf1\\mac \\'8f\\par}")).paragraphs[0])
    }

    @Test fun unknownDestinationsAreSkipped() {
        assertEquals(listOf("primadopo"), read("{\\info{\\title Segreto}}{\\*\\boh{\\altro uno}due}prima{\\nonshppict x}{\\*\\bkmkstart qui}{\\*\\bkmkend qui}dopo\\par").paragraphs)
    }

    @Test fun fields() {
        val page = read("{\\field{\\*\\fldinst HYPERLINK \"https://example.org/a\"}{\\fldrslt il sito}} {\\field{\\*\\fldinst HYPERLINK \\\\l \"qui\"}{\\fldrslt sotto}} {\\field{\\*\\fldinst PAGE}{\\fldrslt 77}}\\par{\\*\\bkmkstart qui}arrivo\\par")
        assertEquals("il sito sotto 1", page.paragraphs[0])
        assertTrue(page.html, "href=\"https://example.org/a\"" in page.html && "href=\"#s-qui\"" in page.html && "id=\"s-qui\"" in page.html)
        assertTrue("javascript" !in read("{\\field{\\*\\fldinst HYPERLINK \"javascript:alert(1)\"}{\\fldrslt x}}\\par").html)
    }

    @Test fun tables() {
        val row = "\\trowd\\trgaph70\\trleft0"
        val page = read(
            "$row\\clmgf\\clcbpat1\\cellx1500\\clmrg\\cellx3000\\clvmgf\\cellx4500\\pard\\intbl uno\\cell\\cell tre\\cell\\row" +
                "$row\\cellx1500\\cellx3000\\clvmrg\\cellx4500\\pard\\intbl a\\cell b\\cell\\cell\\row\\pard fuori\\par"
        )
        assertEquals(listOf("2×1 uno", "1×2 tre", "1×1 a", "1×1 b"), page.cells)
        assertTrue(page.html, "background-color:#ff0000" in page.html)
        assertEquals("fuori", page.paragraphs.last())
        assertTrue(page.html.indexOf("</table>") < page.html.indexOf("fuori"))
    }

    @Test fun nestedTables() {
        val page = read(
            "\\trowd\\cellx3000\\cellx6000\\pard\\intbl prima\\par\\pard\\intbl\\itap2 dentro 1\\nestcell dentro 2\\nestcell{\\*\\nesttableprops\\trowd\\cellx1000\\cellx2000\\nestrow}{\\nonesttables\\par}" +
                "\\pard\\intbl\\itap1 dopo\\cell seconda\\cell\\row\\pard fine\\par"
        )
        assertEquals(2, page.count("<table"))
        assertEquals(listOf("prima", "dentro 1", "dentro 2", "dopo", "seconda", "fine"), page.paragraphs)
    }

    @Test fun lists() {
        val table = "{\\*\\listtable{\\list{\\listlevel\\levelnfc0\\levelstartat3{\\leveltext\\'02\\'00.;}{\\levelnumbers\\'01;}\\fi-360\\li720}{\\listlevel\\levelnfc4\\levelstartat1{\\leveltext\\'04\\'00.\\'01);}{\\levelnumbers\\'01\\'03;}}\\listid7}}{\\*\\listoverridetable{\\listoverride\\listid7\\listoverridecount0\\ls1}}"
        val item = "\\pard\\ls1"
        // senza il numero già scritto si conta; se c'è vale quello
        assertEquals(listOf("3.uno", "3.a)dentro", "4.due"), read("$table$item\\ilvl0 uno\\par$item\\ilvl1 dentro\\par$item\\ilvl0 due\\par").paragraphs)
        assertEquals("•punto", read("{\\listtext\\f3\\'b7\\tab}punto\\par").paragraphs[0])
    }

    @Test fun headersNotesAndSections() {
        val page = read(
            "\\paperw11906\\paperh16838\\margl1134\\margr1134{\\header In alto\\par}{\\footer Pagina \\chpgn\\par}Testo{\\super\\chftn}{\\footnote\\chftn{} La nota\\par} e altro{\\super\\chftn}{\\footnote\\ftnalt\\chftn{} In fondo\\par}\\par" +
                "\\sect\\sectd\\sbkpage\\lndscpsxn\\pgwsxn16838\\pghsxn11906\\cols2\\colsx720 Seconda\\par"
        )
        assertEquals(listOf("In alto", "Testo1 e altroi", "1 La nota", "Pagina 1", "In alto", "Seconda", "i In fondo", "Pagina 2"), page.paragraphs)
        assertTrue(page.html, "width:793.73px;min-height:1122.53px" in page.html && "width:1122.53px" in page.html && "column-count:2;column-gap:48px" in page.html)
    }

    @Test fun aFormulaIsNotShownTwice() {
        val formula = "{\\*\\shppict{\\pict\\pngblip\\picwgoal1500\\pichgoal750 89504e47}}"
        val page = read("{\\field{\\*\\fldinst { QUOTE }{$formula}}{\\fldrslt {$formula}}}\\par")
        assertEquals(1, Regex("<img").findAll(page.html).count())
    }

    @Test fun picturesInHexAndBinary() {
        val png = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10, 123, 125, 92, 0, 1, 2)
        val hex = png.joinToString("") { "%02x".format(it) }.chunked(10).joinToString("\n")
        val binary = String(png, Charsets.ISO_8859_1)
        open("$head{\\pict\\pngblip\\picw100\\pich50\\picwgoal1500\\pichgoal750 $hex}{\\*\\shppict{\\pict\\pngblip\\picwgoal1500\\pichgoal750\\picscalex50\\picscaley50\\bin${png.size} $binary}}{\\nonshppict{\\pict\\wmetafile8 00}}dopo\\par}").use { source ->
            val html = source.html(0)
            val images = Regex("<img[^>]*width:([\\d.]+)px[^>]*src=\"res/([^\"]*)\"").findAll(html).map { it.groupValues }.toList()
            assertEquals(html, listOf("100", "50"), images.map { it[1] })
            for (i in images) assertArrayEquals(png, source.resource(i[2])!!.bytes)
            assertTrue("dopo" in html)
            assertNull(source.resource("boh"))
        }
    }

    @Test fun shapesAndTextBoxes() {
        val page = read("prima{\\shp{\\*\\shpinst\\shpleft1500\\shptop300\\shpright4500\\shpbottom900\\shpbxcolumn\\shpbypara\\shpwr3{\\sp{\\sn shapeType}{\\sv 202}}{\\sp{\\sn fillColor}{\\sv 255}}{\\shptxt Dentro\\par}}{\\shprslt vecchia}}\\par")
        assertTrue(page.html, "sky-docx-box" in page.html && "background-color:#ff0000" in page.html && "vecchia" !in page.html)
        assertTrue(page.html, "Dentro" in page.html && "width:200px" in page.html)
    }

    @Test fun hugeDocumentsStop() {
        val page = RtfReader.read(PageText.file(".rtf", ("$head" + "a\\par ".repeat(50) + "}").toByteArray()), 10)
        assertEquals(1, page.info.warnings.size)
        assertEquals(10, PageText.of(page).paragraphs.size)
    }

    @Test(timeout = 60_000) fun hostileFiles() {
        assertTrue(PageText.of(open(head + "{".repeat(200_000) + "fondo")).paragraphs.size <= 1)
        assertEquals(listOf("salvo"), read("salvo\\par{\\pict\\pngblip\\bin99999999999 ").paragraphs.take(1))
        read("\\trowd" + "\\cellx1".repeat(5000) + "\\intbl" + " x\\cell".repeat(5000) + "\\row")
        read("\\itap999999\\intbl x\\nestcell\\nestrow\\uc-5\\u-99999999 \\u99999999 \\li2147483647\\fs-1\\fs99999999\\paperw-1\\cols-3 y\\par\\sect")
        val sample = ("$head{\\*\\listtable{\\list{\\listlevel\\levelnfc0{\\leveltext\\'02\\'00.;}}\\listid7}}{\\header a\\par}\\trowd\\cellx1000\\clvmgf\\cellx2000\\intbl a\\cell b\\cell\\row\\pard{\\shp{\\*\\shpinst\\shpright900\\shpbottom300{\\sp{\\sn shapeType}{\\sv 1}}{\\shptxt q\\par}}}" +
            "{\\footnote n\\par}{\\pict\\dibitmap0 2800}{\\field{\\*\\fldinst PAGE}{\\fldrslt 1}}\\ls1 fine\\par}").toByteArray(Charsets.ISO_8859_1)
        val random = Random(5)
        repeat(500) { round ->
            val bytes = if (round % 5 == 0) sample.copyOf(random.nextInt(sample.size)) else sample.clone().also { b -> repeat(1 + random.nextInt(6)) { b[head.length / 2 + random.nextInt(b.size - head.length / 2)] = "{}\\*';0 a\u0001\u00ff"[random.nextInt(11)].code.toByte() } }
            try {
                RtfReader.open(PageText.file(".rtf", bytes), "x.rtf").use { it.html(0) }
            } catch (_: UnreadableException) {
            }
        }
    }

    @Test fun otherFormatsWithThisName() {
        assertNotNull(assertUnreadable { RtfReader.open(PageText.file(".rtf", ByteArray(100)), "x.rtf") }.message)
    }

    private fun assertUnreadable(action: () -> Unit): UnreadableException = try {
        action()
        throw AssertionError("doveva fermarsi")
    } catch (e: UnreadableException) {
        e
    }
}
