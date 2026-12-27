package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.view.Box
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.sheet.CellKind
import net.maxeo.casadoc.view.sheet.CellName
import net.maxeo.casadoc.view.sheet.CellRange
import net.maxeo.casadoc.view.sheet.ExcelSamples
import net.maxeo.casadoc.view.sheet.SheetGeometry
import net.maxeo.casadoc.view.sheet.SheetPage
import net.maxeo.casadoc.view.sheet.Workbook
import net.maxeo.casadoc.view.sheet.format.NumberFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

class OdsReaderTest {
    private val names = listOf("office" to "office", "table" to "table", "text" to "text", "style" to "style", "datastyle" to "number", "drawing" to "draw", "xsl-fo-compatible" to "fo")
        .joinToString(" ") { (urn, prefix) -> "xmlns:$prefix=\"urn:oasis:names:tc:opendocument:xmlns:$urn:1.0\"" } +
        " xmlns:xlink=\"http://www.w3.org/1999/xlink\" xmlns:calcext=\"urn:org:documentfoundation:names:experimental:calc:xmlns:calcext:1.0\""

    private fun content(styles: String, tables: String) = "<?xml version=\"1.0\"?><office:document-content $names><office:automatic-styles>$styles</office:automatic-styles><office:body><office:spreadsheet>$tables</office:spreadsheet></office:body></office:document-content>"

