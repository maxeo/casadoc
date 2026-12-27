package net.maxeo.casadoc.view.word

import net.maxeo.casadoc.view.powerpoint.chart.ChartSamples
import net.maxeo.casadoc.view.word.DocxBuilder.Companion.paragraph
import net.maxeo.casadoc.view.word.model.Image
import net.maxeo.casadoc.view.word.model.Paragraph
import net.maxeo.casadoc.view.word.model.RunFormat
import net.maxeo.casadoc.view.word.model.Shape
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Immagini, caselle di testo, forme, revisioni, equazioni, caratteri incorporati. */
class WordDrawingTest {
    private val png = byteArrayOf(1, 2, 3)

    private fun run(inner: String) = "<w:p><w:r>$inner</w:r></w:p>"

    private fun drawing(frame: String, content: String, uri: String = "picture") =
        "<w:drawing><wp:$frame<wp:extent cx=\"952500\" cy=\"476250\"/><wp:docPr descr=\"Una &quot;foto&quot;\"/><a:graphic><a:graphicData uri=\"$uri\">$content</a:graphicData></a:graphic></wp:${frame.substringBefore('>').substringBefore(' ')}></w:drawing>"

    private val blip = "<pic:pic><pic:blipFill><a:blip r:embed=\"img\"/><a:srcRect l=\"10000\"/></pic:blipFill></pic:pic>"

    private fun paragraphOf(body: String) = DocxBuilder(body).file("image", "media/foto uno.png", png, "img").read().paragraphs[0]

    @Test fun imageIsAnAddressNotData() {
        val builder = DocxBuilder(run(drawing("inline>", blip))).file("image", "media/foto uno.png", png, "img")
        val image = builder.read().paragraphs[0].only<Image>()
        assertEquals("res/word/media/foto%20uno.png", image.address)
        assertEquals(listOf(100.0, 50.0), listOf(image.width, image.height))
        assertEquals("object-view-box:inset(0% 0% 0% 10%);", image.css)
        WordReader.open(builder.save(), "a.docx").use {
            assertTrue("alt=\"Una &quot;foto&quot;\"" in it.html(0))
            assertArrayEquals(png, it.resource("word/media/foto uno.png")!!.bytes)
            assertNull(it.resource("word/document.xml"))
        }
    }

    @Test fun textRunsBesideAnAnchoredImage() {
        fun css(offset: Int) = paragraphOf(run(drawing("anchor distL=\"114300\" distR=\"114300\"><wp:positionH relativeFrom=\"column\"><wp:posOffset>$offset</wp:posOffset></wp:positionH><wp:wrapSquare/>", blip.replace("l=\"10000\"", "")))).only<Image>().css
        assertEquals("float:left;margin:0px 12px 0px 10px;", css(95250))
        assertEquals("float:right;margin:0px 24px 0px 12px;", css(4762500))
    }

    @Test fun missingImagesAndChartsSayIt() {
        assertNull(paragraphOf(run(drawing("inline>", "<a:blip r:embed=\"altro\"/>"))).only<Image>().address)
        val read = DocxBuilder(run(drawing("inline>", "", "http://x/2006/chart"))).result()
        assertEquals("Grafico non mostrato", read.document.paragraphs[0].only<Image>().reason)
        assertEquals(listOf("Grafico non mostrato."), read.warnings)
    }

    @Test fun anchoredImagesStayInPlace() {
        fun image(vertical: String, behind: Int, before: String = "") = DocxBuilder(before + run(drawing(
            "anchor behindDoc=\"$behind\"><wp:positionH relativeFrom=\"page\"><wp:posOffset>0</wp:posOffset></wp:positionH><wp:positionV relativeFrom=\"$vertical\"><wp:posOffset>190500</wp:posOffset></wp:positionV><wp:wrapNone/>", blip.replace("l=\"10000\"", "")
        ))).file("image", "media/foto uno.png", png, "img")
        assertEquals("position:absolute;left:-96px;top:-76px;z-index:-1;", image("page", 1).read().paragraphs[0].only<Image>().css)
        assertEquals("position:absolute;left:-96px;top:20px;", image("margin", 0).read().paragraphs[0].only<Image>().css)
        assertEquals("position:absolute;left:-96px;margin-top:20px;", image("paragraph", 0).read().paragraphs[0].only<Image>().css)
        // la riga in cui è ancorata resta alta quanto una riga, e l'immagine può uscire dai margini
        val html = image("page", 0).html()
        assertTrue(html, Regex("<img class=\"sky-docx-float\" style=\"width:100px;height:auto;[^>]*><br>").containsMatchIn(html))
    }

    @Test fun backgroundsInContinuedSections() {
        val image = run(drawing("anchor behindDoc=\"1\"><wp:positionV relativeFrom=\"page\"><wp:posOffset>0</wp:posOffset></wp:positionV><wp:wrapNone/>", blip.replace("l=\"10000\"", "")))
        // quanto è alta la sezione di prima lo sa il visore
        val css = DocxBuilder(paragraph("prima") + DocxBuilder.section() + image + DocxBuilder.section("<w:type w:val=\"continuous\"/>")).file("image", "media/foto uno.png", png, "img").read().paragraphs[1].only<Image>().css
        assertTrue(css, "top:calc(-96px - var(--above,0px));" in css)
    }

