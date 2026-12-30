package net.maxeo.casadoc.view.excel

import net.maxeo.casadoc.view.SheetSource
import net.maxeo.casadoc.view.sheet.CsvSheet
import net.maxeo.casadoc.view.sheet.SheetPage
import net.maxeo.casadoc.view.sheet.Workbook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** La ricerca in tutte le parti deve dare, parte per parte, gli stessi numeri di quella fatta aprendola. */
class SheetSearchTest {
    private fun SheetSource.everywhere(query: String): Map<Int, Int> {
        val until = System.nanoTime() + 60_000_000_000
        var state = elsewhere(query)
        while (!state.done) {
            assertTrue("la ricerca non finisce", System.nanoTime() < until)
            Thread.sleep(2)
            state = elsewhere(query)
        }
        assertFalse(state.failed)
        return state.found.toMap()
    }

    private fun sameAsOpening(book: Workbook, vararg queries: String) = SheetPage(book).use { page ->
        assertTrue("non è diviso", book.names.size > 1 && book.finder != null)
        for (query in queries) {
            val found = page.everywhere(query)
            val opened = book.names.indices.associateWith { page.select(it); page.find(query) }.filterValues { it > 0 }
            assertEquals(query, opened, found)
        }
    }

    private fun csv(text: String) = File.createTempFile("cerca", ".csv").apply { deleteOnExit(); writeText(text) }

    private fun table(header: Boolean) = buildString {
        if (header) append("Numero;Voce;Importo;Data\n")
        for (r in 1..200) {
            val name = listOf("zafferano", "Città alta", "\"due\nrighe; una cella\"", "aaaa", "1 000", "1\u00A0000", "ZAFFERANO e zafferano", "")[r % 8]
            append("$r;$name;${r * 25},50;2026-01-${1 + r % 28}\n")
        }
        append("0;ultimo;0;2026-01-01")
    }

    @Test fun csvPartsCountAsWhenOpened() {
        for (header in listOf(true, false)) {
            val book = CsvSheet.workbook(csv(table(header)), "a.csv", 100)
            sameAsOpening(book, "zafferano", "Voce", "a", "aa", "città", "CITTÀ", "1 000", "50", "righe; una", "ultimo", "manca")
        }
    }

    private val styles = """<numFmts><numFmt numFmtId="164" formatCode="&quot;€ &quot;#,##0.00"/><numFmt numFmtId="165" formatCode="&quot;voce &quot;@"/></numFmts>
        <cellXfs><xf/><xf numFmtId="14"/><xf numFmtId="4"/><xf numFmtId="164"/><xf numFmtId="165"/></cellXfs>"""

    private fun row(r: Int): String {
        val hidden = if (r % 40 == 7) " hidden=\"1\"" else ""
        val text = if (r == 1) "<c r=\"A1\" t=\"s\"><v>0</v></c>" else "<c r=\"A$r\" t=\"s\"><v>${1 + r % 3}</v></c>"
        return "<row r=\"$r\"$hidden>$text<c r=\"B$r\" s=\"2\"><v>${r * 12.5}</v></c><c r=\"C$r\" s=\"1\"><v>${46000 + r}</v></c>" +
            "<c r=\"D$r\" s=\"3\"><v>$r</v></c><c r=\"E$r\" t=\"inlineStr\"><is><t>città _x000A_alfa</t></is></c><c r=\"F$r\"><f>B$r*2</f><v>${r * 25}</v></c>" +
            "<c r=\"G$r\"><f>B$r*3</f></c><c r=\"H$r\" t=\"inlineStr\"><is><t>alfa nascosto</t></is></c><c r=\"I$r\" t=\"b\"><v>${r % 2}</v></c>" +
            "<c r=\"J$r\" t=\"e\"><v>#DIV/0!</v></c><c r=\"K$r\" t=\"s\" s=\"4\"><v>1</v></c></row>"
    }

    private fun sheets(extra: Int = 0): File {
        val items = arrayOf("<t>Voce</t>", "<t>alfa</t>", "<t>beta alfa alfa</t>", "<r><t>gam</t></r><r><t>ma</t></r>") + Array(extra) { "<t>altro $it</t>" }
        val data = """<sheetViews><sheetView><pane ySplit="1" state="frozen"/></sheetView></sheetViews><cols><col min="8" max="8" hidden="1" width="9"/></cols>""" +
            "<sheetData>${(1..120).joinToString("", transform = ::row)}</sheetData><mergeCells><mergeCell ref=\"A10:B12\"/></mergeCells>"
        val small = "<sheetData><row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>alfa piccolo</t></is></c><c r=\"B1\"><v>21</v></c><c r=\"C1\"><f>B1*2</f></c></row></sheetData>"
        return Xlsx().also { it.styles = styles }.strings(*items).sheet("Primo", small).sheet("Grande", data).sheet("Ultimo", small).save()
    }

    private val queries = arrayOf("alfa", "Voce", "a", "gamma", "città", "2025", "1.", ",00", "€", "VERO", "#DIV", "=", "42", "voce alfa", "nascosto", "manca")

    @Test fun excelPartsCountAsWhenOpened() {
        val file = sheets()
        for (cells in listOf(60, 200, 700)) sameAsOpening(ExcelReader.workbook(file, cells, split = true), *queries)
    }

    @Test fun withManySharedStringsNothingIsKeptAndTheCountIsTheSame() {
        val file = sheets(MANY_STRINGS)
        sameAsOpening(ExcelReader.workbook(file, 200, split = true), "alfa", "Voce", "a", "gamma", "manca")
    }

    @Test fun aSheetCutInHalfCountsWhatIsThere() {
        val rows = Xlsx.rows(100, 5).removeSuffix("</sheetData>") + "<row r=\"101\"><c r=\"A101\"><v>"
        val file = Xlsx().part("xl/worksheets/tronco.xml", "x").sheet("Tronco", rows).save()
        sameAsOpening(ExcelReader.workbook(file, 100, split = true), "1", "500", "manca")
    }

    @Test fun aNewWordOrClosingStopsTheSearch() {
        val book = CsvSheet.workbook(csv("x;ago\n".repeat(300_000) + "0;ultimo\n"), "a.csv", 100_000)
        SheetPage(book).use { page ->
            page.elsewhere("ago")
            page.elsewhere("x")
            assertEquals(mapOf(6 to 1), page.everywhere("ultimo"))
            assertTrue(page.elsewhere("").done)
            assertTrue(page.elsewhere("").found.isEmpty())
            // chiudendo il file non resta niente che lo legge
            page.elsewhere("ago")
        }
        assertTrue(Thread.getAllStackTraces().keys.none { it.name == "cerca nelle parti" && it.isAlive })
    }

    @Test fun aWholeSheetHasNothingElsewhere() {
        CsvSheet.open(csv("a;b\nc;d\n"), "a.csv").use { assertTrue((it as SheetSource).elsewhere("a").found.isEmpty()) }
    }
}