    private fun file(vararg parts: Pair<String, String>) = File.createTempFile("foglio", ".ods").apply {
        deleteOnExit()
        ZipOutputStream(outputStream()).use { zip -> for ((name, text) in parts) { zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()) } }
    }

    private fun <T> read(styles: String, tables: String, maxCells: Int = 100_000, action: (Workbook) -> T): T = OdsReader.workbook(file("content.xml" to content(styles, tables)), maxCells).use(action)

    private fun rows(rows: String, styles: String = "", action: (net.maxeo.casadoc.view.sheet.Sheet) -> Unit) = read(styles, "<table:table table:name=\"A\">$rows</table:table>") { action(it.sheet(0)) }

    @Test fun readsWhatExcelWrites() = OdsReader.workbook(ExcelSamples.file("excel.ods")).use { ExcelSamples.check(it) }

    @Test fun repeatsRowsAndColumnsWithoutFillingTheMemory() = rows(
        """<table:table-column table:style-name="c" table:number-columns-repeated="16384"/>
        <table:table-row table:number-rows-repeated="3"><table:table-cell table:number-columns-repeated="2" office:value-type="float" office:value="7"/><table:table-cell table:number-columns-repeated="16382"/></table:table-row>
        <table:table-row table:number-rows-repeated="1000" table:visibility="filter"><table:table-cell table:number-columns-repeated="16384"/></table:table-row>
        <table:table-row><table:table-cell/><table:table-cell office:value-type="string"><text:p>ultima</text:p></table:table-cell></table:table-row>
        <table:table-row table:number-rows-repeated="1047572" table:style-name="r"><table:table-cell table:style-name="f" table:number-columns-repeated="16384"/></table:table-row>""",
        """<style:style style:name="c" style:family="table-column"><style:table-column-properties style:column-width="2.54cm"/></style:style>
        <style:style style:name="r" style:family="table-row"><style:table-row-properties style:row-height="0.25in"/></style:style>
        <style:style style:name="f" style:family="table-cell"><style:table-cell-properties fo:background-color="#ffff00"/></style:style>""",
    ) { sheet ->
        assertEquals(6, (1..3).sumOf { r -> (1..2).count { sheet.cell(r, it)!!.number == 7.0 } })
        assertEquals("ultima", sheet.cell(1004, 2)!!.text)
        assertEquals("#ffff00", sheet.cell(1010, 5)!!.style.fillColor)
        assertTrue(sheet.lastRow < 2000)
        val geometry = SheetGeometry(sheet)
        assertEquals(listOf(96, 24, 0, 20), listOf(geometry.columnWidth(9), geometry.rowHeight(1100), geometry.rowHeight(500), geometry.rowHeight(1004)))
    }

    @Test fun readsTextNotesAndLinks() = rows(
        """<table:tracked-changes><table:table-cell office:value-type="string"><text:p>vecchio</text:p></table:table-cell></table:tracked-changes>
        <table:shapes><draw:frame><text:p>didascalia</text:p></draw:frame></table:shapes>
        <table:table-row><table:table-cell office:value-type="string" table:number-columns-spanned="2" table:number-rows-spanned="3"><office:annotation><text:p>una</text:p><text:p>nota</text:p></office:annotation>
          <text:p>due  <text:s text:c="2"/><text:span>parole</text:span></text:p><text:p>e <text:a xlink:href="https://example.org/">qui</text:a><text:line-break/>fine</text:p><draw:frame><text:p>no</text:p></draw:frame></table:table-cell>
          <table:covered-table-cell office:value-type="string"><text:p>coperta</text:p></table:covered-table-cell>
          <table:table-cell office:value-type="string" calcext:value-type="error" table:formula="of:=NA()"><text:p>#N/D</text:p></table:table-cell>
          <table:table-cell office:value-type="boolean" office:boolean-value="true"/></table:table-row>""",
    ) { sheet ->
        assertEquals("due   parole\ne qui\nfine", sheet.cell(1, 1)!!.text)
        assertEquals("una\nnota", sheet.notes[CellName.key(1, 1)])
        assertEquals("https://example.org/", sheet.links[CellName.key(1, 1)])
        assertEquals(listOf(CellRange(1, 1, 3, 2)), sheet.merges)
        assertNull(sheet.cell(1, 2))
        assertEquals(CellKind.ERROR, sheet.cell(1, 3)!!.kind)
        assertEquals(CellKind.BOOLEAN, sheet.cell(1, 4)!!.kind)
    }

    @Test fun inheritsStyles() = OdsReader.workbook(
        file(
            "styles.xml" to """<office:document-styles $names><office:styles><style:default-style style:family="table-cell"><style:text-properties fo:font-size="10pt"/></style:default-style>
                <style:style style:name="Buono" style:family="table-cell"><style:text-properties fo:font-weight="bold" fo:color="#006600"/><style:table-cell-properties fo:border="0.06pt solid #ff0000"/></style:style></office:styles></office:document-styles>""",
            "content.xml" to content(
                """<style:style style:name="ce1" style:family="table-cell" style:parent-style-name="Buono"><style:table-cell-properties fo:border-left="none" style:text-align-source="fix" style:vertical-align="middle"/><style:paragraph-properties fo:text-align="end"/></style:style>""",
                """<table:table table:name="A"><table:table-column table:number-columns-repeated="2"/><table:table-column table:default-cell-style-name="ce1"/><table:table-row><table:table-cell table:number-columns-repeated="2"/><table:table-cell office:value-type="float" office:value="1"/></table:table-row></table:table>""",
            ),
        ),
    ).use { book ->
        val style = book.sheet(0).cell(1, 3)!!.style
        assertTrue(style.bold)
        assertEquals(listOf("#006600", null, "1px solid #ff0000", "right", "middle"), listOf(style.fontColor, style.borderLeft, style.borderTop, style.horizontalAlign, style.verticalAlign))
        assertEquals(10.0, style.fontSize!!, 0.0)
    }

    @Test fun translatesFormats() {
        val number = """<number:number number:decimal-places="2" number:min-decimal-places="2" number:min-integer-digits="1" number:grouping="true"/>"""
        val formats = listOf(
            "<number:number-style style:name=\"P0\">$number<number:text> </number:text><number:currency-symbol>€</number:currency-symbol></number:number-style>" to null,
            "<number:currency-style style:name=\"N1\"><style:text-properties fo:color=\"#ff0000\"/><number:text>-</number:text>$number<number:text> €</number:text><style:map style:condition=\"value()&gt;=0\" style:apply-style-name=\"P0\"/></number:currency-style>" to
                listOf(-1234.5 to "-1.234,50 €", 1234.5 to "1.234,50 €"),
            "<number:percentage-style style:name=\"N2\"><number:number number:decimal-places=\"1\" number:min-integer-digits=\"1\"/><number:text>%</number:text></number:percentage-style>" to listOf(0.125 to "12,5%"),
            "<number:date-style style:name=\"N3\"><number:day-of-week number:style=\"long\"/><number:text> </number:text><number:day/><number:text> </number:text><number:month number:style=\"long\" number:textual=\"true\"/><number:text> </number:text><number:year number:style=\"long\"/></number:date-style>" to
                listOf(45000.0 to "mercoledì 15 marzo 2023"),
            "<number:time-style style:name=\"N4\" number:truncate-on-overflow=\"false\"><number:hours/><number:text>:</number:text><number:minutes number:style=\"long\"/></number:time-style>" to listOf(1.5 to "36:00"),
            "<number:date-style style:name=\"N5\"><number:day number:style=\"long\"/><number:text>/</number:text><number:month number:style=\"long\"/><number:text>/</number:text><number:year/></number:date-style>" to listOf(45000.0 to "15/03/23"),
            "<number:number-style style:name=\"N6\"><number:number number:decimal-places=\"3\" number:min-decimal-places=\"0\" number:min-integer-digits=\"4\"/></number:number-style>" to listOf(7.5 to "0007,5"),
            "<number:number-style style:name=\"N7\"><number:number number:min-integer-digits=\"1\"/></number:number-style>" to listOf(7.125 to "7,125"),
        )
        val styles = formats.joinToString("") { it.first } + (1..7).joinToString("") { "<style:style style:name=\"c$it\" style:family=\"table-cell\" style:data-style-name=\"N$it\"/>" }
        rows("<table:table-row>" + (1..7).joinToString("") { "<table:table-cell table:style-name=\"c$it\" office:value-type=\"float\" office:value=\"1\"/>" } + "</table:table-row>", styles) { sheet ->
            for (i in 1..7) for ((value, text) in formats[i].second!!) assertEquals(text, NumberFormat.format(value, sheet.cell(1, i)!!.style.numberFormat).text)
            assertEquals("#FF0000", NumberFormat.format(-1.0, sheet.cell(1, 1)!!.style.numberFormat).color)
        }
    }

    @Test fun readsDatesAndDurations() {
        assertEquals(45000.0, OdsContent.date("2023-03-15")!!, 0.0)
        assertEquals(45000.75, OdsContent.date("2023-03-15T18:00:00")!!, 1e-9)
        assertEquals(1.0, OdsContent.date("1900-01-01")!!, 0.0)
        assertEquals(61.0, OdsContent.date("1900-03-01")!!, 0.0)
        assertEquals(1.5, OdsContent.duration("PT36H00M00S")!!, 1e-9)
        assertEquals(-0.5, OdsContent.duration("-PT12H")!!, 1e-9)
        assertNull(OdsContent.date("ieri"))
        assertNull(OdsContent.duration("12"))
        // senza un formato suo, una data si mostra comunque come data
        rows("<table:table-row><table:table-cell office:value-type=\"date\" office:date-value=\"2023-03-15\"/></table:table-row>") { s -> assertEquals("15/03/2023", s.cell(1, 1)!!.let { NumberFormat.format(it.number, it.style.numberFormat).text }) }
    }

    @Test fun skipsHiddenSheetsAndStopsAtTheLimit() {
        val rows = "<table:table-row table:number-rows-repeated=\"1000000\"><table:table-cell table:number-columns-repeated=\"3\" office:value-type=\"float\" office:value=\"1\"/></table:table-row>"
        read(
            "<style:style style:name=\"no\" style:family=\"table\"><style:table-properties table:display=\"false\"/></style:style>",
            "<table:table table:name=\"Via\" table:style-name=\"no\">$rows</table:table><table:table table:name=\"Uno\">$rows</table:table><table:table table:name=\"Due\"><table:table-row><table:table-cell office:value-type=\"string\"><text:p>b</text:p></table:table-cell></table:table-row></table:table>",
            maxCells = 1000,
        ) { book ->
            assertEquals(listOf("Uno", "Due"), book.names)
            assertEquals(listOf("Il foglio «Uno» è molto grande: ci sono solo le prime 1.000 celle.", "Un foglio nascosto non è mostrato."), book.warnings)
            repeat(2) { assertTrue(book.sheet(0).let { it.truncated && it.cellCount == 1000 }) }
            assertEquals("b", book.sheet(1).cell(1, 1)!!.text)
        }
    }

    @Test fun readsFlatFiles() {
        val flat = File.createTempFile("piatto", ".fods").apply { deleteOnExit(); writeText(content("", "<table:table table:name=\"A\"><table:table-row><table:table-cell office:value-type=\"float\" office:value=\"3\"/></table:table-row></table:table>")) }
        SheetPage(OdsReader.workbook(flat)).use { page ->
            page.select(0)
            assertTrue(page.window(Box(0.0, 0.0, 400.0, 400.0), "")!!.html.contains(">3</td>"))
        }
    }

    @Test fun refusesEncryptedAndDamagedFiles() {
        val locked = file("META-INF/manifest.xml" to "<m><file-entry><encryption-data/></file-entry></m>", "content.xml" to "xx")
        assertTrue(assertThrows(UnreadableException::class.java) { OdsReader.workbook(locked) }.message!!.contains("password"))
        for (bad in listOf(file("content.xml" to "<a><b>"), file("content.xml" to "<a/>"), file("altro" to ""))) assertThrows(UnreadableException::class.java) { OdsReader.workbook(bad) }
    }

    @Test(timeout = 60_000) fun neverFailsOnDamagedContent() {
        val good = content(
            "<number:date-style style:name=\"N1\"><number:day/></number:date-style><style:style style:name=\"a\" style:family=\"table-cell\" style:parent-style-name=\"a\" style:data-style-name=\"N1\"/>",
            "<table:table table:name=\"A\"><table:table-column table:number-columns-repeated=\"3\"/><table:table-row table:number-rows-repeated=\"9\"><table:table-cell table:style-name=\"a\" table:number-columns-spanned=\"2\" office:value-type=\"date\" office:date-value=\"2023-01-01\"/><table:table-cell office:value-type=\"float\" office:value=\"12\"><text:p>1</text:p></table:table-cell></table:table-row></table:table>",
        )
        val random = Random(5)
        repeat(300) {
            // si cambiano numeri e lettere dentro le virgolette, così l'XML resta quasi sempre giusto
            val bad = StringBuilder(good)
            repeat(random.nextInt(1, 8)) { random.nextInt(good.indexOf("<office:automatic"), good.length).let { if (bad[it].isLetterOrDigit()) bad[it] = "0129-xZ".random(random) } }
            val flat = File.createTempFile("piatto", ".fods").apply { writeText(bad.toString()) }
            try {
                OdsReader.workbook(flat, 1000).use { it.sheet(0) }
            } catch (_: UnreadableException) {
            } finally {
                flat.delete()
            }
        }
    }

    /** Una riga di tante celle vuote, ripetuta fino in fondo: contano solo quelle con qualcosa dentro. */
    @Test(timeout = 10_000) fun emptyCellsCostNothing() = read("", """<table:table table:name="A"><table:table-row table:number-rows-repeated="1048576"><table:table-cell office:value-type="float" office:value="7"/>${"<table:table-cell/>".repeat(16_000)}</table:table-row></table:table>""", 1_000_000) {
        assertEquals(7.0, it.sheet(0).cell(900_000, 1)!!.number, 0.0)
    }

    @Test(timeout = 10_000) fun mergedCellsHaveALimit() = read("", """<table:table table:name="A"><table:table-row table:number-rows-repeated="1048576">${"<table:table-cell table:number-columns-spanned=\"2\"/>".repeat(500)}</table:table-row></table:table>""", 100_000) {
        assertTrue(it.sheet(0).merges.size <= 100_000)
    }
}