    @Test fun bigImagesOnUnknownPagesStayInline() {
        val anchor = "anchor><wp:positionV relativeFrom=\"page\"><wp:posOffset>0</wp:posOffset></wp:positionV><wp:wrapNone/>"
        val scan = run(drawing(anchor, blip.replace("l=\"10000\"", "")).replace("cy=\"476250\"", "cy=\"9000000\""))
        val images = DocxBuilder("$scan<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>$scan").file("image", "media/foto uno.png", png, "img").read().paragraphs.flatMap { it.inlines }.filterIsInstance<Image>()
        assertEquals(listOf(true, false), images.map { it.floating })
    }

    @Test fun chartsAreDrawnWithTheThemeColors() {
        val chart = ChartSamples.chart(ChartSamples.plot("barChart", "", ChartSamples.series(0, "Spese", 1.0, 3.0, 2.0)))
        val theme = "<w:themeElements><w:clrScheme><w:accent1><w:srgbClr val=\"12AB34\"/></w:accent1></w:clrScheme></w:themeElements>"
        val builder = DocxBuilder(run(drawing("inline>", "<c:chart xmlns:c=\"c\" r:id=\"c1\"/>", "http://x/2006/chart"))).part("theme", theme).file("chart", "charts/chart1.xml", chart.toByteArray(), "c1")
        val image = builder.read().paragraphs[0].only<Image>()
        assertEquals("res/chart-1.svg", image.address)
        WordReader.open(builder.save(), "a.docx").use {
            val svg = String(it.resource("chart-1.svg")!!.bytes)
            assertTrue(svg, svg.startsWith("<svg") && "#12ab34" in svg)
            assertEquals(emptyList<String>(), it.info.warnings)
        }
    }

    @Test fun lighterAndDarkerColorsAreThoseOfOffice() {
        val colors = DrawingColors(WordTheme(null), null)
        fun color(change: String) = colors.resolve(net.maxeo.casadoc.view.ooxml.Xml.parse("<srgbClr val=\"156082\"><$change/></srgbClr>"))
        assertEquals("#ccd2d8", color("tint val=\"40000\""))
        assertEquals("#042433", color("shade val=\"15000\""))
    }

    private fun box(text: String) = "<wps:wsp><wps:spPr><a:prstGeom prst=\"rect\"/><a:solidFill><a:srgbClr val=\"FFEEDD\"/></a:solidFill><a:ln w=\"19050\"><a:solidFill><a:srgbClr val=\"0000FF\"/></a:solidFill></a:ln></wps:spPr><wps:txbx><w:txbxContent>$text</w:txbxContent></wps:txbx><wps:bodyPr anchor=\"ctr\"/></wps:wsp>"

    @Test fun textBoxStaysWhereItIs() {
        val anchor = "anchor behindDoc=\"0\"><wp:positionH relativeFrom=\"page\"><wp:posOffset>1905000</wp:posOffset></wp:positionH><wp:positionV relativeFrom=\"margin\"><wp:posOffset>95250</wp:posOffset></wp:positionV><wp:wrapNone/>"
        val new = drawing(anchor, box(paragraph("dentro")))
        val old = "<w:pict><v:shape style=\"width:10pt\"><v:textbox><w:txbxContent>${paragraph("doppione")}</w:txbxContent></v:textbox></v:shape></w:pict>"
        val body = "<w:p><w:r><w:t>fuori</w:t></w:r><w:r><mc:AlternateContent><mc:Choice Requires=\"wps\">$new</mc:Choice><mc:Fallback>$old</mc:Fallback></mc:AlternateContent></w:r></w:p>"
        val p = paragraphOf(body)
        val shape = p.inlines[0] as Shape
        assertEquals("dentro", (shape.blocks.single() as Paragraph).text)
        for (piece in listOf("position:absolute;left:104px;top:10px;width:100px;min-height:50px;", "background-color:#ffeedd", "border:2px solid #0000ff", "justify-content:center")) assertTrue("$piece manca in ${shape.css}", piece in shape.css)
        // dopo la prima pagina vera la posizione sul foglio non si sa più
        val later = DocxBuilder("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>$body").read().paragraphs[1].inlines[0] as Shape
        assertTrue(later.css, "top:" !in later.css)
    }

    @Test fun groupedShapesKeepTheirPlace() {
        val inside = box(paragraph("a")).replace("<wps:spPr>", "<wps:spPr><a:xfrm><a:off x=\"100\" y=\"200\"/><a:ext cx=\"500\" cy=\"100\"/></a:xfrm>")
        val group = "<wpg:wgp><wpg:grpSpPr><a:xfrm><a:chOff x=\"0\" y=\"100\"/><a:chExt cx=\"1000\" cy=\"500\"/></a:xfrm></wpg:grpSpPr>$inside</wpg:wgp>"
        val shape = paragraphOf(run(drawing("inline>", group))).only<Shape>().shapes.single() as Shape
        assertTrue(shape.css, shape.css.startsWith("position:absolute;left:10px;top:10px;width:50px;min-height:10px;"))
    }

