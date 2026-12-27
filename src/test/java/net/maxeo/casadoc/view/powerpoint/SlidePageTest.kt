package net.maxeo.casadoc.view.powerpoint

import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.powerpoint.PptxSample.Companion.NS
import net.maxeo.casadoc.view.powerpoint.PptxSample.Companion.PNG
import net.maxeo.casadoc.view.powerpoint.PptxSample.Companion.fill
import net.maxeo.casadoc.view.powerpoint.PptxSample.Companion.frame
import net.maxeo.casadoc.view.powerpoint.PptxSample.Companion.geometry
import net.maxeo.casadoc.view.powerpoint.PptxSample.Companion.group
import net.maxeo.casadoc.view.powerpoint.PptxSample.Companion.paragraph
import net.maxeo.casadoc.view.powerpoint.PptxSample.Companion.picture
import net.maxeo.casadoc.view.powerpoint.PptxSample.Companion.place
import net.maxeo.casadoc.view.powerpoint.PptxSample.Companion.placeholder
import net.maxeo.casadoc.view.powerpoint.PptxSample.Companion.relations
import net.maxeo.casadoc.view.powerpoint.PptxSample.Companion.shape
import net.maxeo.casadoc.view.powerpoint.model.GroupElement
import net.maxeo.casadoc.view.powerpoint.model.ShapeElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** La presentazione aperta e la sua pagina. */
class SlidePageTest {
    private fun PptxSample.html(part: Int = 0) = use { SlidePage(it).html(part) }

