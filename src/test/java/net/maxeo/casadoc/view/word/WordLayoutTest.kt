package net.maxeo.casadoc.view.word

import net.maxeo.casadoc.view.word.DocxBuilder.Companion.field
import net.maxeo.casadoc.view.word.DocxBuilder.Companion.paragraph
import net.maxeo.casadoc.view.word.DocxBuilder.Companion.section
import net.maxeo.casadoc.view.word.model.Break
import net.maxeo.casadoc.view.word.model.PageNumber
import net.maxeo.casadoc.view.word.model.Paragraph
import net.maxeo.casadoc.view.word.model.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pagine, sezioni, intestazioni, note, tabulazioni, collegamenti. */
class WordLayoutTest {
    @Test fun pageComesFromTheSection() {
        val d = DocxBuilder(paragraph("x")).read()
        val p = d.pages.single()
        assertEquals(listOf(816.0, 816.0, 1056.0, 96.0, 96.0), listOf(d.width, p.width, p.height, p.marginTop, p.marginLeft))
    }

    @Test fun aSectionOnANewPageIsAPage() {
        val first = "<w:p><w:pPr><w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:left=\"1134\"/></w:sectPr></w:pPr></w:p>"
        val d = DocxBuilder(first + paragraph("x"), "<w:sectPr><w:pgSz w:w=\"16838\" w:h=\"11906\"/></w:sectPr>").read()
        assertEquals(2, d.pages.size)
        assertEquals(75.6, d.pages[0].marginLeft, 0.01)
        assertEquals(1122.53, d.width, 0.01)
        assertEquals("2", d.pages[1].number)
        // il paragrafo vuoto che porta solo la fine della sezione non si vede
        assertTrue(d.pages[0].sections.single().blocks.isEmpty())
    }

    @Test fun continuousColumnsStayOnThePage() {
        val body = paragraph("prima") + section() + paragraph("uno") + "<w:p><w:r><w:br w:type=\"column\"/><w:t>due</w:t></w:r></w:p>" +
            section("<w:type w:val=\"continuous\"/><w:cols w:num=\"2\" w:space=\"708\" w:sep=\"1\"/>") + paragraph("dopo")
        val sections = DocxBuilder(body, "<w:sectPr><w:type w:val=\"continuous\"/><w:pgSz w:w=\"12240\" w:h=\"15840\"/></w:sectPr>").read().pages.single().sections
        assertEquals(listOf(1, 2, 1), sections.map { it.columns })
        assertEquals(listOf(1, 2, 1), sections.map { it.blocks.size })
        assertEquals(47.2, sections[1].columnGap, 0.01)
        assertTrue(sections[1].columnLine)
        assertEquals(Break.Kind.COLUMN, ((sections[1].blocks[1] as Paragraph).inlines[0] as Break).kind)
    }

    @Test fun headersAreInheritedAndNumbered() {
        val references = "<w:headerReference w:type=\"default\" r:id=\"h1\"/><w:headerReference w:type=\"first\" r:id=\"h2\"/><w:footerReference w:type=\"default\" r:id=\"f1\"/>"
        val d = DocxBuilder(paragraph("uno") + section("$references<w:titlePg/>") + paragraph("due"), "<w:sectPr><w:pgSz w:w=\"12240\" w:h=\"15840\"/><w:pgNumType w:fmt=\"upperRoman\"/></w:sectPr>")
            .part("header", paragraph("Intestazione"), "h1", "h1.xml").part("header", paragraph("Prima pagina"), "h2", "h2.xml").part("footer", "<w:p>${field("PAGE", "7")}</w:p>", "f1").read()
        val (first, second) = d.pages
        assertEquals("Prima pagina", (first.header[0] as Paragraph).text)
        assertEquals("Intestazione", (second.header[0] as Paragraph).text)
        assertTrue(first.footer.isEmpty())
        assertEquals(listOf("1", "II"), listOf(first.number, second.number))
        assertTrue((second.footer[0] as Paragraph).inlines.single() is PageNumber)
    }

    @Test fun simplePageFieldKeepsItsFormat() {
        val p = DocxBuilder("<w:p><w:fldSimple w:instr=\" PAGE \\* MERGEFORMAT \"><w:r><w:rPr><w:b/></w:rPr><w:t>3</w:t></w:r></w:fldSimple></w:p>").read().paragraphs[0]
        assertTrue("font-weight:700" in p.only<PageNumber>().css)
    }

    @Test fun framesLeaveTheText() {
        val body = paragraph("1", "<w:framePr w:wrap=\"around\" w:hAnchor=\"margin\" w:xAlign=\"center\" w:y=\"1\"/>") + paragraph("L", "<w:framePr w:dropCap=\"drop\" w:lines=\"3\"/>") + paragraph("orem")
        val css = DocxBuilder(body).read().paragraphs.map { it.css }
        assertTrue("position:absolute;left:0;right:0;text-align:center" in css[0])
        assertTrue("float:left" in css[1])
        assertFalse("position" in css[2])
    }