    @Test fun oldDrawingsAreRead() {
        val image = paragraphOf(run("<w:pict><v:shape style=\"width:75pt;height:30pt;margin-left:-22.5pt;position:absolute\"><v:imagedata r:id=\"img\"/><w10:wrap type=\"square\"/></v:shape></w:pict>")).only<Image>()
        assertEquals("float:left;margin:0px 0px 0px -30px;", image.css)
        assertEquals(100.0, image.width, 0.01)
        val box = paragraphOf(run("<w:pict><v:shape type=\"#_x0000_t202\" style=\"width:75pt;height:30pt\" stroked=\"f\"><v:textbox><w:txbxContent>${paragraph("vecchia")}</w:txbxContent></v:textbox></v:shape></w:pict>")).only<Shape>()
        assertEquals("vecchia", (box.blocks.single() as Paragraph).text)
        assertTrue(box.css, "border" !in box.css)
        val mark = paragraphOf(run("<w:pict><v:shape style=\"position:absolute;width:300pt;height:100pt;rotation:315\" fillcolor=\"silver\"><v:textpath string=\"BOZZA\"/></v:shape></w:pict>")).only<Shape>()
        assertEquals("BOZZA", (mark.blocks.single() as Paragraph).text)
        assertTrue("rotate(315deg)" in mark.css)
    }

    @Test fun boxesInsideBoxesStop() {
        val deep = (0 until 60).fold(paragraph("fondo")) { inner, _ -> run("<w:pict><v:rect style=\"width:75pt;height:30pt\"><v:textbox><w:txbxContent>$inner</w:txbxContent></v:textbox></v:rect></w:pict>") }
        assertEquals(1, DocxBuilder(deep).read().paragraphs.size)
    }

    @Test fun revisionsAreAccepted() {
        val body = "<w:p><w:ins><w:r><w:t>nuovo</w:t></w:r></w:ins><w:del><w:r><w:delText>vecchio</w:delText><w:t>vecchio</w:t></w:r></w:del><w:r><w:commentReference w:id=\"0\"/></w:r></w:p>" +
            "<w:p><w:pPr><w:rPr><w:del/></w:rPr></w:pPr><w:del><w:r><w:delText>tolto</w:delText></w:r></w:del></w:p>"
        assertEquals(listOf("nuovo"), DocxBuilder(body).read().paragraphs.map { it.text })
    }

    @Test fun equationsAreReadable() {
        fun r(s: String) = "<m:r><m:t>$s</m:t></m:r>"
        val body = "<w:p><m:oMath>${r("x=")}<m:f><m:num>${r("-b")}<m:rad><m:deg/><m:e><m:sSup><m:e>${r("b")}</m:e><m:sup>${r("2")}</m:sup></m:sSup>${r("-4ac")}</m:e></m:rad></m:num><m:den>${r("2a")}</m:den></m:f>" +
            "<m:nary><m:naryPr><m:chr m:val=\"∑\"/></m:naryPr><m:sub>${r("i=0")}</m:sub><m:sup>${r("n")}</m:sup><m:e>${r("i")}</m:e></m:nary></m:oMath></w:p>"
        val p = DocxBuilder(body).read().paragraphs[0]
        assertEquals("x=(-b√(b^2-4ac))/2a∑i=0n i", p.text)
        assertEquals(listOf("i=0", "n"), p.runs.filter { "vertical-align" in it.css }.map { it.text })
    }

    @Test fun embeddedFontsAreRestored() {
        val key = "{00112233-4455-6677-8899-AABBCCDDEEFF}"
        val mask = key.filter { it.isLetterOrDigit() }.chunked(2).map { it.toInt(16) }.reversed()
        val font = ByteArray(40) { it.toByte() }
        val hidden = ByteArray(40) { if (it < 32) (font[it].toInt() xor mask[it % 16]).toByte() else font[it] }
        val file = DocxBuilder(paragraph("x")).part("fontTable", "<w:font w:name=\"Mio'\"><w:embedBold r:id=\"f\" w:fontKey=\"$key\"/></w:font>").file("font", "fonts/font1.odttf", hidden, "nessuno")
            .file("../word/_rels/fontTable.xml.rels", "_rels/fontTable.xml.rels", "<Relationships><Relationship Id=\"f\" Type=\"x/font\" Target=\"fonts/font1.odttf\"/></Relationships>".toByteArray(), "r").save()
        WordReader.open(file, "a.docx").use {
            assertTrue("@font-face{font-family:'Mio';font-weight:700;font-style:normal;src:url('res/word/fonts/font1.odttf');}" in it.html(0))
            assertArrayEquals(font, it.resource("word/fonts/font1.odttf")!!.bytes)
        }
    }

    @Test fun formatsStack() {
        val css = RunFormat(size = 12.0, font = "Times New Roman'};x", script = RunFormat.Script.SUPER, highlight = RunFormat.NO_COLOR, shade = "#ffffff").css()
        assertEquals("background-color:#ffffff;font-size:7.8pt;vertical-align:super;font-family:'Times New Romanx',serif;", css)
    }
}
