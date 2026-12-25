package net.maxeo.casadoc.edit.office

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.view.Box
import net.maxeo.casadoc.view.SheetSource
import net.maxeo.casadoc.view.excel.ExcelReader
import net.maxeo.casadoc.view.excel.Xlsx
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ExcelWorkTest {
    private val first = "xl/worksheets/sheet0.xml"
    private val book = "xl/workbook.xml"

    private fun row(cells: String, n: Int = 1) = "<row r=\"$n\">$cells</row>"

    private fun one(cells: String, vararg strings: String) = Xlsx().strings(*strings).sheet("Uno", "<sheetData>${row(cells)}</sheetData>")

    private fun Edited.type(cell: String, text: String) = work.type("0!$cell", text)

    private fun Edited.cells() = text(first).substringAfter("<sheetData>").substringBefore("</sheetData>")

    /** Le celle del foglio come le mostra il visore. */
    private fun shown(file: File, sheet: Int = 0): Map<String, String> = (ExcelReader.open(file, file.name) as SheetSource).use { s ->
        s.select(sheet)
        val html = s.window(Box(0.0, 0.0, 2000.0, 2000.0), "")!!.html
        Regex("<td[^>]*data-at=\"([A-Z]+[0-9]+)\"[^>]*>(.*?)</td>").findAll(html).associate { it.groupValues[1] to it.groupValues[2].replace(Regex("<[^>]*>"), "") }.filter { it.value.isNotEmpty() }
    }

    @Test fun textNumberBooleanAndEmpty() {
        Edited(one("<c r=\"A1\" s=\"0\"><v>5</v></c><c r=\"C1\"><v>7</v></c>").save()).use { e ->
            e.type("A1", "12,5")
            assertEquals(row("<c r=\"A1\" s=\"0\"><v>12.5</v></c><c r=\"C1\"><v>7</v></c>"), e.cells())
            e.type("A1", "vero")
            assertEquals(row("<c r=\"A1\" s=\"0\" t=\"b\"><v>1</v></c><c r=\"C1\"><v>7</v></c>"), e.cells())
            e.type("A1", "Ciao & 👍 日本")
            assertEquals("Ciao & 👍 日本", e.work.choose("0!A1").text)
            assertEquals("Ciao &amp; 👍 日本", shown(e.saved(first))["A1"])
            e.type("A1", "")
            assertNull(shown(e.saved(first))["A1"])
            // fra due celle, in fondo e in una riga nuova
            e.type("B1", "x")
            e.type("D1", "y")
            e.type("B4", "1")
            assertEquals(listOf("A1", "B1", "C1", "D1", "B4"), Regex("<c r=\"([A-Z0-9]+)\"").findAll(e.cells()).map { it.groupValues[1] }.toList())
            assertEquals(mapOf("B1" to "x", "C1" to "7", "D1" to "y", "B4" to "1"), shown(e.saved(first)))
            while (e.work.move(back = true) != null) Unit
            Edited.same(e.file, e.saved())
        }
    }

    @Test fun aRefusedValueCanBePutBack() {
        Edited(one("<c r=\"A1\"><v>5</v></c>").save()).use { e ->
            e.type("A1", "")
            Edited.refused(R.string.officeedit_no_formulas) { e.type("A1", "=1") }
            e.work.untype()
            assertEquals("5", e.work.choose("0!A1").text)
            Edited.same(e.file, e.saved())
        }
    }

    @Test fun anEmptySheet() {
        Edited(Xlsx().sheet("Uno", "<sheetData/>").save()).use { e ->
            e.type("B2", "ciao")
            assertEquals(mapOf("B2" to "ciao"), shown(e.saved(first)))
        }
    }

    @Test fun sharedTextsChangeInOneCellOnly() {
        Edited(one("<c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\" t=\"s\"><v>0</v></c>", "<t>stesso</t>").save()).use { e ->
            assertEquals("stesso", e.work.choose("0!A1").text)
            e.type("A1", " altro ")
            assertEquals(mapOf("A1" to " altro ", "B1" to "stesso"), shown(e.saved(first)))
        }
    }

    @Test fun richTextKeepsItsStyles() {
        val rich = "<r><rPr><b/></rPr><t>Nome</t></r><r><t xml:space=\"preserve\"> e cognome</t></r>"
        Edited(one("<c r=\"A1\" t=\"s\"><v>0</v></c>", rich).save()).use { e ->
            e.type("A1", "Nome o cognome")
            assertTrue(e.cells().contains("<is>${rich.replace(" e ", " o ")}</is>"))
        }
    }

    @Test fun codesStayText() {
        Edited(one("<c r=\"A1\" t=\"s\"><v>0</v></c>", "<t>0012</t>").save()).use { e ->
            e.type("A1", "0013")
            e.type("B1", "0044")
            e.type("C1", "+39055")
            e.type("D1", "12345678901234567890")
            e.type("E1", "'5")
            assertEquals(5, Regex("inlineStr").findAll(e.cells()).count())
            assertEquals("0013", shown(e.saved(first))["A1"])
        }
    }

    @Test fun mergedCells() {
        val xlsx = Xlsx().sheet("Uno", "<sheetData>${row("<c r=\"A1\"><v>1</v></c><c r=\"B1\"/>")}</sheetData><mergeCells count=\"1\"><mergeCell ref=\"A1:B2\"/></mergeCells>")
        Edited(xlsx.save()).use { e ->
            assertEquals("0!A1", e.work.choose("0!B2").id)
            e.work.type("0!A1", "2")
            assertEquals(row("<c r=\"A1\"><v>2</v></c><c r=\"B1\"/>"), e.cells())
            assertEquals("0!C1", e.work.beside("0!A1", down = false))
            assertEquals("0!A3", e.work.beside("0!A1", down = true))
        }
    }

    @Test fun datesOfBothCalendars() {
        for ((old, days) in listOf(false to 46_016, true to 46_016 - 1462)) {
            val xlsx = one("<c r=\"A1\" s=\"1\"><v>$days</v></c><c r=\"B1\"><v>1</v></c>").apply {
                date1904 = old
                styles = "<cellXfs count=\"2\"><xf/><xf numFmtId=\"14\"/></cellXfs>"
            }
            Edited(xlsx.save()).use { e ->
                assertEquals("25/12/2025", e.work.choose("0!A1").text)
                e.type("A1", "26/12/2025")
                assertEquals(row("<c r=\"A1\" s=\"1\"><v>${days + 1}</v></c><c r=\"B1\"><v>1</v></c>"), e.cells())
                // una cella senza formato prende quello delle date, che qui c'è già
                e.type("B1", "25/12/2025 18:00")
                val styles = Edited.entries(e.saved(first, "xl/styles.xml")).getValue("xl/styles.xml").decodeToString()
                assertTrue(styles, "count=\"3\"><xf/><xf numFmtId=\"14\"/><xf numFmtId=\"22\" applyNumberFormat=\"1\"/>" in styles)
                e.type("B1", "25/12/2025")
                assertTrue("<c r=\"B1\"" in e.text(first, e.saved(first, "xl/styles.xml")))
            }
        }
    }

    @Test fun dependentFormulas() {
        val xlsx = Xlsx().sheet("Uno", "<sheetData>${row("<c r=\"A1\"><v>1</v></c><c r=\"B1\"><f>A1*2</f><v>2</v></c><c r=\"C1\"><f>B1+1</f><v>3</v></c><c r=\"D1\"><f>5+5</f><v>10</v></c><c r=\"E1\"><f>XIRR(A1:A2,A1:A2)</f><v>9</v></c>")}</sheetData>")
            .sheet("Due", "<sheetData>${row("<c r=\"A1\"><f>Uno!A1</f><v>1</v></c><c r=\"B1\"><f>7+0</f><v>7</v></c>")}</sheetData>")
        Edited(xlsx.save()).use { e ->
            assertEquals("=A1*2", e.work.choose("0!B1").text)
            assertEquals(UiText(R.string.officeedit_formula), e.work.choose("0!B1").problem)
            Edited.refused(R.string.officeedit_formula) { e.type("B1", "4") }
            Edited.refused(R.string.officeedit_no_formulas) { e.type("F1", "=A1") }
            e.type("A1", "10")
            val out = e.saved(first, "xl/worksheets/sheet1.xml", book)
            assertEquals(row("<c r=\"A1\"><v>10</v></c><c r=\"B1\"><f>A1*2</f></c><c r=\"C1\"><f>B1+1</f></c><c r=\"D1\"><f>5+5</f><v>10</v></c><c r=\"E1\"><f>XIRR(A1:A2,A1:A2)</f></c>"),
                e.text(first, out).substringAfter("<sheetData>").substringBefore("</sheetData>"))
            assertTrue("<calcPr fullCalcOnLoad=\"1\"/></workbook>" in e.text(book, out))
            assertEquals(mapOf("A1" to "10", "B1" to "20", "C1" to "21", "D1" to "10", "E1" to "="), shown(out))
            assertEquals(mapOf("A1" to "10", "B1" to "7"), shown(out, 1))
            // chi non c'entra con nessuna formula non tocca altro
            e.work.move(back = true)
            e.type("F1", "x")
            assertTrue("F1" in e.text(first))
        }
    }

    @Test fun sharedAndArrayFormulas() {
        val cells = row("<c r=\"A1\"><v>1</v></c><c r=\"B1\"><f t=\"shared\" ref=\"B1:B2\" si=\"0\">A1+1</f><v>2</v></c>") + row("<c r=\"A2\"><v>5</v></c><c r=\"B2\"><f t=\"shared\" si=\"0\"/><v>6</v></c>", 2) +
            row("<c r=\"C3\"><f t=\"array\" ref=\"C3:C4\">A1:A2</f><v>1</v></c>", 3) + row("<c r=\"C4\"><v>5</v></c>", 4)
        Edited(Xlsx().sheet("Uno", "<sheetData>$cells</sheetData>").save()).use { e ->
            assertEquals("=A2+1", e.work.choose("0!B2").text)
            assertEquals(UiText(R.string.officeedit_formula), e.work.choose("0!C4").problem)
            e.type("A2", "8")
            val out = e.saved(first, book)
            val text = e.text(first, out)
            assertTrue("A1+1</f><v>2</v>" in text && "<f t=\"shared\" si=\"0\"/></c>" in text && "<c r=\"C4\"/>" in text.replace("></c>", "/>"))
            assertEquals("9", shown(out)["B2"])
        }
    }

    @Test fun protectedCells() {
        val xlsx = Xlsx().sheet("Uno", "<sheetData>${row("<c r=\"A1\"><v>1</v></c><c r=\"B1\" s=\"1\"><v>1</v></c>")}</sheetData><sheetProtection sheet=\"1\"/>")
        xlsx.styles = "<cellXfs><xf/><xf><protection locked=\"0\"/></xf></cellXfs>"
        Edited(xlsx.save()).use { e ->
            assertEquals(UiText(R.string.officeedit_sheet_protected), e.work.choose("0!A1").problem)
            assertNull(e.work.choose("0!B1").problem)
        }
        val table = Xlsx().sheet("Uno", "<sheetData>${row("<c r=\"A1\" t=\"str\"><v>Nome</v></c><c r=\"B1\"><v>1</v></c>")}</sheetData>", null, Triple("table", "../tables/t.xml", ""))
            .part("xl/tables/t.xml", "<table ref=\"A1:A3\"/>")
        Edited(table.save()).use { e ->
            assertEquals(UiText(R.string.officeedit_table_header), e.work.choose("0!A1").problem)
            assertNull(e.work.choose("0!B1").problem)
            assertNull(e.work.choose("0!A2").problem)
        }
    }

    @Test fun aLargeSheet() {
        val sheet = "<sheetData>${(1..100_000).joinToString("") { r -> row("<c r=\"A$r\"><v>$r</v></c><c r=\"B$r\"><f>A$r*2</f><v>${r * 2}</v></c>", r) }}</sheetData>"
        Edited(Xlsx().sheet("Uno", sheet).save()).use { e ->
            val started = System.nanoTime()
            e.type("A50000", "1")
            val out = e.text(first, e.saved(first, book))
            assertTrue("<c r=\"A50000\"><v>1</v></c><c r=\"B50000\"><f>A50000*2</f></c>" in out)
            assertFalse("<f>A49999*2</f></c>" in out)
            assertTrue("troppo lento", System.nanoTime() - started < 20e9)
        }
    }
}
