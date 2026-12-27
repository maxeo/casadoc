package net.maxeo.casadoc.view.excel

import net.maxeo.casadoc.view.Box
import net.maxeo.casadoc.view.SheetSource
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.sheet.CellKind
import net.maxeo.casadoc.view.sheet.CellName
import net.maxeo.casadoc.view.sheet.CellRange
import net.maxeo.casadoc.view.sheet.SheetGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ExcelReaderTest {
    private val styles = """<numFmts><numFmt numFmtId="164" formatCode="#,##0.00"/></numFmts>
        <fonts><font/><font><b/><color rgb="FFFF0000"/></font></fonts>
        <fills><fill/><fill/><fill><patternFill patternType="solid"><fgColor rgb="FFFFFF00"/></patternFill></fill></fills>
        <borders><border/></borders>
        <cellXfs><xf/><xf numFmtId="164"/><xf numFmtId="14"/><xf fontId="1" fillId="2"/></cellXfs>"""

    private fun sample(date1904: Boolean = false) = Xlsx().apply {
        styles = this@ExcelReaderTest.styles
        this.date1904 = date1904
        strings("<t>Nome</t>", "<t>Importo</t>", "<r><t>Ma</t></r><r><t>rio</t></r><rPh sb=\"0\" eb=\"1\"><t>pronuncia</t></rPh>")
        sheet("Dati", """<cols><col min="1" max="1" width="20"/></cols><sheetData>
            <row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c></row>
            <row r="2"><c r="A2" t="s"><v>2</v></c><c r="B2" s="1"><v>1234.5</v></c><c r="C2" s="2"><v>45000</v></c></row>
            <row r="3"><c r="A3"><f>1+1</f></c><c r="B3" t="b"><v>1</v></c><c r="C3" t="e"><v>#DIV/0!</v></c></row>
            <row r="4"><c r="A4" t="s"><v>0</v></c><c r="D4" s="3"><v>7</v></c></row>
            <row><c t="inlineStr"><is><t>senza_x000D_nome</t></is></c><c t="d"><v>2023-03-15</v></c></row>
            </sheetData><mergeCells><mergeCell ref="A6:C7"/></mergeCells>""")
        sheet("Nascosto", "<sheetData/>", "hidden")
    }.save()

    private fun html(file: File, sheet: Int = 0) = (ExcelReader.open(file, "x.xlsx") as SheetSource).use {
        it.select(sheet)
        it.window(Box(0.0, 0.0, 900.0, 400.0), "")!!.html
    }

    /** Il pezzo di HTML della cella. */
    private fun cell(html: String, name: String) = Regex("<td data-at=\"$name\".*?</td>", RegexOption.DOT_MATCHES_ALL).find(html)!!.value

    @Test fun readsValuesStylesAndSizes() = ExcelReader.workbook(sample()).use { book ->
        assertEquals(listOf("Dati"), book.names)
        assertEquals(listOf("Un foglio nascosto non è mostrato."), book.warnings)
        val sheet = book.sheet(0)
        assertEquals(listOf("Nome", "Importo", "Mario"), listOf(1 to 1, 1 to 2, 2 to 1).map { (r, c) -> sheet.cell(r, c)!!.text })
        assertEquals(1234.5, sheet.cell(2, 2)!!.number, 0.0)
        assertEquals(CellKind.FORMULA, sheet.cell(3, 1)!!.kind)
        assertEquals(CellKind.BOOLEAN, sheet.cell(3, 2)!!.kind)
        assertEquals(CellKind.ERROR, sheet.cell(3, 3)!!.kind)
        assertEquals("senza\rnome", sheet.cell(5, 1)!!.text)
        assertEquals(45000.0, sheet.cell(5, 2)!!.number, 0.0)
        val style = sheet.cell(4, 4)!!.style
        assertTrue(style.bold)
        assertEquals("#FF0000", style.fontColor)
        assertEquals("#FFFF00", style.fillColor)
        assertEquals(listOf(CellRange(6, 1, 7, 3)), sheet.merges)
        assertEquals(7, sheet.lastRow)
        val geometry = SheetGeometry(sheet)
        assertEquals(145, geometry.columnWidth(1))
        assertEquals(64, geometry.columnWidth(2))
    }

    @Test fun drawsTextAsExcelShowsIt() {
        val html = html(sample())
        assertTrue(cell(html, "B2").contains("text-align:right;\">1.234,50</td>"))
        assertTrue(cell(html, "C2").endsWith(">15/03/2023</td>"))
        assertTrue(cell(html, "A3").endsWith(">2</td>"))
        assertTrue(cell(html, "B3").endsWith("text-align:center;\">VERO</td>"))
        assertTrue(cell(html, "C3").contains("sky-xlsx-error"))
        assertTrue(cell(html(sample(true)), "C2").endsWith(">16/03/2027</td>"))
    }

    @Test fun stopsAtTheCellLimitAndSaysSo() {
        val file = Xlsx().sheet("Grande", Xlsx.rows(100, 5)).save()
        ExcelReader.workbook(file, 50).use {
            assertEquals(listOf("Il foglio «Grande» è molto grande: ci sono solo le prime 50 celle."), it.warnings)
            assertTrue(it.sheet(0).truncated)
            assertEquals(50, it.sheet(0).cellCount)
        }
        ExcelReader.workbook(file, 500).use {
            assertEquals(emptyList<String>(), it.warnings)
            assertFalse(it.sheet(0).truncated)
            assertEquals(500.0, it.sheet(0).cell(100, 5)!!.number, 0.0)
        }
    }

    @Test fun countsCellsWithoutReadingThem() {
        assertEquals(3, countCells("""<x:row><x:c r="A1"><x:v>1</x:v></x:c><x:c/><x:c></x:c><x:cols/></x:row>""".byteInputStream(), 100))
        assertEquals(1, countCells("<c r=\"A1\"/><col/><cc/>".byteInputStream(), 100))
    }

    @Test fun refusesWhatIsNotAWorkbook() {
        fun refused(file: File) = assertThrows(UnreadableException::class.java) { ExcelReader.open(file, "x.xlsx") }.message!!
        fun bytes(vararg b: Int) = File.createTempFile("prova", ".xlsx").apply { deleteOnExit(); writeBytes(ByteArray(b.size) { b[it].toByte() }) }
        assertTrue(refused(bytes(0xD0, 0xCF, 0x11, 0xE0)).contains("password"))
        refused(bytes(1, 2, 3, 4, 5))
        refused(bytes())
        refused(Xlsx().save())
        refused(Xlsx().sheet("Solo nascosto", "", "veryHidden").save())
        refused(Xlsx().sheet("Rotto", "<sheetData><row><c>").save())
    }

    @Test fun aDamagedSheetDoesNotStopTheOthers() {
        val html = html(Xlsx().sheet("Sano", Xlsx.rows(1, 1)).sheet("Rotto", "<sheetData><row><c>").save(), 1)
        assertTrue(html.contains("danneggiato"))
    }

    @Test fun survivesAbsurdNumbers() {
        val file = Xlsx().sheet("Strano", """<sheetFormatPr defaultRowHeight="NaN" defaultColWidth="1e300"/><cols><col min="-4" max="99999999" width="1e300"/><col min="3" max="2"/></cols>
            <sheetData><row r="99999999999" ht="-4"><c r="ZZZZ1" s="77"><v>1e999</v></c><c r="A0" s="-1" t="s"><v>55</v></c></row><row r="4" ht="1e99"><c><v/></c><c t="zz"><v>x</v></c></row></sheetData>
            <mergeCells><mergeCell ref="A1:"/><mergeCell ref="A1:XFD1048576"/></mergeCells>""").save()
        assertTrue(html(file).contains("sky-xlsx-grid"))
    }

    @Test fun showsLinksAndNotes() {
        val file = Xlsx().sheet("Note", """${Xlsx.rows(3, 1)}<hyperlinks><hyperlink ref="A1" r:id="r1"/><hyperlink ref="A2" r:id="r2"/></hyperlinks>""", null,
            Triple("hyperlink", "https://example.com/?a=1&amp;b=2", "External"), Triple("hyperlink", "javascript:alert(1)", "External"),
            Triple("comments", "../comments1.xml", ""), Triple("drawing", "../drawings/drawing1.xml", ""))
            .part("xl/comments1.xml", "<comments ${Xlsx.NS}><commentList><comment ref=\"A3\"><text><r><t>da </t></r><r><t>\"rivedere\"</t></r></text></comment></commentList></comments>")
            .part("xl/drawings/drawing1.xml", "<d/>")
            .part("xl/drawings/_rels/drawing1.xml.rels", "<Relationships><Relationship Id=\"r1\" Type=\"x/chart\" Target=\"../charts/chart1.xml\"/></Relationships>").save()
        ExcelReader.workbook(file).use { assertEquals(listOf("Ci sono grafici o immagini che qui non si vedono."), it.warnings) }
        val html = html(file)
        assertTrue(cell(html, "A1").contains("<a href=\"https://example.com/?a=1&amp;b=2\">1</a>"))
        assertFalse(cell(html, "A2").contains("<a"))
        assertTrue(cell(html, "A3").contains("title=\"da &quot;rivedere&quot;\""))
    }

    @Test fun nothingInTheFileBecomesCode() {
        val file = Xlsx().apply {
            styles = """<fonts><font><color rgb="FF;}&lt;b&gt;"/></font></fonts><cellXfs><xf fontId="0"/></cellXfs>"""
        }.sheet("&lt;b&gt;", """<sheetData><row r="1"><c r="A1" t="str"><v>&lt;img src=x onerror=alert(1)&gt;</v></c></row></sheetData>""").save()
        assertEquals("<td data-at=\"A1\" class=\"sky-xlsx-cell\">&lt;img src=x onerror=alert(1)&gt;</td>", cell(html(file), "A1"))
    }

    @Test fun readsConditionalFormatting() {
        val file = Xlsx().apply {
            styles = """<cellXfs><xf/></cellXfs><dxfs><dxf><font><b/><color rgb="FF9C0006"/></font><fill><patternFill><bgColor rgb="FFFFC7CE"/></patternFill></fill></dxf></dxfs>"""
        }.sheet("Regole", """${Xlsx.rows(5, 4)}
            <conditionalFormatting sqref="A1:A5"><cfRule type="cellIs" dxfId="0" priority="1" operator="greaterThan"><formula>3</formula></cfRule></conditionalFormatting>
            <conditionalFormatting sqref="B1:B5"><cfRule type="colorScale" priority="2"><colorScale><cfvo type="min"/><cfvo type="max"/><color rgb="FF000000"/><color rgb="FFFFFFFF"/></colorScale></cfRule></conditionalFormatting>
            <conditionalFormatting sqref="C1:C5"><cfRule type="dataBar" priority="3"><dataBar><cfvo type="min"/><cfvo type="max"/><color rgb="FF638EC6"/></dataBar></cfRule></conditionalFormatting>
            <conditionalFormatting sqref="D1:D5"><cfRule type="cellIs" dxfId="0" priority="4" operator="equal"><formula>A1*4+IF(${'$'}A${'$'}5=5,0,1)</formula></cfRule></conditionalFormatting>""").save()
        val html = html(file)
        assertFalse(cell(html, "A3").contains("#FFC7CE"))
        assertTrue(cell(html, "A4").contains("background-color:#FFC7CE;color:#9C0006;font-weight:bold;"))
        assertTrue(cell(html, "B1").contains("background-color:#000000"))
        assertTrue(cell(html, "B3").contains("background-color:#808080"))
        assertTrue(cell(html, "C1").contains("#638EC6 0%,#638EC6 20%"))
        assertTrue(cell(html, "D5").contains("#FFC7CE"))
    }

    @Test fun readsRulesWithFormulasTextsAndRanks() {
        fun rule(range: String, attributes: String, formula: String = "") = "<conditionalFormatting sqref=\"$range\"><cfRule dxfId=\"0\" priority=\"1\" $attributes>${if (formula.isEmpty()) "" else "<formula>$formula</formula>"}</cfRule></conditionalFormatting>"
        fun colored(cells: String, rules: String): List<String> {
            val file = Xlsx().apply { styles = """<cellXfs><xf/></cellXfs><dxfs><dxf><fill><patternFill><bgColor rgb="FFFFC7CE"/></patternFill></fill></dxf></dxfs>""" }.sheet("Regole", "<sheetData>$cells</sheetData>$rules").save()
            return Regex("<td data-at=\"(\\w+)\"[^>]*#FFC7CE").findAll(html(file)).map { it.groupValues[1] }.toList()
        }
        val numbers = (1..6).joinToString("") { "<row r=\"$it\"><c r=\"A$it\"><v>${it * 10}</v></c><c r=\"B$it\"><v>$it</v></c></row>" }
        // la formula guarda un'altra colonna, e colora tutta la riga
        assertEquals(listOf("A5", "B5", "A6", "B6"), colored(numbers, rule("A1:B6", "type=\"expression\"", "${'$'}A1&gt;40")))
        assertEquals(listOf("A2", "A4", "A6"), colored(numbers, rule("A1:A6", "type=\"expression\"", "MOD(ROW(),2)=0")))
        assertEquals(listOf("A5", "A6"), colored(numbers, rule("A1:A6", "type=\"top10\" rank=\"2\"")))
        assertEquals(listOf("A1", "A2", "A3"), colored(numbers, rule("A1:A6", "type=\"top10\" percent=\"1\" bottom=\"1\" rank=\"50\"")))
        assertEquals(listOf("A1", "A2", "A3"), colored(numbers, rule("A1:A6", "type=\"aboveAverage\" aboveAverage=\"0\"")))
        val texts = listOf("Rosso", "verde", "rosso scuro", "VERDE").withIndex().joinToString("") { (i, t) -> "<row r=\"${i + 1}\"><c r=\"A${i + 1}\" t=\"str\"><v>$t</v></c></row>" } + "<row r=\"5\"><c r=\"A5\" t=\"e\"><v>#N/A</v></c></row>"
        assertEquals(listOf("A1", "A3"), colored(texts, rule("A1:A5", "type=\"containsText\" operator=\"containsText\" text=\"rosso\"", "NOT(ISERROR(SEARCH(\"rosso\",A1)))")))
        assertEquals(listOf("A2", "A4"), colored(texts, rule("A1:A5", "type=\"duplicateValues\"")))
        assertEquals(listOf("A1", "A3"), colored(texts, rule("A1:A5", "type=\"uniqueValues\"")))
        assertEquals(listOf("A5"), colored(texts, rule("A1:A5", "type=\"expression\"", "ISERROR(A1)")))
        // quello che non si sa calcolare non colora niente
        assertEquals(emptyList<String>(), colored(numbers, rule("A1:A6", "type=\"expression\"", "BOH(A1)") + rule("A1:A6", "type=\"iconSet\"")))
    }

    @Test fun readsTablesWithBuiltInStyles() {
        val file = Xlsx().sheet("Tabelle", Xlsx.rows(6, 4), null, Triple("table", "../tables/table1.xml", ""))
            .part("xl/tables/table1.xml", """<table ${Xlsx.NS} name="T" ref="A1:C5"><tableStyleInfo name="TableStyleMedium2" showRowStripes="1"/></table>""").save()
        ExcelReader.workbook(file).use {
            val table = it.sheet(0).tables.single()
            assertEquals(CellRange(1, 1, 5, 3), table.range)
            assertEquals(2 to 5, table.firstDataRow to table.lastDataRow)
        }
        val html = html(file)
        assertTrue(cell(html, "A1").contains("background-color:#4472C4;color:#FFFFFF;font-weight:bold;"))
        assertTrue(cell(html, "A2").contains("background-color:#DAE3F3"))
        assertFalse(cell(html, "A3").contains("background-color"))
        assertFalse(cell(html, "D2").contains("background-color"))
    }

    @Test fun theUsualFontColorGivesWayToTheTable() {
        // come scrive Excel: il carattere normale ha già il colore del tema, e un nero scelto apposta resta
        val row = "<sheetData><row r=\"1\"><c r=\"A1\" s=\"0\"><v>1</v></c><c r=\"B1\" s=\"1\"><v>1</v></c><c r=\"C1\" s=\"2\"><v>1</v></c></row></sheetData>"
        val file = Xlsx().apply { styles = """<fonts><font><color theme="1"/></font><font><b/><color theme="1"/></font><font><color rgb="FF000000"/></font></fonts><cellStyleXfs><xf fontId="0"/></cellStyleXfs><cellXfs><xf fontId="0"/><xf fontId="1"/><xf fontId="2"/></cellXfs>""" }
            .sheet("Tabelle", row, null, Triple("table", "../tables/table1.xml", ""))
            .part("xl/tables/table1.xml", """<table ${Xlsx.NS} name="T" ref="A1:C2"><tableStyleInfo name="TableStyleMedium2"/></table>""").save()
        val html = html(file)
        assertEquals(listOf(false, false, true), listOf("A1", "B1", "C1").map { "color:#000000" in cell(html, it) })
        assertTrue("color:#FFFFFF" in cell(html, "A1"))
    }

    @Test fun everyBuiltInTableStyleExists() {
        val colors = ExcelColors(null)
        val names = (1..21).map { "Light$it" } + (1..28).map { "Medium$it" } + (1..11).map { "Dark$it" }
        for (n in names) assertTrue(n, ExcelTableStyles.builtIn("TableStyle$n", colors) != null)
        assertNull(ExcelTableStyles.builtIn("TableStyleLight22", colors))
        assertNull(ExcelTableStyles.builtIn("TableStyleDark0", colors))
    }

    @Test fun cellNames() {
        assertEquals(CellName.key(7, 28), CellName.parse("\$AB\$7"))
        for (wrong in listOf("", "7", "B", "B7x", "XFE1", "A1048577", "A0")) assertEquals(wrong, -1L, CellName.parse(wrong))
        assertEquals("XFD", CellName.ofColumn(16384))
        assertEquals(CellRange(1, 1, 3, 3), CellRange.parse("C1:A3"))
    }

    @Test(timeout = 10_000) fun manyLinksOnTheSameCells() {
        val file = Xlsx().sheet("A", Xlsx.rows(1, 1) + "<hyperlinks>${"<hyperlink ref=\"A1:GS201\" r:id=\"r1\"/>".repeat(20_000)}</hyperlinks>", null, Triple("hyperlink", "https://example.org", "External")).save()
        ExcelReader.workbook(file).use { assertEquals("https://example.org", it.sheet(0).links[net.maxeo.casadoc.view.sheet.CellName.key(201, 201)]) }
    }

    /** Le regole su tanti intervalli si guardano per ogni cella: oltre un certo numero il foglio si vede senza. */
    @Test fun ruleRangesHaveALimit() {
        val rule = "<conditionalFormatting sqref=\"${"A1:B9 ".repeat(5_000)}\"><cfRule type=\"dataBar\" priority=\"1\"><dataBar><cfvo type=\"min\"/><cfvo type=\"max\"/><color rgb=\"FFFF0000\"/></dataBar></cfRule></conditionalFormatting>"
        ExcelReader.workbook(Xlsx().sheet("A", Xlsx.rows(2, 2) + rule.repeat(20)).save()).use { assertEquals(20_000, it.sheet(0).conditions.sumOf { c -> c.ranges.size }) }
    }
}
