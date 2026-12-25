package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.odf.OdpSample.Companion.PAINTED
import net.maxeo.casadoc.view.odf.OdpSample.Companion.box
import net.maxeo.casadoc.view.odf.OdpSample.Companion.custom
import net.maxeo.casadoc.view.odf.OdpSample.Companion.place
import net.maxeo.casadoc.view.odf.OdpSample.Companion.style
import net.maxeo.casadoc.view.powerpoint.SlidePage
import net.maxeo.casadoc.view.powerpoint.model.ChartElement
import net.maxeo.casadoc.view.powerpoint.model.Geometry
import net.maxeo.casadoc.view.powerpoint.model.Link
import net.maxeo.casadoc.view.powerpoint.model.PictureElement
import net.maxeo.casadoc.view.powerpoint.model.ShapeElement
import net.maxeo.casadoc.view.powerpoint.model.TableElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OdpReaderTest {
    private val png = net.maxeo.casadoc.view.powerpoint.PptxSample.PNG

    @Test fun `titoli, misure, note e file piatto`() {
        val notes = "<presentation:notes>${box(place(0, 0, 9, 9), "<text:p>Prima</text:p><text:p>Seconda<text:s text:c=\"2\"/>riga</text:p>", "presentation:class=\"notes\"")}</presentation:notes>"
        val sample = OdpSample(box(place(10, 20, 300, 40), "<text:p>Gita al <text:span>lago</text:span></text:p>", "presentation:class=\"title\"") + notes, box(place(0, 0, 9, 9), "<text:p>x</text:p>"))
        for (flat in listOf(false, true)) sample.use(flat) { p ->
            assertEquals(listOf("Gita al lago", ""), p.titles)
            assertEquals(960.0, p.width, 0.01)
            assertEquals("Prima\nSeconda  riga", p.slide(0).notes)
            assertEquals(1, p.slide(1).elements.size)
        }
    }

    @Test fun `il testo eredita da span, paragrafo, forma e stili con un nome`() {
        val sample = OdpSample(box(place(0, 0, 300, 90), "<text:p text:style-name=\"P1\">uno  <text:span text:style-name=\"T1\">due</text:span>\n tre</text:p>", "draw:style-name=\"gr2\""))
        sample.common = style("graphic", "madre", "<style:text-properties fo:font-size=\"20pt\" fo:color=\"#112233\" fo:font-family=\"'Liberation Sans', sans-serif\"/>")
        sample.styles = style("graphic", "gr2", "<style:graphic-properties draw:textarea-vertical-align=\"middle\" fo:padding-left=\"5px\"/>", "madre") +
            style("paragraph", "P1", "<style:paragraph-properties fo:text-align=\"center\" fo:line-height=\"90%\"/>") +
            style("text", "T1", "<style:text-properties fo:font-size=\"50%\" fo:font-weight=\"bold\" style:text-position=\"super 58%\"/>")
        val text = sample.only<ShapeElement>().text!!
        val p = text.paragraphs.single()
        assertEquals(listOf("uno ", "due", " tre"), p.runs.map { it.text })
        assertEquals(listOf(20.0, 10.0, 20.0), p.runs.map { it.sizePt })
        assertEquals("#112233", p.runs[1].color)
        assertEquals("Liberation Sans", p.runs[1].font)
        assertTrue(p.runs[1].bold && p.runs[1].baseline > 0)
        assertEquals("center", p.align)
        assertEquals("1.08", p.lineHeight)
        assertEquals(5.0, text.insets.left, 0.01)
    }

    @Test fun `gli elenchi hanno segni, numeri e rientri del loro livello`() {
        fun level(kind: String, n: Int, attributes: String) = "<text:list-level-style-$kind text:level=\"$n\" $attributes><style:list-level-properties text:space-before=\"${n * 10}px\" text:min-label-width=\"15px\"/></text:list-level-style-$kind>"
        fun item(text: String) = "<text:list-item><text:p>$text</text:p></text:list-item>"
        val sample = OdpSample(
            box(place(0, 0, 300, 90), "<text:list text:style-name=\"L1\">${item("a")}<text:list-item><text:list>${item("b")}${item("c")}</text:list></text:list-item></text:list><text:p>d</text:p>")
        )
        sample.styles = "<text:list-style style:name=\"L1\">${level("bullet", 1, "text:bullet-char=\"●\"")}${level("number", 2, "style:num-format=\"a\" style:num-suffix=\")\" text:start-value=\"3\"")}</text:list-style>"
        val p = sample.only<ShapeElement>().text!!.paragraphs
        assertEquals(listOf("●", "c)", "d)", null), p.map { it.bullet })
        assertEquals(listOf(25.0, 35.0, 35.0, 0.0), p.map { it.marginLeft })
        assertEquals(-15.0, p[1].indent, 0.01)
    }

    @Test fun `mastro, segnaposto e campi`() {
        val sample = OdpSample(box(place(0, 0, 9, 9), "", "presentation:class=\"title\" presentation:placeholder=\"true\""))
        sample.master = "<draw:rect draw:style-name=\"grM\" ${place(0, 700, 960, 20)}/>" + box(place(0, 0, 9, 9), "<text:p>Fare clic</text:p>", "presentation:class=\"title\"") +
            box(place(0, 0, 99, 9), "<text:p><presentation:footer/></text:p>", "presentation:class=\"footer\"") + box(place(0, 0, 99, 9), "<text:p><text:page-number>&lt;numero&gt;</text:page-number></text:p>", "presentation:class=\"page-number\"")
        sample.masterStyles = style("graphic", "grM", "<style:graphic-properties draw:fill=\"solid\" draw:fill-color=\"#00ff00\" draw:stroke=\"none\"/>") + style("drawing-page", "dpM", "<style:drawing-page-properties draw:fill=\"solid\" draw:fill-color=\"#eeeeee\"/>")
        sample.styles = style("drawing-page", "dp1", "<style:drawing-page-properties presentation:display-footer=\"true\" presentation:display-page-number=\"true\"/>")
        sample.pageAttributes = "draw:style-name=\"dp1\" presentation:use-footer-name=\"f1\""
        sample.declarations = "<presentation:footer-decl presentation:name=\"f1\">Piede</presentation:footer-decl>"
        val slide = sample.slide()
        assertEquals("#eeeeee", slide.background)
        assertEquals(listOf(null, "Piede", "1"), slide.elements.map { (it as ShapeElement).text?.paragraphs?.firstOrNull()?.runs?.single()?.text })
        sample.styles = style("drawing-page", "dp1", "<style:drawing-page-properties presentation:background-objects-visible=\"false\" draw:fill=\"gradient\" draw:fill-gradient-name=\"g\"/>")
        sample.common = "<draw:gradient draw:name=\"g\" draw:style=\"linear\" draw:angle=\"0\" draw:start-color=\"#ff0000\" draw:end-color=\"#0000ff\"/>"
        assertEquals("linear-gradient(180deg, #ff0000 0%, #0000ff 100%)", sample.slide().background)
        assertTrue(sample.slide().elements.isEmpty())
    }

    @Test fun `le forme semplici si riconoscono dal tracciato`() {
        fun one(shape: String) = OdpSample(shape).apply { styles = PAINTED }.only<ShapeElement>()
        assertEquals(Geometry.RECT, one(custom(place(0, 0, 90, 40), "M 0 0 L 21600 0 21600 21600 0 21600 0 0 Z N")).geometry)
        assertEquals(Geometry.ELLIPSE, one(custom(place(0, 0, 90, 40), "U 10800 10800 10800 10800 0 360 Z N")).geometry)
        val round = one(custom(place(0, 0, 200, 100), "M ?f7 0 X 0 ?f8 L 0 ?f9 Y ?f7 21600 L ?f10 21600 X 21600 ?f9 L 21600 ?f8 Y ?f10 0 Z N",
            "<draw:equation draw:name=\"f7\" draw:formula=\"left+\$0\"/><draw:equation draw:name=\"f8\" draw:formula=\"top+\$0\"/><draw:equation draw:name=\"f9\" draw:formula=\"bottom-\$0\"/><draw:equation draw:name=\"f10\" draw:formula=\"right-\$0\"/>",
            "draw:modifiers=\"5400\" draw:path-stretchpoint-x=\"10800\" draw:path-stretchpoint-y=\"10800\""))
        assertEquals(Geometry.ROUND_RECT, round.geometry)
        assertEquals(25.0, round.cornerRadius, 0.1)
        val triangle = one(custom(place(0, 0, 100, 50), "M ?f0 0 L 21600 21600 0 21600 Z N", "<draw:equation draw:name=\"f0\" draw:formula=\"if(\$0 - 1, 21600 / 2, -5) * cos(0)\"/>", "draw:modifiers=\"5400\""))
        assertEquals("M50,0L100,50L0,50Z", triangle.paths.single().data)
        assertEquals("#ff0000", triangle.fill)
        assertEquals(2.0, triangle.line!!.width, 0.01)
    }

    @Test fun `formule circolari e tracciati rotti non bloccano`() {
        val equations = "<draw:equation draw:name=\"a\" draw:formula=\"?b + 1\"/><draw:equation draw:name=\"b\" draw:formula=\"?a * (((2\"/>"
        val shape = OdpSample(custom(place(0, 0, 100, 50), "M ?a ?b L ?c \$9 L 21600 Z Q A 1 2 N K", equations) + custom(place(0, 0, 10, 10), "")).apply { styles = PAINTED }.slide()
        assertEquals(2, shape.elements.size)
    }

    @Test fun `le trasformazioni girano attorno al centro`() {
        val shape = "<draw:rect draw:style-name=\"gr1\" svg:width=\"100px\" svg:height=\"40px\" draw:transform=\"translate(-50px -20px) rotate(-0.5235988) translate(300px 200px)\"/>"
        val f = OdpSample(shape).apply { styles = PAINTED }.only<ShapeElement>().frame
        assertEquals(listOf(250L, 180L, 100L, 40L, 30L), listOf(f.x, f.y, f.width, f.height, f.rotation).map { Math.round(it) })
    }

    @Test fun `gruppi, linee e collegamenti`() {
        val click = "<office:event-listeners><presentation:event-listener script:event-name=\"dom:click\" presentation:action=\"show\" xlink:href=\"#Pagina 2\"/></office:event-listeners>"
        val sample = OdpSample(
            "<draw:g><draw:g><draw:rect draw:style-name=\"gr1\" ${place(5, 5, 9, 9)}>$click</draw:rect></draw:g></draw:g>" +
                "<draw:line draw:style-name=\"gr1\" svg:x1=\"90px\" svg:y1=\"10px\" svg:x2=\"10px\" svg:y2=\"50px\"/>" +
                "<draw:connector draw:style-name=\"gr1\" svg:x1=\"0px\" svg:y1=\"0px\" svg:x2=\"100px\" svg:y2=\"50px\"/>" +
                "<draw:a xlink:href=\"https://example.org/\">${box(place(0, 0, 90, 9), "<text:p>sito</text:p>")}</draw:a>", ""
        ).apply { styles = PAINTED }
        val all = sample.slide().elements.map { it as ShapeElement }
        assertEquals(1, (all[0].link as Link.ToSlide).index)
        assertTrue(all[1].geometry == Geometry.LINE && all[1].frame.flipH && !all[1].frame.flipV)
        assertEquals("M0,0L50,0L50,50L100,50", all[2].paths.single().data)
        assertEquals("https://example.org/", (all[3].link as Link.Web).address)
    }

    @Test fun `immagini ritagliate, mancanti e senza estensione`() {
        fun picture(href: String, extra: String = "") = "<draw:frame draw:style-name=\"clip\" ${place(0, 0, 90, 90)}>$extra<draw:image xlink:href=\"$href\"/></draw:frame>"
        val sample = OdpSample(picture("Pictures/a.png") + picture("Pictures/manca.png") + picture("./ObjectReplacements/Object 1", "<draw:object xlink:href=\"./Object 1\"/>"))
        sample.styles = style("graphic", "clip", "<style:graphic-properties fo:clip=\"rect(0px, 0.25px, 0px, 0.5px)\"/>")
        sample.parts["Pictures/a.png"] = png
        sample.parts["ObjectReplacements/Object 1"] = png
        val all = sample.slide().elements.map { it as PictureElement }
        assertEquals("res/Pictures/a.png", all[0].source)
        assertNull(all[1].source)
        assertEquals("image/png", sample.use { it.resource("senza-nome/ObjectReplacements/Object 1") }!!.type)
        assertTrue(all[2].source!!.startsWith("res/senza-nome/"))
    }

    @Test fun `tabelle con celle unite e modello`() {
        fun cell(text: String, attributes: String = "") = "<table:table-cell $attributes><text:p>$text</text:p></table:table-cell>"
        val sample = OdpSample(
            "<draw:frame ${place(10, 10, 200, 60)}><table:table table:template-name=\"t\" table:use-first-row-styles=\"true\"><table:table-column table:style-name=\"co\" table:number-columns-repeated=\"2\"/>" +
                "<table:table-row>${cell("a", "table:number-columns-spanned=\"2\"")}<table:covered-table-cell/></table:table-row><table:table-row>${cell("b")}${cell("c", "table:style-name=\"ce\"")}</table:table-row></table:table></draw:frame>"
        )
        sample.common = "<table:table-template table:name=\"t\"><table:first-row table:style-name=\"capo\"/><table:body table:style-name=\"corpo\"/></table:table-template>" +
            style("table-cell", "capo", "<style:graphic-properties draw:fill=\"solid\" draw:fill-color=\"#0000ff\"/>") + style("table-cell", "corpo", "<style:paragraph-properties fo:border=\"1px solid #cccccc\"/>")
        sample.styles = style("table-column", "co", "<style:table-column-properties style:column-width=\"100px\"/>") + style("table-cell", "ce", "<style:table-cell-properties fo:background-color=\"#ffff00\"/>")
        val table = sample.only<TableElement>()
        assertEquals(listOf(100.0, 100.0), table.columns)
        assertEquals(2, table.rows[0].cells.single().columnSpan)
        assertEquals("#0000ff", table.rows[0].cells[0].fill)
        assertEquals(listOf(null, "#ffff00"), table.rows[1].cells.map { it.fill })
        assertEquals("#cccccc", table.rows[1].cells[0].left!!.color)
        // sotto lo stile della prima riga resta quello del corpo
        assertEquals("#cccccc", table.rows[0].cells[0].left!!.color)
    }

    @Test fun `un grafico incorporato si disegna`() {
        fun row(vararg cells: String) = "<table:table-row>${cells.joinToString("") { c -> if (c.toDoubleOrNull() == null) "<table:table-cell><text:p>$c</text:p></table:table-cell>" else "<table:table-cell office:value-type=\"float\" office:value=\"$c\"/>" }}</table:table-row>"
        val chart = "<office:document-content ${OdpSample.NS}><office:automatic-styles>${style("chart", "s", "<style:graphic-properties draw:fill=\"solid\" draw:fill-color=\"#12ab34\"/>")}</office:automatic-styles><office:body><office:chart>" +
            "<chart:chart chart:class=\"chart:bar\"><chart:title><text:p>Visite</text:p></chart:title><chart:plot-area><chart:axis chart:dimension=\"x\"><chart:categories table:cell-range-address=\"local-table.A2:.A3\"/></chart:axis><chart:axis chart:dimension=\"y\"/>" +
            "<chart:series chart:style-name=\"s\" chart:label-cell-address=\"local-table.B1\" chart:values-cell-range-address=\"local-table.\$B\$2:.\$B\$3\"/></chart:plot-area><table:table table:name=\"local-table\">${row("", "Lago")}${row("Gen", "4")}${row("Feb", "7")}</table:table></chart:chart></office:chart></office:body></office:document-content>"
        val sample = OdpSample("<draw:frame ${place(0, 0, 400, 300)}><draw:object xlink:href=\"./Object 1\"/></draw:frame>")
        sample.parts["Object 1/content.xml"] = chart.toByteArray()
        val svg = sample.only<ChartElement>().svg
        for (s in listOf("Visite", "Gen", "Feb", "#12ab34")) assertTrue(s, s in svg)
    }

    @Test fun `file rovinati danno un messaggio`() {
        val good = File.createTempFile("prova", ".odp").also { OdpSample("").write(it) }
        val bad = File.createTempFile("prova", ".odp")
        try {
            bad.writeBytes(good.readBytes().let { it.copyOf(it.size / 2) })
            assertThrows(Exception::class.java) { OdpReader.open(bad, "a.odp") }
            bad.writeText("<office:document ${OdpSample.NS}><office:body>")
            assertThrows(UnreadableException::class.java) { OdpReader.open(bad, "a.fodp") }
            assertThrows(UnreadableException::class.java) { OdpSample().use { } }
        } finally {
            good.delete()
            bad.delete()
        }
        // gruppi uno dentro l'altro oltre il limite: la slide avvisa e resta
        val deep = OdpSample("<draw:g>".repeat(60) + "<draw:rect ${place(0, 0, 9, 9)}/>" + "</draw:g>".repeat(60))
        assertTrue(deep.slide().warnings.single().startsWith("Questa slide è molto complicata"))
        deep.use { assertTrue("sky-pptx-surface" in SlidePage(it).html(0)) }
    }
}