    private fun click(id: String, action: String = "") = "<a:hlinkClick r:id=\"$id\"${if (action.isEmpty()) "" else " action=\"$action\""}/>"

    @Test fun `una forma qualunque tiene la sua sfumatura`() {
        val fill = "<a:gradFill><a:gsLst><a:gs pos=\"0\"><a:srgbClr val=\"FF0000\"/></a:gs><a:gs pos=\"100000\"><a:srgbClr val=\"0000FF\"><a:alpha val=\"50000\"/></a:srgbClr></a:gs></a:gsLst><a:lin ang=\"5400000\"/></a:gradFill>"
        val html = PptxSample(shape(place(0, 0, 200, 100), properties = geometry("star5") + fill)).html()
        assertTrue(html, "scale(0.5 1.0)\" x1=\"100\" y1=\"0\" x2=\"100\" y2=\"100\"><stop offset=\"0%\" stop-color=\"#ff0000\"></stop><stop offset=\"100%\" stop-color=\"rgba(0,0,255,0.5)\"></stop>" in html)
        val id = Regex("linearGradient id=\"([^\"]+)").find(html)!!.groupValues[1]
        assertTrue(html, "fill=\"url(#$id)\"" in html)
    }

    @Test fun `misure e titoli`() {
        val title = placeholder("ctrTitle", text = "<a:p><a:r><a:t>Ben</a:t></a:r><a:r><a:t>venuti</a:t></a:r></a:p>" + paragraph("a casa"))
        PptxSample(title, shape(place(0, 0, 10, 10), paragraph("non è un titolo"))).use {
            val info = SlidePage(it).info
            assertEquals(listOf(960.0, 720.0), listOf(info.width, info.height))
            assertEquals(listOf("Benvenuti a casa", ""), info.parts)
        }
    }

    @Test fun `un file che non è una presentazione si rifiuta con parole chiare`() {
        fun message(bytes: ByteArray): String {
            val file = File.createTempFile("prova", ".pptx").apply { writeBytes(bytes) }
            return try {
                assertThrows(UnreadableException::class.java) { PowerPointReader.open(file, file.name) }.message!!
            } finally {
                assertTrue("il file resta aperto", file.delete())
            }
        }
        assertTrue("password" in message(byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0, 0)))
        val workbook = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                for ((name, xml) in listOf("_rels/.rels" to relations(Triple("rId1", "officeDocument", "xl/workbook.xml")), "xl/workbook.xml" to "<workbook/>")) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(xml.toByteArray())
                }
            }
        }
        assertTrue("non è una presentazione" in message(workbook.toByteArray()))
    }

    @Test fun `una slide rovinata non toglie le altre`() {
        val sample = PptxSample("rotta", shape(place(0, 0, 100, 100), paragraph("sana")))
        assertTrue("danneggiata" in sample.html(0))
        assertTrue("sana" in sample.html(1))
    }

    @Test fun `il contenuto del file non diventa codice`() {
        val run = "<a:rPr><a:latin typeface=\"x';}&lt;/style&gt;&lt;script&gt;\"/></a:rPr>"
        val sample = PptxSample(shape(place(0, 0, 100, 100), paragraph("&lt;img onerror=1&gt;", run = run)) + shape(place(0, 0, 9, 9), "<a:p><a:r><a:rPr>${click("rIdBad")}</a:rPr><a:t>premi</a:t></a:r></a:p>"))
        sample.relations += Triple("rIdBad", "hyperlink", "javascript:alert(1)")
        val html = sample.html()
        assertTrue("&lt;img onerror=1&gt;" in html)
        assertFalse("<script" in html || "<img" in html || "javascript:" in html || "';}<" in html)
    }

    @Test fun `collegamenti sul testo e sulle forme`() {
        val text = shape(place(0, 0, 100, 100), "<a:p><a:r><a:rPr>${click("rIdWeb")}</a:rPr><a:t>sito</a:t></a:r></a:p>")
        val whole = shape(place(0, 0, 100, 100), properties = geometry("rect") + fill("112233"), name = click("rIdNext", "ppaction://hlinksldjump"))
        val jump = shape(place(0, 0, 100, 100), properties = geometry("rect") + fill("112233"), name = click("", "ppaction://hlinkshowjump?jump=lastslide"))
        val sample = PptxSample(text + whole + jump, "<p:sp/>", "<p:sp/>")
        sample.relations += Triple("rIdWeb", "hyperlink", "https://example.org/?a=1&amp;b=2")
        sample.relations += Triple("rIdNext", "slide", "slide2.xml")
        val html = sample.html()
        assertTrue("<a href=\"https://example.org/?a=1&amp;b=2\"" in html)
        assertTrue("color:#0563c1;text-decoration:underline;" in html)
        assertTrue("<a class=\"cover\" data-slide=\"1\"></a>" in html)
        assertTrue("<a class=\"cover\" data-slide=\"2\"></a>" in html)
    }

    @Test fun `le note ci sono solo se scritte`() {
        val sample = PptxSample("<p:sp/>")
        assertFalse("<details" in sample.html())
        sample.relations += Triple("rIdN", "notesSlide", "../notesSlides/notesSlide1.xml")
        sample.parts["ppt/notesSlides/notesSlide1.xml"] = ("<p:notes $NS><p:cSld><p:spTree>${placeholder("sldNum", text = paragraph("1"))}" +
            "${placeholder("body", "1", paragraph("Salutare & ringraziare".replace("&", "&amp;")) + paragraph("Poi il caffè"))}</p:spTree></p:cSld></p:notes>").toByteArray()
        assertTrue("<details class=\"notes\"><summary>Note</summary><div>Salutare &amp; ringraziare\nPoi il caffè</div></details>" in sample.html())
    }

    /** Uno SmartArt di due caselle, col disegno che PowerPoint gli salva accanto. */
    private fun PptxSample.addSmartArt() {
        relations += Triple("rIdData", "diagramData", "../diagrams/data1.xml")
        relations += Triple("rIdDraw", "diagramDrawing", "../diagrams/drawing1.xml")
        parts["ppt/diagrams/data1.xml"] = "<dgm:dataModel xmlns:dgm=\"d\" xmlns:dsp=\"s\"><dgm:extLst><dsp:dataModelExt relId=\"rIdDraw\"/></dgm:extLst></dgm:dataModel>".toByteArray()
        fun box(x: Int, text: String) = shape(place(x, 0, 90, 50), paragraph(text, run = "<a:rPr sz=\"1200\"/>"), geometry("roundRect") + fill("2255AA")).replace("p:", "dsp:")
            .replace("</dsp:sp>", place(x + 5, 5, 80, 40).replace("a:xfrm", "dsp:txXfrm") + "</dsp:sp>")
        parts["ppt/diagrams/drawing1.xml"] = "<dsp:drawing xmlns:dsp=\"s\" $NS><dsp:spTree><dsp:grpSpPr/>${box(0, "Uno")}${box(100, "Due")}</dsp:spTree></dsp:drawing>".toByteArray()
    }

    private val smartArt = frame("diagram", "<dgm:relIds xmlns:dgm=\"d\" r:dm=\"rIdData\"/>", place(600, 100, 200, 50))

    @Test fun `lo SmartArt si vede dal suo disegno di riserva`() {
        val g = PptxSample(smartArt).apply { addSmartArt() }.only<GroupElement>()
        assertEquals(listOf(0.0, 5.0, 100.0, 105.0), g.children.map { it.frame.x })
        assertEquals("Due", (g.children[3] as ShapeElement).text!!.paragraphs[0].runs[0].text)
    }

    @Test fun `il testo di uno SmartArt gira rispetto alla sua forma`() {
        val sample = PptxSample(smartArt).apply { addSmartArt() }
        val drawing = sample.parts.getValue("ppt/diagrams/drawing1.xml").decodeToString().replace("<a:xfrm>", "<a:xfrm rot=\"5400000\">").replace("<dsp:txXfrm>", "<dsp:txXfrm rot=\"-5400000\">")
        sample.parts["ppt/diagrams/drawing1.xml"] = drawing.toByteArray()
        assertEquals(listOf(90.0, 0.0, 90.0, 0.0), sample.only<GroupElement>().children.map { it.frame.rotation })
    }

    @Test fun `il punto elenco di uno SmartArt, che PowerPoint scrive doppio, si vede una volta`() {
        val sample = PptxSample(smartArt).apply { addSmartArt() }
        val drawing = sample.parts.getValue("ppt/diagrams/drawing1.xml").decodeToString().replace("<a:p>", "<a:p><a:pPr marL=\"280988\" lvl=\"1\" indent=\"-280988\"><a:buChar char=\"&#8226;&#8226;\"/></a:pPr>")
        sample.parts["ppt/diagrams/drawing1.xml"] = drawing.toByteArray()
        assertEquals(listOf("•", "•"), sample.only<GroupElement>().children.mapNotNull { (it as ShapeElement).text }.map { it.paragraphs.single().bullet })
        assertFalse("••" in sample.html())
    }

    @Test fun `il testo girato resta intero`() {
        val turned = shape(place(0, 0, 40, 300), paragraph("In verticale")).replace("<a:bodyPr/>", "<a:bodyPr vert=\"vert270\"/>")
        assertTrue("writing-mode:vertical-rl;transform:rotate(180deg);" in PptxSample(turned).html())
    }

    @Test fun `un video è il suo fotogramma con un segno sopra`() {
        val sample = PptxSample(picture(place(0, 0, 160, 90), properties = "<a:videoFile r:link=\"rIdV\"/>"))
        sample.relations += Triple("rIdImg", "image", "../media/a.png")
        sample.parts["ppt/media/a.png"] = PNG
        assertTrue(Regex("<img src=\"res/ppt/media/a.png\"[^>]*><span class=\"media\">▶ Video</span>").containsMatchIn(sample.html()))
    }

    @Test fun `gruppi troppo profondi e slide enormi si tagliano con un avviso`() {
        var deep = shape(place(0, 0, 10, 10), paragraph("fondo"))
        repeat(100) { deep = group(place(0, 0, 10, 10), 0, 0, 10, 10, deep) }
        assertTrue("ne manca una parte" in PptxSample(deep).html())
        assertTrue("ne manca una parte" in PptxSample(shape(place(0, 0, 10, 10), paragraph("x")).repeat(5_001)).html())
    }

    /** Un po' di tutto, in build/samples/slides.pptx: è il file da guardare con PreviewTest. */
    @Test fun `una presentazione con di tutto`() {
        val line = "<a:ln w=\"28575\">${fill("204080")}<a:tailEnd type=\"triangle\"/></a:ln>"
        fun connector(name: String, x: Int, flip: String = "") = "<p:cxnSp><p:nvCxnSpPr><p:cNvPr id=\"9\" name=\"c\"/></p:nvCxnSpPr><p:spPr>${place(x, 120, 120, 80, flip)}${geometry(name)}$line</p:spPr></p:cxnSp>"
        val shapes = listOf("ellipse", "triangle", "rightArrow", "star5", "cloud", "flowChartTerminator").mapIndexed { i, g -> shape(place(20 + i * 150, 20, 120, 70), paragraph(g, "<a:pPr algn=\"ctr\"/>", "<a:rPr sz=\"1000\"/>"), geometry(g) + fill("88CCEE")) }
        val second = placeholder("title", text = "<a:p><a:r><a:rPr>${click("rIdWeb")}</a:rPr><a:t>Un collegamento</a:t></a:r></a:p>") +
            shape(place(50, 200, 300, 80), paragraph("Torna alla prima"), geometry("roundRect") + fill("FFDD88"), click("", "ppaction://hlinkshowjump?jump=firstslide")) +
            picture(place(400, 200, 320, 180), properties = "<a:videoFile r:link=\"rIdV\"/>") + frame("chart", "", place(50, 450, 300, 200))
        val sample = PptxSample(
            shapes.joinToString("") + connector("bentConnector3", 40) + connector("bentConnector3", 220, " flipV=\"1\"") + connector("curvedConnector3", 400) + connector("straightConnector1", 580) +
                shape(place(740, 120, 120, 60, " flipH=\"1\""), paragraph("girata"), geometry("rightArrow") + fill("EE8888")) + placeholder("body", "1", paragraph("Primo punto") + paragraph("Sotto", "<a:pPr lvl=\"1\"/>")) + smartArt.replace(place(600, 100, 200, 50).replace("a:xfrm", "p:xfrm"), place(560, 300, 200, 50).replace("a:xfrm", "p:xfrm")),
            second,
        )
        sample.layout = placeholder("title", place = place(50, 40, 860, 100)) + placeholder("body", "1", place = place(50, 260, 440, 300))
        sample.addSmartArt()
        sample.relations += Triple("rIdWeb", "hyperlink", "https://example.org/")
        sample.relations += Triple("rIdImg", "image", "../media/a.png")
        sample.relations += Triple("rIdN", "notesSlide", "../notesSlides/notesSlide1.xml")
        sample.parts["ppt/media/a.png"] = PNG
        sample.parts["ppt/notesSlides/notesSlide1.xml"] = "<p:notes $NS><p:cSld><p:spTree>${placeholder("body", "1", paragraph("Ricordarsi di salutare"))}</p:spTree></p:cSld></p:notes>".toByteArray()
        sample.write(File("build/samples/slides.pptx").apply { parentFile!!.mkdirs() })
        sample.use { p -> assertEquals(2, SlidePage(p).run { info.parts.indices.count { "<div class=\"sky-pptx-el" in html(it) } }) }
    }
}
