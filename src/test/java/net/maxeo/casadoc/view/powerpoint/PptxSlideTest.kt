package net.maxeo.casadoc.view.powerpoint

import net.maxeo.casadoc.view.powerpoint.PptxSample.Companion.PNG
import net.maxeo.casadoc.view.powerpoint.PptxSample.Companion.fill
import net.maxeo.casadoc.view.powerpoint.PptxSample.Companion.frame
import net.maxeo.casadoc.view.powerpoint.PptxSample.Companion.geometry
import net.maxeo.casadoc.view.powerpoint.PptxSample.Companion.group
import net.maxeo.casadoc.view.powerpoint.PptxSample.Companion.paragraph
import net.maxeo.casadoc.view.powerpoint.PptxSample.Companion.picture
import net.maxeo.casadoc.view.powerpoint.PptxSample.Companion.place
import net.maxeo.casadoc.view.powerpoint.PptxSample.Companion.placeholder
import net.maxeo.casadoc.view.powerpoint.PptxSample.Companion.shape
import net.maxeo.casadoc.view.powerpoint.model.Frame
import net.maxeo.casadoc.view.powerpoint.model.Geometry
import net.maxeo.casadoc.view.powerpoint.model.GroupElement
import net.maxeo.casadoc.view.powerpoint.model.MissingElement
import net.maxeo.casadoc.view.powerpoint.model.PictureElement
import net.maxeo.casadoc.view.powerpoint.model.ShapeElement
import net.maxeo.casadoc.view.powerpoint.model.TableElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Come una slide eredita, posiziona e colora i suoi elementi. */
class PptxSlideTest {
    private fun assertFrame(x: Number, y: Number, width: Number, height: Number, f: Frame) =
        assertEquals(listOf(x, y, width, height).map { css(it.toDouble()) }, listOf(f.x, f.y, f.width, f.height).map(::css))

    private fun text(vararg paragraphs: String) = PptxSample(shape(place(0, 0, 300, 200), paragraphs.joinToString(""))).only<ShapeElement>().text!!

    @Test fun `il segnaposto prende la posizione dal layout e lo stile dal master`() {
        val title = PptxSample(placeholder("title", text = paragraph("Benvenuti"))).apply { layout = placeholder("title", place = place(50, 40, 860, 100)) }.only<ShapeElement>()
        assertFrame(50, 40, 860, 100, title.frame)
        val run = title.text!!.paragraphs[0].runs[0]
        assertEquals(44.0, run.sizePt, 0.0)
        assertTrue(run.bold)
        assertEquals("#000000", run.color)
        assertEquals("Verdana", run.font)
    }

    @Test fun `se il layout non dice la posizione vale quella del master`() {
        val title = PptxSample(placeholder("ctrTitle", text = paragraph("Titolo"))).apply { master = placeholder("title", place = place(10, 20, 300, 60)) }.only<ShapeElement>()
        assertFrame(10, 20, 300, 60, title.frame)
    }

    @Test fun `quello che è scritto nel testo vince`() {
        val sample = PptxSample(placeholder("title", text = paragraph("Titolo", run = "<a:rPr sz=\"2000\" b=\"0\"/>"))).apply { layout = placeholder("title", place = place(0, 0, 100, 50)) }
        val run = sample.only<ShapeElement>().text!!.paragraphs[0].runs[0]
        assertEquals(20.0, run.sizePt, 0.0)
        assertFalse(run.bold)
    }

    @Test fun `gli elenchi ereditano punti e rientri per livello`() {
        val sample = PptxSample(placeholder("body", "1", paragraph("Primo") + paragraph("Dettaglio", "<a:pPr lvl=\"1\"/>") + paragraph("Senza", "<a:pPr><a:buNone/></a:pPr>")))
        val p = sample.apply { layout = placeholder("body", "1", place = place(50, 160, 860, 400)) }.only<ShapeElement>().text!!.paragraphs
        assertEquals(listOf("•", "-", null), p.map { it.bullet })
        assertEquals(36.0, p[0].marginLeft, 0.01)
        assertEquals(-36.0, p[0].indent, 0.01)
        assertEquals(listOf(28.0, 24.0, 28.0), p.map { it.runs[0].sizePt })
    }

