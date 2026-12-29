package net.maxeo.casadoc.view.word

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import net.maxeo.casadoc.content.HiddenContent
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.ooxml.OfficePackage
import net.maxeo.casadoc.view.ooxml.PackageImages
import net.maxeo.casadoc.view.word.DocxBuilder.Companion.cell
import net.maxeo.casadoc.view.word.DocxBuilder.Companion.paragraph
import net.maxeo.casadoc.view.word.model.Break
import net.maxeo.casadoc.view.word.model.TabStop
import net.maxeo.casadoc.view.word.model.Table
import net.maxeo.casadoc.view.word.model.TextRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Paragrafi, stili, elenchi, tabelle. */
class WordReaderTest {
    private val styles = "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Calibri\"/><w:sz w:val=\"22\"/></w:rPr></w:rPrDefault></w:docDefaults>" +
        "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normale\"><w:name w:val=\"Normal\"/></w:style>" +
        "<w:style w:type=\"paragraph\" w:styleId=\"Titolo1\"><w:name w:val=\"heading 1\"/><w:basedOn w:val=\"Normale\"/><w:rPr><w:b/><w:sz w:val=\"72\"/></w:rPr></w:style>"

    private fun has(css: String, vararg pieces: String) = pieces.forEach { assertTrue("$it manca in $css", it in css) }

    @Test fun headingStyleIsInherited() {
        val p = DocxBuilder(paragraph("Titolo", "<w:pStyle w:val=\"Titolo1\"/>")).part("styles", styles).read().paragraphs[0]
        assertEquals(1, p.level)
        has(p.css, "font-weight:700", "font-size:36pt", "'Calibri',sans-serif")
    }

    @Test fun stylesInACircleDoNotLoop() {
        val circle = "<w:style w:type=\"paragraph\" w:styleId=\"A\"><w:basedOn w:val=\"B\"/></w:style><w:style w:type=\"paragraph\" w:styleId=\"B\"><w:basedOn w:val=\"A\"/><w:rPr><w:b/></w:rPr></w:style>"
        has(DocxBuilder(paragraph("x", "<w:pStyle w:val=\"A\"/>")).part("styles", circle).read().paragraphs[0].css, "font-weight:700")
    }

    @Test fun directFormatWins() {
        val run = DocxBuilder(paragraph("rosso", "", "<w:b/><w:i/><w:u w:val=\"single\"/><w:color w:val=\"FF0000\"/>")).part("styles", styles).read().paragraphs[0].runs[0]
        has(run.css, "font-weight:700", "font-style:italic", "text-decoration:underline;", "color:#ff0000")
    }

    @Test fun spacingAndIndentBecomeCss() {
        val css = DocxBuilder(paragraph("x", "<w:spacing w:before=\"240\" w:after=\"120\" w:line=\"360\" w:lineRule=\"auto\"/><w:ind w:left=\"720\" w:firstLine=\"360\"/><w:jc w:val=\"both\"/>")).read().paragraphs[0].css
        has(css, "padding-top:16px", "padding-bottom:8px", "padding-left:48px", "text-indent:24px", "line-height:1.8;", "text-align:justify")
    }

    @Test fun equalRunsAreJoinedAndSpacesKept() {
        val p = DocxBuilder("<w:p><w:r><w:t xml:space=\"preserve\">ciao </w:t></w:r><w:proofErr w:type=\"spellStart\"/><w:r><w:t>mondo</w:t></w:r><w:r><w:tab/></w:r><w:r><w:br/></w:r></w:p>").read().paragraphs[0]
        assertEquals("ciao mondo", p.runs.single().text)
        assertEquals(TabStop, p.inlines[1])
        assertEquals(Break.Kind.LINE, (p.inlines[2] as Break).kind)
    }

    @Test fun hiddenTextIsSkipped() = assertTrue(DocxBuilder(paragraph("nascosto", "", "<w:vanish/>")).read().paragraphs[0].inlines.isEmpty())

