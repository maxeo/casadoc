package net.maxeo.casadoc.view.excel

import net.maxeo.casadoc.content.MemoryBudget
import net.maxeo.casadoc.view.Box
import net.maxeo.casadoc.view.SheetSource
import net.maxeo.casadoc.view.sheet.CellKind
import net.maxeo.casadoc.view.sheet.CellName
import net.maxeo.casadoc.view.sheet.CellRange
import net.maxeo.casadoc.view.sheet.FormulaRule
import net.maxeo.casadoc.view.sheet.Workbook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** I fogli troppo grandi, divisi in pezzi. */
class ExcelPiecesTest {
    /** Ogni cella con quello che contiene, col numero di riga del foglio; la prima riga ripetuta si conta una volta sola. */
    private fun cells(book: Workbook): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (i in book.names.indices) {
            val sheet = book.sheet(i)
            sheet.forEach { row, column, at ->
                if (i > 0 && row == 1 && sheet.rowNumber(1) == 1) return@forEach
                val name = CellName.ofColumn(column) + sheet.rowNumber(row)
                val cell = sheet.cell(at)
                assertNull("$name due volte", out.put(name, if (cell.kind == CellKind.NUMBER) cell.number.toString() else cell.text))
            }
        }
        return out
    }

    private fun whole(file: File) = ExcelReader.workbook(file, Int.MAX_VALUE).use(::cells)

    @Test fun tenPiecesHoldEveryCellOnce() {
        val file = Xlsx().sheet("Dati", Xlsx.rows(1000, 10)).save()
        ExcelReader.workbook(file, 1000, split = true).use { book ->
            assertEquals(10, book.names.size)
            assertEquals("Dati · Righe 1–100", book.names[0])
            assertEquals("Dati · Righe 901–1.000", book.names[9])
            assertEquals(listOf("Il foglio «Dati» è molto grande: è diviso in 10 parti, da scegliere in basso."), book.warnings)
            assertEquals(whole(file), cells(book))
            assertEquals(10_000, cells(book).size)
            assertEquals(101, book.sheet(1).rowNumber(1))
        }
    }

    @Test fun theViewerSplitsAndTheEditorDoesNot() {
        val file = Xlsx().sheet("Dati", Xlsx.rows(1000, 10)).save()
        ExcelReader.workbook(file, 1000).use { assertEquals(listOf("Dati"), it.names) }
    }

    @Test fun unevenRowsWithoutNumbersAndAHugeRow() {
        // righe senza numero, righe vuote in mezzo, un salto e una riga più lunga di un pezzo intero
        val rows = StringBuilder()
        for (r in 1..300) rows.append("<row r=\"$r\"><c><v>$r</v></c></row>")
        for (r in 301..360) rows.append("<row><c><v>$r</v></c><c><v>${r + 1}</v></c></row>")
        rows.append("<row/><row r=\"400\"/><row r=\"500\">").append((1..250).joinToString("") { "<c><v>$it</v></c>" }).append("</row>")
        rows.append("<row><c><v>501</v></c></row>")
        val file = Xlsx().sheet("Storto", "<sheetData>$rows</sheetData>").save()
        ExcelReader.workbook(file, 100, split = true).use { book ->
            assertEquals(whole(file), cells(book))
            assertTrue(book.names.size > 4)
            assertTrue((0 until book.names.size).none { book.sheet(it).truncated })
        }
    }

    @Test fun otherSheetsStayWholeAndHiddenOnesStayHidden() {
        val file = Xlsx().sheet("Piccolo", Xlsx.rows(2, 2)).sheet("Grande", Xlsx.rows(100, 5)).sheet("Nascosto", Xlsx.rows(100, 5), "hidden").save()
        ExcelReader.workbook(file, 100, split = true).use { book ->
            assertEquals(listOf("Piccolo") + (0 until 5).map { "Grande · Righe ${it * 20 + 1}–${it * 20 + 20}" }, book.names)
            assertEquals(4, book.sheet(0).cellCount)
            assertEquals(100.0, book.sheet(5).cell(20, 1)!!.number, 0.0)
        }
    }

    private val outside = """<mergeCells><mergeCell ref="A2:B3"/><mergeCell ref="A9:A12"/><mergeCell ref="C25:D25"/></mergeCells>
        <conditionalFormatting sqref="A1:A30"><cfRule type="expression" dxfId="0" priority="1"><formula>MOD(A1,2)=0</formula></cfRule></conditionalFormatting>
        <conditionalFormatting sqref="B1:B30"><cfRule type="expression" dxfId="0" priority="2"><formula>B1&gt;${'$'}A${'$'}1</formula></cfRule></conditionalFormatting>
        <hyperlinks><hyperlink ref="C15" r:id="r1"/></hyperlinks>"""

    private fun decorated(pane: Boolean) = Xlsx().apply {
        styles = """<cellXfs><xf/></cellXfs><dxfs><dxf><fill><patternFill><bgColor rgb="FFFFC7CE"/></patternFill></fill></dxf></dxfs>"""
    }.sheet("Dati", (if (pane) """<sheetViews><sheetView><pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews>""" else "") +
        """<cols><col min="1" max="1" width="30"/></cols>""" + Xlsx.rows(30, 3) + outside, null, Triple("hyperlink", "https://example.org", "External")).save()

    @Test fun whatLivesOutsideTheRowsIsCutOnThePiece() {
        ExcelReader.workbook(decorated(false), 30, split = true).use { book ->
            assertEquals(3, book.names.size)
            assertEquals(listOf(CellRange(2, 1, 3, 2), CellRange(9, 1, 10, 1)), book.sheet(0).merges)
            assertEquals(listOf(CellRange(1, 1, 2, 1)), book.sheet(1).merges)
            assertEquals(listOf(CellRange(5, 3, 5, 4)), book.sheet(2).merges)
            assertEquals("https://example.org", book.sheet(1).links[CellName.key(5, 3)])
            assertTrue(book.sheet(0).links.isEmpty())
            // la regola con la riga fissa guarderebbe un'altra riga: resta solo nel primo pezzo
            assertEquals(2, book.sheet(0).conditions.size)
            assertEquals(1, book.sheet(1).conditions.size)
            val rule = book.sheet(1).conditions[0]
            assertEquals(CellRange(1, 1, 10, 1), rule.ranges.single())
            assertEquals("MOD(A1,2)=0", (rule.rule as FormulaRule).formula)
        }
    }

    @Test fun theFrozenFirstRowComesBackOnEveryPiece() {
        val file = decorated(true)
        ExcelReader.workbook(file, 30, split = true).use { book ->
            assertEquals(3, book.names.size)
            assertEquals("Dati · Righe 11–20", book.names[1])
            val second = book.sheet(1)
            assertEquals(listOf(1, 11), listOf(second.rowNumber(1), second.rowNumber(2)))
            assertEquals(1.0, second.cell(1, 1)!!.number, 0.0)
            assertEquals(11.0, second.cell(2, 1)!!.number, 0.0)
            assertEquals(whole(file), cells(book))
        }
        SheetPageOf(file, 30).use { page ->
            page.select(1)
            val html = page.window(Box(0.0, 0.0, 900.0, 400.0), "")!!.html
            // la riga 14 è pari, la 13 no (la 11 e la 12 stanno in una cella unita)
            assertTrue(Regex("<td data-at=\"A14\"[^>]*#FFC7CE").containsMatchIn(html))
            assertTrue(!Regex("<td data-at=\"A13\"[^>]*#FFC7CE").containsMatchIn(html))
        }
    }

    private fun SheetPageOf(file: File, maxCells: Int) = net.maxeo.casadoc.view.sheet.SheetPage(ExcelReader.workbook(file, maxCells, split = true)) as SheetSource

    @Test fun aTableKeepsItsHeaderOnEveryPiece() {
        val file = Xlsx().sheet("Tabelle", Xlsx.rows(30, 3), null, Triple("table", "../tables/table1.xml", ""))
            .part("xl/tables/table1.xml", """<table ${Xlsx.NS} name="T" ref="A1:C30" totalsRowCount="1"><tableStyleInfo name="TableStyleMedium2"/></table>""").save()
        ExcelReader.workbook(file, 30, split = true).use { book ->
            assertEquals(3, book.names.size)
            val tables = (0 until 3).map { book.sheet(it).tables.single() }
            assertEquals(listOf(true, true, true), tables.map { it.headerRow })
            assertEquals(listOf(false, false, true), tables.map { it.totalsRow })
            assertEquals(CellRange(1, 1, 11, 3), tables[1].range)
        }
    }

    @Test fun manySharedStringsAreReadOnlyWhereTheyAreNeeded() {
        val count = MANY_STRINGS + 5
        fun cell(column: Char, row: Int, n: Int) = "<c r=\"$column$row\" t=\"s\"><v>$n</v></c>"
        val rows = (1..100).joinToString("") { "<row r=\"$it\">${cell('A', it, it - 1)}${cell('B', it, count - it)}${cell('C', it, count + it)}</row>" }
        val file = Xlsx().apply { strings(*Array(count) { "<t>testo $it</t>" }) }.sheet("Testi", "<sheetData>$rows</sheetData>").save()
        fun check(book: Workbook) {
            val found = cells(book)
            assertEquals("testo 0", found["A1"])
            assertEquals("testo ${count - 1}", found["B1"])
            assertEquals("testo ${count - 100}", found["B100"])
            // un numero che non c'è dà una cella senza testo
            assertEquals("", found["C1"].orEmpty())
            assertEquals(200, found.values.count { it.isNotEmpty() })
        }
        ExcelReader.workbook(file, 30, split = true).use(::check)
        ExcelReader.workbook(file, 10_000).use(::check)
    }

    @Test fun formulasWithoutAValueAreNotComputedOnAPiece() {
        val rows = (1..20).joinToString("") { "<row r=\"$it\"><c r=\"A$it\"><v>$it</v></c><c r=\"B$it\"><f>A$it*2</f></c></row>" }
        val file = Xlsx().sheet("Conti", "<sheetData>$rows</sheetData>").save()
        SheetPageOf(file, 20).use { page ->
            page.select(1)
            val html = page.window(Box(0.0, 0.0, 900.0, 400.0), "")!!.html
            assertTrue(html.contains("data-at=\"B11\""))
            assertTrue(!html.contains(">22</td>"))
        }
    }

    @Test fun aSheetCutInHalfKeepsWhatWasCounted() {
        val rows = Xlsx.rows(100, 5).removeSuffix("</sheetData>") + "<row r=\"101\"><c r=\"A101\"><v>"
        val file = Xlsx().part("xl/worksheets/tronco.xml", "x").sheet("Tronco", rows).save()
        ExcelReader.workbook(file, 100, split = true).use { book ->
            assertTrue(book.names.size >= 5)
            assertEquals(500.0, book.sheet(4).cell(20, 5)!!.number, 0.0)
        }
    }

    @Test fun countsAndCutsWithoutReadingTheXml() {
        assertEquals(3L, cut("""<x:row><x:c r="A1"><x:v>1</x:v></x:c><x:c/><x:c></x:c><x:cols/></x:row>""".byteInputStream(), 100).cells)
        assertEquals(1L, cut("<c r=\"A1\"/><col/><cc/>".byteInputStream(), 100).cells)
        val text = "<worksheet><sheetData><row r='3' spans=\"1:2\"><c/><c/></row><row r=\"7\"><c/></row></sheetData></worksheet>"
        val cut = cut(text.byteInputStream(), 2)
        assertEquals(listOf(3 to 3, 7 to 7), cut.pieces.map { it.first to it.last })
        fun read(n: Int) = PartsStream(text.byteInputStream(), cut.ranges(n, false)).readBytes().decodeToString()
        assertEquals("<worksheet><sheetData><row r='3' spans=\"1:2\"><c/><c/></row></sheetData></worksheet>", read(0))
        assertEquals("<worksheet><sheetData><row r=\"7\"><c/></row></sheetData></worksheet>", read(1))
    }

    @Test fun aSmallPhoneSplitsInsteadOfCutting() {
        // 600.000 celle: più del tetto di un telefono che dà meno di 192 MB
        val before = MemoryBudget.heapMb
        try {
            MemoryBudget.heapMb = 128
            val file = Xlsx().sheet("Dati", Xlsx.rows(120_000, 5)).save()
            ExcelReader.open(file, "x.xlsx").use { assertEquals(2, it.info.parts.size) }
            ExcelReader.open(file, "x.xlsx", split = false).use { assertEquals(listOf("Dati"), it.info.parts) }
        } finally {
            MemoryBudget.heapMb = before
        }
    }
}