    @Test fun `la misura del paragrafo è quella del pezzo più grande`() {
        val p = text(paragraph("piccolo", run = "<a:rPr sz=\"750\"/>"), "<a:p><a:r><a:rPr sz=\"750\"/><a:t>a</a:t></a:r><a:r><a:rPr sz=\"1725\"/><a:t>b</a:t></a:r></a:p>", "<a:p><a:endParaRPr sz=\"900\"/></a:p>").paragraphs
        assertEquals(listOf(7.5, 17.25, 9.0), p.map { it.sizePt })
        assertNull(p[0].bullet)
    }

    @Test fun `gli elenchi numerati contano, e un numero di partenza diverso riavvia`() {
        fun item(text: String, start: Int? = null) = paragraph(text, "<a:pPr><a:buAutoNum type=\"arabicPeriod\"${start?.let { " startAt=\"$it\"" }.orEmpty()}/></a:pPr>")
        assertEquals(listOf("1.", "2.", "3."), text(item("a"), item("b"), item("c")).paragraphs.map { it.bullet })
        assertEquals(listOf("1.", "2.", null, "3."), text(item("a", 1), item("b", 2), "<a:p/>", item("c", 3)).paragraphs.map { it.bullet })
        assertEquals(listOf("1.", null, "1."), text(item("a"), paragraph("fuori"), item("b")).paragraphs.map { it.bullet })
    }

    @Test fun `i formati dei numeri d'elenco`() {
        assertEquals(listOf("(c)", "BB.", "xiv)", "IX"), listOf("alphaLcParenBoth" to 3, "alphaUcPeriod" to 28, "romanLcParenR" to 14, "romanUcPlain" to 9).map { (t, n) -> TextStyle.formatNumber(t, n) })
        // un numero enorme non diventa un testo enorme
        assertEquals("32767.", TextStyle.formatNumber("alphaLcPeriod", 32767))
    }

    @Test fun `il gruppo porta i figli nel suo rettangolo`() {
        val g = PptxSample(group(place(100, 100, 500, 500), 1000, 1000, 250, 250, shape(place(1010, 1020, 50, 30), paragraph("x")))).only<GroupElement>()
        assertFrame(100, 100, 500, 500, g.frame)
        assertFrame(20, 40, 100, 60, g.children.single().frame)
    }

    @Test fun `i gruppi uno dentro l'altro si compongono`() {
        val inner = group(place(50, 50, 100, 100), 0, 0, 50, 50, shape(place(10, 10, 20, 20), paragraph("x")))
        val g = PptxSample(group(place(0, 0, 400, 400), 0, 0, 200, 200, inner)).only<GroupElement>().children.single() as GroupElement
        assertFrame(100, 100, 200, 200, g.frame)
        assertFrame(40, 40, 80, 80, g.children.single().frame)
    }

    @Test fun `rotazione, specchiature e riempimento del gruppo`() {
        val s = shape(place(10, 10, 100, 40, " rot=\"5400000\" flipH=\"1\""), properties = geometry("rect") + "<a:grpFill/>")
        val e = PptxSample(group(place(0, 0, 200, 200), 0, 0, 200, 200, s, fill("00FF00"))).only<GroupElement>().children.single() as ShapeElement
        assertEquals(90.0, e.frame.rotation, 0.0)
        assertTrue(e.frame.flipH && !e.frame.flipV)
        assertEquals("#00ff00", e.fill)
    }

    @Test fun `il raggio degli angoli segue la regolazione`() {
        val s = shape(place(0, 0, 200, 100), properties = "<a:prstGeom prst=\"roundRect\"><a:avLst><a:gd name=\"adj\" fmla=\"val 50000\"/></a:avLst></a:prstGeom>" + fill("000000"))
        val e = PptxSample(s).only<ShapeElement>()
        assertEquals(Geometry.ROUND_RECT, e.geometry)
        assertEquals(50.0, e.cornerRadius, 0.01)
    }

    @Test fun `le forme del master stanno sotto, se la slide non le nasconde`() {
        val sample = PptxSample(shape(place(100, 100, 50, 50), paragraph("S"))).apply { master = shape(place(0, 0, 50, 50), paragraph("M"), geometry("rect") + fill("FF0000")) }
        assertEquals(listOf(0.0, 100.0), sample.slide().elements.map { it.frame.x })
        sample.slideAttributes = " showMasterSp=\"0\""
        assertEquals(1, sample.slide().elements.size)
    }

    @Test fun `le immagini hanno un indirizzo e il ritaglio`() {
        val sample = PptxSample(picture(place(10, 10, 200, 100), "<a:srcRect l=\"25000\" r=\"25000\"/>"))
        sample.relations += Triple("rIdImg", "image", "../media/una foto.png")
        sample.parts["ppt/media/una foto.png"] = PNG
        sample.use { p ->
            val e = p.slide(0).elements.single() as PictureElement
            assertEquals("res/ppt/media/una%20foto.png", e.source)
            assertEquals("Logo", e.label)
            assertEquals(0.25, e.crop!!.left, 0.0)
            assertEquals("image/png", p.resource("ppt/media/una foto.png")!!.type)
        }
    }

    @Test fun `un'immagine che non si può mostrare dice perché`() {
        val sample = PptxSample(picture(place(10, 10, 200, 100)))
        assertEquals("Immagine non disponibile", sample.only<PictureElement>().label)
        sample.relations += Triple("rIdImg", "image", "../media/a.tif")
        sample.parts["ppt/media/a.tif"] = PNG
        assertNull(sample.only<PictureElement>().source)
        assertEquals("Formato immagine non supportato", sample.only<PictureElement>().label)
    }

    @Test fun `la tabella tiene le fusioni e toglie le celle coperte`() {
        fun cell(text: String, attributes: String = "") = "<a:tc$attributes><a:txBody><a:bodyPr/>${paragraph(text)}</a:txBody><a:tcPr/></a:tc>"
        val e = PptxSample(frame("table", "<a:tbl><a:tblPr firstRow=\"1\"/><a:tblGrid><a:gridCol w=\"952500\"/><a:gridCol w=\"952500\"/></a:tblGrid>" +
            "<a:tr h=\"238125\">${cell("Titolo", " gridSpan=\"2\"")}${cell("", " hMerge=\"1\"")}</a:tr><a:tr h=\"238125\">${cell("A")}${cell("B")}</a:tr></a:tbl>")).only<TableElement>()
        assertEquals(listOf(100.0, 100.0), e.columns)
        assertEquals(listOf(1, 2), e.rows.map { it.cells.size })
        assertEquals(2, e.rows[0].cells[0].columnSpan)
        assertTrue(e.rows[0].cells[0].text.paragraphs[0].runs[0].bold)
        assertEquals("B", e.rows[1].cells[1].text.paragraphs[0].runs[0].text)
    }

    @Test fun `gli stili di tabella di PowerPoint si conoscono anche se il file non li ha`() {
        fun table(id: String) = PptxSample(frame("table", "<a:tbl><a:tblPr firstRow=\"1\" bandRow=\"1\"><a:tableStyleId>$id</a:tableStyleId></a:tblPr><a:tblGrid><a:gridCol w=\"952500\"/></a:tblGrid>" +
            "<a:tr h=\"1\"><a:tc><a:tcPr/></a:tc></a:tr>".repeat(3) + "</a:tbl>")).only<TableElement>()
        val medium = table("{5C22544A-7EE6-4342-B048-85BDC9FD1C3A}").rows.map { it.cells.single() }
        assertEquals(listOf("#ff0000", "#ff9999", "#ffcccc"), medium.map { it.fill })
        assertEquals("#ffffff", medium[0].bottom!!.color)
        assertNull(table("{2D5ABB26-0587-4C30-8999-92F81FD0307C}").rows[1].cells[0].left)
    }

    @Test fun `quello che non si sa disegnare diventa un riquadro`() {
        assertEquals("Grafico non mostrato", PptxSample(frame("chart", "")).only<MissingElement>().label)
        assertEquals("SmartArt non mostrato", PptxSample(frame("diagram", "")).only<MissingElement>().label)
        assertEquals("Oggetto incorporato non mostrato", PptxSample(frame("ole", "")).only<MissingElement>().label)
    }

    @Test fun `lo sfondo può essere un'immagine o una sfumatura`() {
        val sample = PptxSample(shape(place(0, 0, 9, 9), paragraph("x")))
        assertEquals("#ffffff", sample.slide().background)
        sample.background = "<p:bg><p:bgPr><a:gradFill><a:gsLst><a:gs pos=\"0\"><a:schemeClr val=\"accent1\"/></a:gs><a:gs pos=\"100000\"><a:srgbClr val=\"0000FF\"/></a:gs></a:gsLst><a:lin ang=\"5400000\"/></a:gradFill></p:bgPr></p:bg>"
        assertEquals("linear-gradient(180deg, #ff0000 0%, #0000ff 100%)", sample.slide().background)
    }
}
