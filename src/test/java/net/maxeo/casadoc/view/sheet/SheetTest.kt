package net.maxeo.casadoc.view.sheet

import net.maxeo.casadoc.view.Box
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetTest {
    private fun sheet(rows: Int = 0, columns: Int = 0, fill: SheetBuilder.() -> Unit = {}) = SheetBuilder().apply { extend(rows, columns); fill() }.build()

    private fun page(sheet: Sheet) = SheetPage(Workbook(listOf("Prova")) { sheet })

    private fun SheetPage.hits(query: String) = (0 until find(query)).map { goTo(it) }.map { (it.top / 20).toInt() + 1 to (it.left / 64).toInt() + 1 }

    // ---------------------------------------------------------------- celle

    @Test fun keepsCellsGivenInAnyOrder() {
        val sheet = sheet {
            number(5, 2, 52.0)
            number(1, 3, 13.0)
            text(5, 1, "prima")
            number(1, 1, 11.0)
            text(5, 1, "dopo")
            number(3, 1, 31.0)
        }
        val found = ArrayList<Pair<Int, Int>>()
        sheet.forEach { row, column, _ -> found += row to column }
        assertEquals(listOf(1 to 1, 1 to 3, 3 to 1, 5 to 1, 5 to 2), found)
        assertEquals("dopo", sheet.cell(5, 1)!!.text)
        assertEquals(13.0, sheet.cell(1, 3)!!.number, 0.0)
        assertNull(sheet.cell(2, 1))
        assertNull(sheet.cell(5, 3))
        assertEquals(5 to 3, sheet.lastRow to sheet.lastColumn)
    }

    @Test fun walksOnlyTheAskedRange() {
        val sheet = sheet { for (r in 1..50 step 7) for (c in 1..9) number(r, c, r * 100.0 + c) }
        val found = ArrayList<Double>()
        sheet.forEach(CellRange(2, 3, 15, 4)) { _, _, i -> found += sheet.cell(i).number }
        assertEquals(listOf(803.0, 804.0, 1503.0, 1504.0), found)
    }

    @Test fun aCellIsWrittenInManyWays() {
        for (text in listOf("B120", "b120", " b 120 ", "\$B\$120", "B120:D125", "d125:b120")) assertEquals(text, CellName.key(120, 2), CellName.typed(text))
        assertEquals(CellName.key(1_300_000, 0), CellName.typed("1300000"))
        for (text in listOf("", "B", "B0", "0", "XFE1", "ABCD1", "B12000000000", "A1:B2:C3", "A1:7", "A1:", "B1')")) assertNull(text, CellName.typed(text))
    }

    @Test fun findsACellByName() {
        val page = page(sheet(100, 30) {
            merge(CellRange(10, 2, 12, 4))
            merge(CellRange(20, 5, 21, 6))
            columnWidth(5, 5, 0.0)
            rowHeight(7, 0.0)
        })
        fun at(name: String) = page.locate(name)?.let { listOf(it.name, it.box.left.toInt(), it.box.top.toInt(), it.box.width.toInt(), it.box.height.toInt()) }
        assertEquals(listOf("C3", 128, 40, 64, 20), at("c3"))
        assertEquals(listOf("A30", 0, 560, 64, 20), at("30"))
        // dentro una cella unita si va alla sua prima cella; se quella è nascosta, alla prima che si vede
        assertEquals(listOf("B10", 64, 160, 192, 60), at("D12"))
        assertEquals(listOf("F20", 256, 360, 64, 40), at("E20"))
        for (hidden in listOf("E3", "B7", "7")) assertEquals(hidden, 0.0, page.locate(hidden)!!.box.run { width * height }, 0.0)
        for (outside in listOf("A101", "AE1", "101", "boh")) assertNull(outside, page.locate(outside))
        assertTrue("data-at=\"B10\"" in page.window(Box(0.0, 160.0, 400.0, 400.0), "")!!.html)
    }

    // ---------------------------------------------------------------- misure

    @Test fun smallSheetsFillTheView() {
        val g = SheetGeometry(sheet(10, 7))
        assertEquals(SheetGeometry.BASE_ROWS to SheetGeometry.BASE_COLUMNS, g.totalRows to g.totalColumns)
        val big = SheetGeometry(sheet(1000, 50))
        assertEquals(listOf(0L, 200L, 20_000L, 320L, 3200L), listOf(big.rowTop(1), big.rowTop(11), big.totalHeight, big.columnLeft(6), big.totalWidth))
    }

    @Test fun tallAndHiddenRowsShiftTheOthers() {
        val g = SheetGeometry(sheet(1000, 50) {
            rowHeight(5, 0.0)
            rowHeight(3, 50.0)
            rowHeight(8, 20.0)
        })
        assertEquals(listOf(40L, 90L, 110L, 110L, 130L), (3..7).map(g::rowTop))
        assertEquals(0, g.rowHeight(5))
    }

    @Test fun findsTheRowAndColumnUnderAPoint() {
        val g = SheetGeometry(sheet(5000, 200) {
            for ((row, height) in listOf(10 to 80.0, 4000 to 3.0, 7 to 0.0, 4001 to 0.0)) rowHeight(row, height)
            columnWidth(3, 5, 120.0)
            columnWidth(8, 8, 0.0)
        })
        for (row in 1..5000) if (g.rowHeight(row) > 0) {
            assertEquals(row, g.rowAt(g.rowTop(row).toDouble()))
            assertEquals(row, g.rowAt(g.rowTop(row) + g.rowHeight(row) - 0.5))
        }
        for (c in 1..200) if (g.columnWidth(c) > 0) {
            assertEquals(c, g.columnAt(g.columnLeft(c).toDouble()))
            assertEquals(c, g.columnAt(g.columnLeft(c) + g.columnWidth(c) - 0.5))
        }
        assertEquals(listOf(1, 5000, 1, 200), listOf(g.rowAt(-100.0), g.rowAt(1e12), g.columnAt(-5.0), g.columnAt(1e9)))
    }

    // ---------------------------------------------------------------- pezzo disegnato

    private fun window(sheet: Sheet, area: CellRange, max: Int = 4000) = GridWindow(sheet, SheetGeometry(sheet), area, max)

    @Test fun drawsNoMoreCellsThanAllowed() {
        val w = window(sheet(12_000, 160), CellRange(1, 1, 12_000, 160))
        assertEquals(GridWindow.MAX_COLUMNS, w.columns.size)
        assertTrue(w.rows.size * w.columns.size <= 4000)
    }

    @Test fun skipsHiddenRowsAndColumns() {
        val w = window(sheet(100, 50) { rowHeight(2, 0.0); columnWidth(2, 2, 0.0) }, CellRange(1, 1, 10, 10))
        assertEquals(listOf(1, 3, 4) to listOf(1, 3, 4), w.rows.take(3) to w.columns.take(3))
    }

    @Test fun cutsMergedCellsAtTheEdge() {
        val w = window(sheet(100, 50) { merge(CellRange(1, 1, 3, 3)); merge(CellRange(4, 4, 5, 5)) }, CellRange(3, 3, 20, 20))
        val cut = w.spans.getValue(CellName.key(3, 3))
        assertEquals(listOf(1, 1, 1, 1), listOf(cut.rows, cut.columns, cut.row, cut.column))
        assertTrue(CellName.key(5, 5) in w.covered)
        assertTrue(CellName.key(3, 3) !in w.covered && CellName.key(4, 4) !in w.covered)
    }

    @Test fun redrawsOnlyWhenSomethingChanges() {
        val page = page(sheet(500, 40) { text(1, 1, "ab"); text(2, 1, "ba") })
        val view = Box(0.0, 0.0, 400.0, 400.0)
        val first = page.window(view, "")!!
        assertNull(page.window(view, first.range))
        assertNull(page.window(Box(0.0, 5.0, 400.0, 400.0), first.range))
        page.find("ab")
        page.goTo(0)
        val found = page.window(view, first.range)!!
        assertTrue(found.html.contains("<mark class=\"sky-xlsx-hit sky-xlsx-hit-active\">ab</mark>"))
        page.find("ba")
        page.goTo(0)
        assertNotEquals(found.range, page.window(view, found.range)?.range ?: found.range)
    }

    // ---------------------------------------------------------------- tabelle

    @Test fun stripesCountOnlyVisibleRows() {
        val table = Table(CellRange(1, 1, 5, 3), TableStyle(firstRowStripe = StylePart(fill = "#EEEEEE")), rowStripes = true)
        val sheet = sheet { tables += table; extend(5, 3); rowHeight(3, 0.0) }
        val format = TableFormat(sheet, SheetGeometry(sheet))
        assertEquals(listOf("background-color:#EEEEEE;", "", "background-color:#EEEEEE;", ""), listOf(2, 4, 5, 6).map { format.css(it, 1) })
    }

    // ---------------------------------------------------------------- ricerca

    private val names = sheet {
        text(1, 5, "rossi")
        number(3, 1, 1250.0)
        text(3, 2, "Mario Rossi")
        text(9, 1, "ROSSINI")
    }

    @Test fun searchesInReadingOrderIgnoringCase() {
        val page = page(names)
        assertEquals(listOf(1 to 5, 3 to 2, 9 to 1), page.hits(" ROSSI "))
        assertEquals(listOf(3 to 1), page.hits("125"))
        assertEquals(0, page.find("  "))
    }

    @Test fun searchSkipsHiddenRowsAndStopsAtTheLimit() {
        assertEquals(1, page(sheet { text(1, 1, "x"); text(2, 1, "x"); rowHeight(1, 0.0) }).find("x"))
        assertEquals(10_000, page(sheet { for (r in 1..10_005) text(r, 1, "x") }).find("x"))
    }

    @Test fun marksWhatItFinds() {
        assertEquals(listOf(1, 3), TextMatcher("an").offsets("banana"))
        assertEquals(listOf(0, 2), TextMatcher("aa").offsets("aaaaa"))
        assertEquals("Mario <mark class=\"sky-xlsx-hit\">Rossi</mark>ni", TextMatcher("ROSSI").markup("Mario Rossini", -1))
        assertEquals("b<mark class=\"sky-xlsx-hit\">an</mark><mark class=\"sky-xlsx-hit sky-xlsx-hit-active\">an</mark>a", TextMatcher("an").markup("banana", 1))
        assertEquals("&lt;b&gt;<mark class=\"sky-xlsx-hit\">a &amp;</mark> b&lt;/b&gt;", TextMatcher("a &").markup("<b>a & b</b>", -1))
    }
}