    @Test fun listsGetTheirMarkers() {
        fun level(i: Int, format: String, text: String, more: String = "") = "<w:lvl w:ilvl=\"$i\"><w:start w:val=\"1\"/><w:numFmt w:val=\"$format\"/><w:lvlText w:val=\"$text\"/><w:pPr><w:ind w:left=\"${720 * (i + 1)}\" w:hanging=\"360\"/></w:pPr>$more</w:lvl>"
        val numbering = "<w:abstractNum w:abstractNumId=\"0\">${level(0, "decimal", "%1.")}${level(1, "lowerLetter", "%1.%2)")}</w:abstractNum>" +
            "<w:abstractNum w:abstractNumId=\"1\">${level(0, "bullet", "&#xF0B7;", "<w:rPr><w:rFonts w:ascii=\"Symbol\"/><w:b/><w:color w:val=\"C00000\"/></w:rPr>")}</w:abstractNum>" +
            "<w:num w:numId=\"1\"><w:abstractNumId w:val=\"0\"/></w:num><w:num w:numId=\"2\"><w:abstractNumId w:val=\"1\"/></w:num>" +
            "<w:num w:numId=\"3\"><w:abstractNumId w:val=\"0\"/><w:lvlOverride w:ilvl=\"0\"><w:startOverride w:val=\"7\"/></w:lvlOverride></w:num>"
        fun item(id: Int, level: Int) = paragraph("x", "<w:numPr><w:ilvl w:val=\"$level\"/><w:numId w:val=\"$id\"/></w:numPr>")
        val read = DocxBuilder(item(1, 0) + item(1, 0) + item(1, 1) + item(1, 1) + item(1, 0) + item(2, 0) + item(3, 0) + item(9, 0)).part("numbering", numbering).read().paragraphs
        assertEquals(listOf("1.", "2.", "2.a)", "2.b)", "3.", "•", "7.", null), read.map { it.marker?.text })
        has(read[0].css, "padding-left:48px", "text-indent:-24px")
        assertEquals(24.0, read[0].marker!!.width, 0.0)
        assertEquals("", read[0].marker!!.css)
        has(read[5].marker!!.css, "font-weight:700", "color:#c00000")
        assertFalse("Symbol" in read[5].marker!!.css)
    }

    @Test fun symbolsBecomeUnicode() {
        val body = "<w:p><w:r><w:sym w:font=\"Wingdings\" w:char=\"F0FE\"/><w:sym w:font=\"Symbol\" w:char=\"F061\"/></w:r></w:p>" + paragraph("\u00A8 •", "", "<w:rFonts w:ascii=\"Wingdings\"/>")
        assertEquals(listOf("☑α", "☐ •"), DocxBuilder(body).read().paragraphs.map { it.text })
    }

    private fun table(xml: String, style: String = "") = DocxBuilder("<w:tbl>$xml</w:tbl>").part("styles", style).read().pages[0].sections[0].blocks[0] as Table

    @Test fun cellsMergeBothWays() {
        val t = table("<w:tblGrid><w:gridCol w:w=\"3000\"/><w:gridCol w:w=\"1500\"/><w:gridCol w:w=\"1500\"/></w:tblGrid>" +
            "<w:tr>${cell("a", "<w:vMerge w:val=\"restart\"/>")}${cell("b", "<w:gridSpan w:val=\"2\"/>")}</w:tr>" +
            "<w:tr>${cell("", "<w:vMerge/>")}${cell("c")}${cell("d")}</w:tr><w:tr>${cell("", "<w:vMerge w:val=\"continue\"/>")}${cell("e")}${cell("f")}</w:tr>")
        assertEquals(listOf(200.0, 100.0, 100.0), t.columns)
        assertEquals(3, t.rows[0].cells[0].rows)
        assertEquals(2, t.rows[0].cells[1].columns)
        assertEquals(listOf(2, 2, 2), t.rows.map { it.cells.size })
        has(t.css, "width:400px")
    }

    @Test fun rowsAndCellsInContentControlsAreRead() {
        val t = table("<w:sdt><w:sdtContent><w:tr>${cell("a")}<w:sdt><w:sdtContent>${cell("b")}</w:sdtContent></w:sdt></w:tr></w:sdtContent></w:sdt><w:tr><w:trPr><w:del/></w:trPr>${cell("tolta")}</w:tr>")
        assertEquals(listOf(2), t.rows.map { it.cells.size })
    }

    @Test fun cellFormatBecomesCss() {
        val css = table("<w:tblGrid><w:gridCol w:w=\"3000\"/></w:tblGrid><w:tr>" +
            cell("x", "<w:tcBorders><w:top w:val=\"single\" w:sz=\"8\" w:color=\"FF0000\"/><w:right w:val=\"nil\"/></w:tcBorders><w:shd w:val=\"clear\" w:fill=\"DDEEFF\"/><w:vAlign w:val=\"center\"/>") + "</w:tr>").rows[0].cells[0].css
        has(css, "border-top:1.33px solid #ff0000", "border-right:none", "background-color:#ddeeff", "vertical-align:middle", "padding:0px 7.2px 0px 7.2px")
    }

    @Test fun tableStyleFormatsTheFirstRow() {
        val edges = listOf("top", "left", "bottom", "right", "insideH", "insideV").joinToString("") { "<w:$it w:val=\"single\" w:sz=\"4\"/>" }
        val style = "<w:style w:type=\"table\" w:styleId=\"Griglia\"><w:tblPr><w:tblBorders>$edges</w:tblBorders></w:tblPr><w:tblStylePr w:type=\"firstRow\"><w:rPr><w:b/></w:rPr><w:tcPr><w:shd w:fill=\"CCCCCC\"/></w:tcPr></w:tblStylePr></w:style>"
        val t = table("<w:tblPr><w:tblStyle w:val=\"Griglia\"/><w:tblLook w:val=\"04A0\"/></w:tblPr><w:tblGrid><w:gridCol w:w=\"3000\"/></w:tblGrid><w:tr>${cell("titolo")}</w:tr><w:tr>${cell("dato")}</w:tr>", style)
        val (head, data) = t.rows.map { it.cells[0] }
        has(head.css, "background-color:#cccccc")
        has((head.blocks[0] as net.maxeo.casadoc.view.word.model.Paragraph).css, "font-weight:700")
        has(data.css, "border-top:1px solid #000000")
        assertFalse("background" in data.css || "font-weight" in (data.blocks[0] as net.maxeo.casadoc.view.word.model.Paragraph).css)
    }

    @Test fun absurdNumbersDoNotHurt() {
        val huge = "2000000000"
        val t = table("<w:tblGrid><w:gridCol w:w=\"3000\"/></w:tblGrid><w:tr><w:trPr><w:gridBefore w:val=\"$huge\"/></w:trPr>${cell("a", "<w:gridSpan w:val=\"$huge\"/>")}${cell("b", "<w:gridSpan w:val=\"-3\"/><w:vMerge/>")}</w:tr>")
        assertEquals(1, t.rows.size)
        val body = "<w:p><w:pPr><w:numPr><w:ilvl w:val=\"99\"/><w:numId w:val=\"1\"/></w:numPr><w:ind w:left=\"NaN\"/></w:pPr></w:p>"
        val numbering = "<w:abstractNum w:abstractNumId=\"0\"/><w:num w:numId=\"1\"><w:abstractNumId w:val=\"0\"/></w:num>"
        assertEquals(1, DocxBuilder(body, "<w:sectPr><w:pgSz w:w=\"-5\" w:h=\"$huge\"/><w:cols w:num=\"$huge\"/></w:sectPr>").part("numbering", numbering).read().paragraphs.size)
    }

    @Test fun tooManyBlocksAreCutWithAWarning() {
        val read = DocxBuilder((0 until 5).joinToString("") { paragraph("p$it") }).result(maxBlocks = 2)
        assertEquals(2, read.document.paragraphs.size)
        assertEquals(1, read.warnings.size)
    }

    // 25.000 paragrafi: se ne mostrano 20.000, con le misure di pagina che stanno in fondo al corpo
    @Test fun veryLongDocumentsKeepTheStartAndThePageSize() {
        val builder = DocxBuilder((0 until 25_000).joinToString("") { paragraph("p$it") })
        val read = builder.result()
        assertEquals(WordReader.MAX_BLOCKS, read.document.paragraphs.size)
        assertEquals(1, read.warnings.size)
        assertEquals(816.0, read.document.pages.single().width, 0.01)
        // lo stesso dalla Cassaforte, dove il documento non è un file
        OfficePackage.open(HiddenContent(builder.save())).use { pack ->
            val hidden = WordReader.read(pack, PackageImages(pack))
            assertEquals(WordReader.MAX_BLOCKS, hidden.document.paragraphs.size)
            assertEquals(1, hidden.warnings.size)
        }
    }

    // segnalibri e controlli di contenuto non sono blocchi: non devono far credere che il documento finisca prima
    @Test fun onlyBlocksCountTowardsTheCut() {
        fun wrapped(text: String) = "<w:sdt><w:sdtContent>${paragraph(text)}</w:sdtContent></w:sdt>"
        val body = (0 until 5).joinToString("") { "<w:bookmarkStart w:name=\"b$it\"/><w:bookmarkEnd/>${wrapped("p$it")}" }
        val read = DocxBuilder(body).result(maxBlocks = 3)
        assertEquals(listOf("p0", "p1", "p2"), read.document.paragraphs.map { p -> p.inlines.filterIsInstance<TextRun>().joinToString("") { it.text } })
        assertEquals(1, read.warnings.size)
        assertEquals(5, DocxBuilder(body).result(maxBlocks = 5).document.paragraphs.size)
        assertTrue(DocxBuilder(body).result(maxBlocks = 5).warnings.isEmpty())
    }

    // la sezione in cui cade il taglio tiene il suo formato, scritto nel paragrafo che la chiude molto più giù
    @Test fun theSectionAtTheCutKeepsItsPageSize() {
        val wide = "<w:sectPr><w:pgSz w:w=\"15840\" w:h=\"12240\"/></w:sectPr>"
        val body = (0 until 10).joinToString("") { paragraph("p$it") } + paragraph("fine", wide) + paragraph("dopo")
        val read = DocxBuilder(body).result(maxBlocks = 3)
        assertEquals(3, read.document.paragraphs.size)
        assertEquals(1056.0, read.document.pages[0].width, 0.01)
    }

    @Test fun otherFilesAreRefused() {
        val ole = File.createTempFile("prova", ".docx").apply { writeBytes(byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0, 0)); deleteOnExit() }
        assertTrue("password" in assertThrows(UnreadableException::class.java) { WordReader.open(ole, "a.docx") }.message!!)
        val zip = File.createTempFile("prova", ".docx").apply { deleteOnExit() }
        ZipOutputStream(zip.outputStream()).use { it.putNextEntry(ZipEntry("ciao.txt")); it.write(1) }
        assertThrows(UnreadableException::class.java) { WordReader.open(zip, "a.docx") }
    }
}
