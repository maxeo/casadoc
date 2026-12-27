package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.word.PageText
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Base64
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OdtReaderTest {
    private val spaces = listOf("office", "style", "text", "table", "draw", "fo", "svg", "xlink", "manifest").joinToString(" ") { "xmlns:$it=\"$it\"" }

    private val common = """<office:styles>
<style:default-style style:family="paragraph"><style:paragraph-properties style:tab-stop-distance="1cm"/><style:text-properties style:font-name="F" fo:font-size="12pt"/></style:default-style>
<style:style style:name="Base" style:family="paragraph"><style:paragraph-properties fo:margin-left="1in" fo:text-align="end"/><style:text-properties fo:font-weight="bold" fo:color="#112233"/></style:style>
<style:style style:name="Figlio" style:family="paragraph" style:parent-style-name="Base"><style:paragraph-properties fo:text-align="center"/></style:style>
<text:notes-configuration text:note-class="footnote" style:num-format="1"/><text:notes-configuration text:note-class="endnote" style:num-format="i"/>
</office:styles>
<office:automatic-styles>
<style:page-layout style:name="L1"><style:page-layout-properties fo:page-width="21cm" fo:page-height="29.7cm" fo:margin-top="2cm" fo:margin-bottom="2cm" fo:margin-left="2cm" fo:margin-right="2cm"/><style:header-style/><style:footer-style/></style:page-layout>
<style:page-layout style:name="L2"><style:page-layout-properties fo:page-width="29.7cm" fo:page-height="21cm" fo:margin="1cm"/></style:page-layout>
</office:automatic-styles>
<office:master-styles>
<style:master-page style:name="Standard" style:page-layout-name="L1"><style:header><text:p>In alto</text:p></style:header><style:footer><text:p>Pagina <text:page-number>9</text:page-number></text:p></style:footer></style:master-page>
<style:master-page style:name="Largo" style:page-layout-name="L2"/>
</office:master-styles>"""

    private fun flat(text: String, automatic: String = "") = "<?xml version=\"1.0\"?><office:document $spaces office:mimetype=\"application/vnd.oasis.opendocument.text\">" +
        common.replace("</office:automatic-styles>", "$automatic</office:automatic-styles>") + "<office:body><office:text>$text</office:text></office:body></office:document>"

    private fun zip(vararg files: Pair<String, ByteArray>) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> for ((name, bytes) in files) z.run { putNextEntry(ZipEntry(name)); write(bytes) } }
    }.toByteArray()

    private fun packed(text: String, automatic: String = "", vararg more: Pair<String, ByteArray>) = zip(
        "mimetype" to "application/vnd.oasis.opendocument.text".toByteArray(),
        "styles.xml" to "<office:document-styles $spaces>$common</office:document-styles>".toByteArray(),
        "content.xml" to "<office:document-content $spaces><office:automatic-styles>$automatic</office:automatic-styles><office:body><office:text>$text</office:text></office:body></office:document-content>".toByteArray(),
        *more,
    )

    private fun open(bytes: ByteArray) = OdtReader.open(PageText.file(".odt", bytes), "prova.odt")

    private fun read(text: String, automatic: String = "") = PageText.of(open(packed(text, automatic)))

    /** Word mette nel file un riempimento predefinito per le forme, e in ogni casella «trasparente». */
    @Test fun aTransparentBoxHidesTheDefaultFill() {
        val box = "<text:p><draw:frame draw:style-name=\"G\" text:anchor-type=\"paragraph\" svg:width=\"2in\" svg:height=\"1in\"><draw:text-box><text:p>Dentro</text:p></draw:text-box></draw:frame></text:p>"
        fun html(own: String) = read(box, "<style:default-style style:family=\"graphic\"><style:graphic-properties draw:fill=\"solid\" draw:fill-color=\"#156082\"/></style:default-style>" +
            "<style:style style:name=\"G\" style:family=\"graphic\"><style:graphic-properties $own/></style:style>").html
        assertTrue("#156082" in html(""))
        assertTrue("#156082" !in html("fo:background-color=\"transparent\""))
    }

    @Test fun stylesAreInherited() {
        val page = read(
            "<text:p text:style-name=\"P1\">uno <text:span text:style-name=\"T1\">due</text:span><text:s text:c=\"2\"/>tre<text:tab/>q<text:line-break/>c</text:p>",
            "<style:style style:name=\"P1\" style:family=\"paragraph\" style:parent-style-name=\"Figlio\"><style:paragraph-properties fo:margin-top=\"12pt\"/></style:style>" +
                "<style:style style:name=\"T1\" style:family=\"text\"><style:text-properties fo:font-style=\"italic\" fo:font-size=\"50%\"/></style:style>"
        )
        assertEquals(listOf("uno due\u00A0 tre→q↵c").map { it.replace('\u00A0', ' ') }, page.paragraphs.filter { "uno" in it }.map { it.replace('\u00A0', ' ') })
        val css = page.paragraphCss("uno")
        assertTrue(css, listOf("text-align:center", "96px", "16px", "font-weight:700", "color:#112233", "font-size:12pt").all { it in css })
        assertTrue(page.runCss("due"), "font-style:italic" in page.runCss("due") && "font-size:6pt" in page.runCss("due"))
    }

    @Test fun pagesHeadersAndNotes() {
        val note = { kind: String, body: String -> "<text:note text:note-class=\"$kind\"><text:note-citation>1</text:note-citation><text:note-body><text:p>$body</text:p></text:note-body></text:note>" }
        val page = read(
            "<text:h text:outline-level=\"2\">Titolo</text:h><text:p>Testo${note("footnote", "sotto")}${note("endnote", "in fondo")}</text:p><text:p text:style-name=\"P2\">Largo</text:p>",
            "<style:style style:name=\"P2\" style:family=\"paragraph\" style:master-page-name=\"Largo\"/>"
        )
        assertTrue(page.html, "width:793.7px;min-height:1122.52px" in page.html && "width:1122.52px;min-height:793.7px" in page.html && "aria-level=\"2\"" in page.html)
        assertEquals(listOf("In alto", "Titolo"), page.paragraphs.take(2))
        assertTrue(page.paragraphs.toString(), "Pagina 1" in page.paragraphs && "Pagina 9" !in page.paragraphs)
        assertTrue(page.paragraphs.toString(), page.paragraphs.indexOfFirst { it.endsWith("sotto") } < page.paragraphs.indexOf("Largo"))
        assertTrue(page.paragraphs.toString(), page.paragraphs.last() == "i in fondo")
    }

    @Test fun listsContinueAndNest() {
        val styles = "<text:list-style style:name=\"L\"><text:list-level-style-number text:level=\"1\" style:num-suffix=\".\" style:num-format=\"1\" text:start-value=\"4\"/><text:list-level-style-bullet text:level=\"2\" text:bullet-char=\"–\"/></text:list-style>"
        val page = read(
            "<text:list text:style-name=\"L\"><text:list-item><text:p>uno</text:p><text:p>ancora</text:p><text:list><text:list-item><text:p>dentro</text:p></text:list-item></text:list></text:list-item></text:list>" +
                "<text:p>pausa</text:p><text:list text:style-name=\"L\" text:continue-numbering=\"true\"><text:list-item><text:p>due</text:p></text:list-item></text:list>", styles
        )
        assertEquals(listOf("4.uno", "ancora", "–dentro", "pausa", "5.due"), page.paragraphs.filter { it != "In alto" && !it.startsWith("Pagina") })
    }

    @Test fun tablesWithMergedCells() {
        val page = read(
            "<table:table table:style-name=\"T\"><table:table-column table:number-columns-repeated=\"2\" table:style-name=\"C\"/><table:table-column/><table:table-header-rows><table:table-row><table:table-cell table:style-name=\"X\" table:number-columns-spanned=\"2\"><text:p>a</text:p></table:table-cell><table:covered-table-cell/><table:table-cell table:number-rows-spanned=\"2\"><text:p>b</text:p></table:table-cell></table:table-row></table:table-header-rows>" +
                "<table:table-row><table:table-cell><text:p>c</text:p></table:table-cell><table:table-cell><text:p>d</text:p></table:table-cell><table:covered-table-cell/></table:table-row></table:table>",
            "<style:style style:name=\"C\" style:family=\"table-column\"><style:table-column-properties style:column-width=\"1in\"/></style:style><style:style style:name=\"X\" style:family=\"table-cell\"><style:table-cell-properties fo:background-color=\"#ffee00\" fo:border=\"1pt solid #ff0000\"/></style:style>"
        )
        assertEquals(listOf("2×1 a", "1×2 b", "1×1 c", "1×1 d"), page.cells)
        assertTrue(page.html, "background-color:#ffee00" in page.html && "solid #ff0000" in page.html && "width:96px" in page.html)
    }

    @Test fun imagesFramesAndLinks() {
        val png = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10, 1)
        val body = "<text:p><draw:frame text:anchor-type=\"as-char\" svg:width=\"1in\" svg:height=\"0.5in\"><draw:image xlink:href=\"Pictures/a%20b.png\"/><svg:title>Un fiore</svg:title></draw:frame>" +
            "<draw:frame text:anchor-type=\"paragraph\" svg:width=\"2in\" svg:height=\"1in\"><draw:text-box><text:p>Dentro</text:p></draw:text-box></draw:frame>" +
            "<text:a xlink:href=\"https://example.org/\">sito</text:a><text:a xlink:href=\"#qui\">sotto</text:a><text:a xlink:href=\"javascript:x\">no</text:a></text:p><text:p><text:bookmark-start text:name=\"qui\"/>arrivo</text:p>"
        open(packed(body, "", "Pictures/a b.png" to png)).use { source ->
            val html = source.html(0)
            val name = Regex("<img[^>]*width:96px[^>]*src=\"res/([^\"]*)\"").find(html)?.groupValues?.get(1) ?: throw AssertionError(html)
            assertArrayEquals(png, source.resource("Pictures/a b.png")!!.bytes)
            assertEquals("Pictures/a%20b.png", name)
            assertTrue(html, "sky-docx-box" in html && "Dentro" in html && "href=\"https://example.org/\"" in html && "href=\"#s-qui\"" in html && "id=\"s-qui\"" in html && "javascript" !in html)
        }
    }

    @Test fun trackedChangesAreAccepted() {
        val page = read("<text:tracked-changes><text:changed-region text:id=\"c\"><text:deletion><text:p>tolto</text:p></text:deletion></text:changed-region></text:tracked-changes><text:p>resta<text:change text:change-id=\"c\"/><office:annotation><text:p>commento</text:p></office:annotation></text:p>")
        assertTrue("tolto" !in page.html && "commento" !in page.html)
        assertTrue("resta" in page.paragraphs)
    }

    @Test fun columnsAndIndex() {
        val page = read(
            "<text:section text:style-name=\"S\" text:name=\"s\"><text:p>colonne</text:p></text:section><text:table-of-content><text:table-of-content-source><text:index-title-template>modello</text:index-title-template></text:table-of-content-source><text:index-body><text:index-title><text:p>Indice</text:p></text:index-title><text:p>Voce<text:tab/>3</text:p></text:index-body></text:table-of-content>",
            "<style:style style:name=\"S\" style:family=\"section\"><style:section-properties><style:columns fo:column-count=\"3\" fo:column-gap=\"0.5in\"/></style:section-properties></style:style>"
        )
        assertTrue(page.html, "column-count:3;column-gap:48px" in page.html && "modello" !in page.html)
        assertTrue(page.paragraphs.containsAll(listOf("colonne", "Indice", "Voce→3")))
    }

    @Test fun flatFiles() {
        val png = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10, 1)
        open(flat("<text:p>piatto<draw:frame svg:width=\"1in\" svg:height=\"1in\"><draw:image><office:binary-data>${Base64.getEncoder().encodeToString(png)}</office:binary-data></draw:image></draw:frame></text:p>").toByteArray()).use {
            val html = it.html(0)
            assertTrue(html, "piatto" in html && "In alto" in html)
            assertArrayEquals(png, it.resource(Regex("src=\"res/([^\"]*)\"").find(html)!!.groupValues[1])!!.bytes)
        }
    }

    @Test fun wordSample() {
        val page = PageText.of(open(PageText.resource("sample.odt")))
        assertEquals(listOf("Intestazione di prova", "Il giardino di prova", "Primo capitolo"), page.paragraphs.take(3))
        assertTrue(page.paragraphs.toString(), listOf("primo punto", "due dentro", "tre").all { text -> page.paragraphs.any { it.endsWith(text) && it != text } })
        assertTrue(page.cells.toString(), page.cells.containsAll(listOf("2×1 r2 c2r2 c3", "1×1 r1 c1")) && page.cells.any { it.startsWith("1×2 r3 c1") })
        assertTrue(page.html, "column-count:2" in page.html && "Dentro la casella" in page.html)
    }

    @Test fun unreadableFiles() {
        fun message(bytes: ByteArray): String = try {
            open(bytes).close()
            throw AssertionError("doveva fermarsi")
        } catch (e: UnreadableException) {
            e.message!!
        }
        val encrypted = zip("content.xml" to ByteArray(50) { 7 }, "META-INF/manifest.xml" to "<manifest:manifest $spaces><manifest:file-entry manifest:full-path=\"content.xml\"><manifest:encryption-data/></manifest:file-entry></manifest:manifest>".toByteArray())
        assertEquals("Il file è protetto da una password.", message(encrypted))
        message(zip("altro.xml" to ByteArray(3)))
        message("<a>".toByteArray())
        message(ByteArray(0))
        message(ByteArray(300) { 9 })
    }

    @Test(timeout = 60_000) fun hostileFiles() {
        // stili in cerchio, celle ripetute all'infinito, cornici una dentro l'altra
        read("<text:p text:style-name=\"A\">x</text:p>", "<style:style style:name=\"A\" style:family=\"paragraph\" style:parent-style-name=\"B\"/><style:style style:name=\"B\" style:family=\"paragraph\" style:parent-style-name=\"A\"/>")
        read("<table:table><table:table-column table:number-columns-repeated=\"2000000000\"/><table:table-row table:number-rows-repeated=\"2000000000\"><table:table-cell table:number-columns-repeated=\"2000000000\" table:number-columns-spanned=\"-4\" table:number-rows-spanned=\"2000000000\"><text:p>x</text:p></table:table-cell></table:table-row></table:table>")
        read("<text:p><text:s text:c=\"2000000000\"/></text:p>")
        read("<text:p>" + "<draw:frame><draw:text-box><text:p>".repeat(30) + "x" + "</text:p></draw:text-box></draw:frame>".repeat(30) + "</text:p>")
        read("<text:list>".let { "<text:list><text:list-item>".repeat(40) + "<text:p>x</text:p>" + "</text:list-item></text:list>".repeat(40) })
        val sample = PageText.resource("sample.odt")
        val random = Random(3)
        repeat(150) {
            val bytes = sample.clone().also { b -> repeat(4) { b[random.nextInt(b.size)] = random.nextInt().toByte() } }
            try {
                open(bytes).use { it.html(0) }
            } catch (_: UnreadableException) {
            } catch (_: IOException) {
                // uno zip rovinato: il messaggio lo dà PageServer
            }
        }
    }
}
