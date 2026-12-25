package net.maxeo.casadoc.view.sheet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.io.File
import java.util.zip.ZipInputStream

/** La stessa cartella inventata salvata da Excel in più formati (src/test/resources/sheet/excel.zip): i lettori devono dire tutti le stesse cose. */
object ExcelSamples {
    fun file(name: String): File {
        ZipInputStream(javaClass.getResourceAsStream("/sheet/excel.zip")!!).use { zip ->
            while (zip.nextEntry.name != name) Unit
            return File.createTempFile("excel", "." + name.substringAfterLast('.')).apply { deleteOnExit() }.also { f -> f.outputStream().use { zip.copyTo(it) } }
        }
    }

    /** Controlla valori e aspetto; [old] per Excel 5, che non ha rientri, collegamenti e celle unite. */
    fun check(book: Workbook, old: Boolean = false) {
        assertEquals(2, book.names.size)
        assertEquals("Tanti", book.names[1])
        assertEquals(listOf("Un foglio nascosto non è mostrato."), book.warnings)
        val sheet = book.sheet(0)
        fun number(row: Int, column: Int) = sheet.cell(row, column)!!.also { assertEquals(CellKind.NUMBER, it.kind) }.number
        assertEquals(listOf("Voce", "Importo", "Data", "Quota"), (1..4).map { sheet.cell(2, it)!!.text })
        assertEquals("Perché €", sheet.cell(4, 1)!!.text)
        assertEquals(listOf(1234.5, 45000.0, 0.125), (2..4).map { number(3, it) })
        assertEquals(45000.75, number(4, 3), 1e-9)
        assertEquals(1227.25, number(5, 2), 0.0)
        assertEquals("#DIV/0!", sheet.cell(5, 3)!!.also { assertEquals(CellKind.ERROR, it.kind) }.text)
        assertEquals(CellKind.BOOLEAN, sheet.cell(5, 4)!!.kind)
        assertEquals("testo Luce", sheet.cell(6, 1)!!.text)
        assertEquals(1.5, number(6, 2), 1e-9)
        assertEquals(1.7e12, number(14, 1), 0.0)

        val title = sheet.cell(2, 1)!!.style
        assertTrue(title.bold)
        assertEquals("#FFFFFF", title.fontColor)
        assertEquals(if (old) "#0066CC" else "#0070C0", title.fillColor)
        assertTrue(title.borderBottom!!.endsWith("px solid #000000"))
        assertTrue(sheet.cell(7, 1)!!.style.wrap)
        assertEquals("right", sheet.cell(7, 2)!!.style.horizontalAlign)
        sheet.cell(7, 4)!!.style.let { assertTrue(it.italic && it.underline && it.strike) }
        assertEquals(mapOf(CellName.key(9, 2) to "Una nota"), sheet.notes.mapValues { it.value.substringAfter(":").trim() })
        val geometry = SheetGeometry(sheet)
        assertEquals(listOf(0, 32), listOf(geometry.rowHeight(8), geometry.rowHeight(2)))
        assertEquals(listOf(159, 0, 64), listOf(1, 5, 6).map(geometry::columnWidth))
        if (!old) {
            assertEquals(setOf(CellRange(1, 1, 1, 4), CellRange(11, 2, 12, 3)), sheet.merges.toSet())
            assertEquals("https://example.org/pagina", sheet.links[CellName.key(9, 1)])
            assertEquals(2, sheet.cell(7, 3)!!.style.indent)
        }
        // testi lunghi a uno e a due byte, che negli xls passano da un record all'altro
        val many = book.sheet(1)
        for (i in 0 until 60) assertEquals("testo distinto numero $i " + (if (i % 2 == 0) "à" else "€").repeat(150 + i % 30), many.cell(i + 1, 1)!!.text)
        assertEquals(59.0 / 4, many.cell(60, 3)!!.number, 0.0)
    }
}