    @Test fun tabsAddUpAndClear() {
        val styles = "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"N\"><w:pPr><w:tabs><w:tab w:val=\"left\" w:pos=\"2000\"/><w:tab w:val=\"left\" w:leader=\"dot\" w:pos=\"4000\"/></w:tabs></w:pPr></w:style>"
        val d = DocxBuilder(paragraph("x", "<w:tabs><w:tab w:val=\"clear\" w:pos=\"2000\"/><w:tab w:val=\"right\" w:leader=\"underscore\" w:pos=\"8400\"/></w:tabs>")).part("styles", styles).part("settings", "<w:defaultTabStop w:val=\"720\"/>")
        assertEquals(48.0, d.read().defaultTab, 0.0)
        assertEquals(listOf(Tab(4000 / 15.0, "left", "dot"), Tab(560.0, "right", "underscore")), d.read().paragraphs[0].tabs)
        assertTrue("data-tabs=\"266.67:left:dot;560:right:underscore\"" in d.html())
    }

    @Test fun hangingIndentIsATab() = assertEquals(listOf(72.0), DocxBuilder(paragraph("x", "<w:ind w:left=\"1080\" w:hanging=\"1080\"/>")).read().paragraphs[0].tabs.map { it.position })

    @Test fun notesGoWhereTheyBelong() {
        fun reference(kind: String) = "<w:r><w:rPr><w:vertAlign w:val=\"superscript\"/></w:rPr><w:${kind}Reference w:id=\"1\"/></w:r>"
        // la nota richiama sé stessa: non si deve girare in tondo
        val foot = "<w:footnote w:id=\"-1\"><w:p/></w:footnote><w:footnote w:id=\"1\"><w:p><w:r><w:footnoteRef/><w:t xml:space=\"preserve\"> Nota.</w:t></w:r></w:p><w:p>${reference("footnote")}</w:p></w:footnote>"
        val end = "<w:endnote w:id=\"1\"><w:p><w:r><w:endnoteRef/><w:t xml:space=\"preserve\"> Fine.</w:t></w:r></w:p></w:endnote>"
        val d = DocxBuilder("<w:p><w:r><w:t>Testo</w:t></w:r>${reference("footnote")}${reference("endnote")}</w:p>").part("footnotes", foot).part("endnotes", end).read()
        assertEquals("Testo1i", d.paragraphs[0].text)
        assertTrue("vertical-align:super" in d.paragraphs[0].runs[1].css)
        assertEquals("1 Nota.", (d.pages[0].footnotes.single().blocks[0] as Paragraph).text)
        assertEquals("i Fine.", (d.endnotes.single().blocks[0] as Paragraph).text)
    }

    @Test fun onlySafeLinksAreFollowed() {
        val links = listOf("https://example.com/?a=1&amp;b=2", "javascript:alert(1)", "mailto:a@b.it", "file:///c:/x")
        val body = links.indices.joinToString("", "<w:p>", "</w:p>") { "<w:hyperlink r:id=\"l$it\"><w:r><w:t>x$it</w:t></w:r></w:hyperlink>" }
        val html = links.foldIndexed(DocxBuilder(body)) { i, b, a -> b.link("l$i", a) }.html()
        assertEquals(listOf("https://example.com/?a=1&amp;b=2", "mailto:a@b.it"), Regex("href=\"([^\"]*)\"").findAll(html).map { it.groupValues[1] }.toList())
        assertFalse("javascript" in html || "file:" in html)
    }

    @Test fun indexAndBookmarksAreLinked() {
        val body = "<w:p><w:hyperlink w:anchor=\"_Toc1\"><w:r><w:t>Capitolo</w:t></w:r></w:hyperlink></w:p><w:p>${field("PAGEREF _Toc1 \\h", "3")}</w:p><w:p>${field("HYPERLINK \\l &quot;_Toc1&quot; \\o &quot;vai&quot;", "qui")}</w:p>" +
            "<w:p>${field("HYPERLINK &quot;https://example.com&quot;", "fuori")}</w:p><w:bookmarkStart w:id=\"0\" w:name=\"_TOC1\"/>" + paragraph("Capitolo", "<w:outlineLvl w:val=\"0\"/>")
        val html = DocxBuilder(body).html()
        assertEquals(3, Regex("href=\"#s-_toc1\"").findAll(html).count())
        assertTrue("<span id=\"s-_toc1\">" in html)
        assertTrue("href=\"https://example.com\"" in html)
        assertTrue(Regex("id=\"t1\" role=\"heading\" aria-level=\"1\"").containsMatchIn(html))
    }

    @Test fun pagesAreDrawnWithHeaderFooterAndNotes() {
        val references = "<w:headerReference w:type=\"default\" r:id=\"h\"/><w:footerReference w:type=\"default\" r:id=\"f\"/>"
        val html = DocxBuilder("<w:p><w:r><w:t>&lt;b&gt;uno</w:t><w:footnoteReference w:id=\"1\"/></w:r></w:p>" + section(references) + paragraph("due"))
            .part("header", paragraph("Intestazione"), "h").part("footer", "<w:p><w:r><w:t xml:space=\"preserve\">Pagina </w:t></w:r>${field("PAGE", "7")}</w:p>", "f")
            .part("footnotes", "<w:footnote w:id=\"1\">${paragraph("Nota.")}</w:footnote>").html()
        assertTrue(Regex("Pagina </span><span[^>]*>1</span>").containsMatchIn(html))
        assertTrue(Regex("Pagina </span><span[^>]*>2</span>").containsMatchIn(html))
        assertFalse(">7<" in html || "<b>" in html)
        assertEquals(2, html.split("Intestazione").size - 1)
        assertTrue("sky-docx-notes" in html)
    }
}
