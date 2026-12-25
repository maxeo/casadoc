package net.maxeo.casadoc.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class CsvTableTest {
    private fun parse(raw: String, separator: Char = ';') = CsvTable.parse(raw, separator)!!
    private fun rows(t: CsvTable) = (0 until t.rowCount).map { r -> (0 until t.columnCount).map { t[r, it] } }

    @Test fun untouchedFileIsIdentical() {
        val files = listOf(
            "a;b\n1;2\n", "a;b\r\n1;2", "a;\n;b\n", "\n\n", "a\n\nb\n", ";;\n", "a;b;c\nd\n",
            "\"a;b\";\"disse \"\"ciao\"\"\"\r\n\"due\nrighe\";x\r\n", "\"inutili\";semplice\n", "\"ab\"cd;e\n", "\"mai chiuse;b\nc;d\n", "5\" di tubo;b\n",
            "sep=;\r\na;b\r\n", "a;b\r\nc;d\ne;f\r",
        )
        for (raw in files) assertEquals(raw, parse(raw).text())
        assertEquals("a\t\"b\tc\"\n", parse("a\t\"b\tc\"\n", '\t').text())
        assertEquals("1,5;2\n", parse("1,5;2\n").text())
    }

    @Test fun cellsAreReadLikeTheViewer() {
        assertEquals(listOf(listOf("a;b", "disse \"ciao\""), listOf("due\nrighe", "x")), rows(parse("\"a;b\";\"disse \"\"ciao\"\"\"\r\n\"due\nrighe\";x\r\n")))
        assertEquals(listOf(listOf("\"mai chiuse", "b"), listOf("c", "d")), rows(parse("\"mai chiuse;b\nc;d")))
        assertEquals(listOf(listOf("a", "b")), rows(parse("sep=;\na;b\n")))
        assertEquals(listOf(listOf("a", "")), rows(parse("a;")))
    }

    @Test fun writtenCellsAreQuotedOnlyIfNeeded() {
        val t = parse("a;\"b\"\r\nc;d\r\n")
        assertEquals("x;\"b\"\r\nc;d\r\n", t.set(0, 0, "x").text())
        assertEquals("a;\"x\"\r\nc;d\r\n", t.set(0, 1, "x").text())
        assertEquals("a;\"b\"\r\n\"c;1\";d\r\n", t.set(1, 0, "c;1").text())
        for (hard in listOf("con; separatore", "con \"virgolette\"", "\"", "due\nrighe", " spazi ", "a,b", "")) {
            val again = parse(t.set(1, 1, hard).text())
            assertEquals(hard, again[1, 1])
            assertEquals("c", again[1, 0])
            assertEquals(2, again.rowCount)
        }
        // una riga corta si allunga quanto serve
        assertEquals("a;b;c\nd;;x\n", parse("a;b;c\nd\n").set(1, 2, "x").text())
    }

    @Test fun rowsAndColumns() {
        val t = parse("a;b\r\nc;d")
        assertEquals("a;b\r\nc;d\r\n;", t.insertRow(2).text())
        assertEquals("a;b\r\n;\r\nc;d", t.insertRow(1).text())
        assertEquals("a;b", t.deleteRow(1).text())
        assertEquals("c;d", t.deleteRow(0).text())
        assertEquals(";a;b\r\n;c;d", t.insertColumn(0).text())
        assertEquals("a;b;\r\nc;d;", t.insertColumn(2).text())
        assertEquals("b\r\nd", t.deleteColumn(0).text())
        assertEquals("", t.deleteColumn(0).deleteColumn(0).text())
        assertEquals(1, t.deleteRow(0).deleteRow(0).insertColumn(0).rowCount)
        // le righe corte e quelle vuote non si riempiono
        assertEquals("a;b;\nc\n\n", parse("a;b\nc\n\n").insertColumn(2).text())
        assertEquals("a\nc\n\n", parse("a;b\nc\n\n").deleteColumn(1).text())
    }

    @Test fun newTableWritesOnlyWhatIsFilled() {
        val t = CsvTable.empty(';')
        assertEquals("", t.text())
        assertEquals("x\n", t.set(0, 0, "x").text())
        assertEquals(";\n;x\n", t.set(1, 1, "x").text())
        assertEquals("", t.set(1, 1, "x").set(1, 1, "").text())
    }

    @Test fun tooBigForTheGrid() {
        assertNull(CsvTable.parse("a;b\n".repeat(CsvTable.MAX_CELLS / 2 + 1), ';'))
        assertNull(CsvTable.parse(";".repeat(CsvTable.MAX_COLUMNS), ';'))
        assertNotNull(CsvTable.parse("a;b\n".repeat(CsvTable.MAX_CELLS / 2), ';'))
    }

    @Test fun separators() {
        fun of(text: String, extension: String) = File.createTempFile("tabella", ".$extension").let { f ->
            try {
                f.writeText(text)
                CsvTable.separatorOf(f, extension)
            } finally {
                f.delete()
            }
        }
        assertEquals(',', of("a,b\n1,2\n", "csv"))
        assertEquals(';', of("a;b\n1,5;2\n", "csv"))
        assertEquals('\t', of("a\tb\n1\t2\n", "csv"))
        assertEquals('|', of("sep=|\na|b\n", "csv"))
        // una colonna sola, o niente
        assertEquals(';', of("a\nb\n", "csv"))
        assertEquals(';', of("", "csv"))
        assertEquals('\t', of("", "tsv"))
        assertNull(of("a   b\nc   d\n", "ssv"))
    }

    @Test fun columnNames() = assertEquals(listOf("A", "Z", "AA", "AZ", "BA", "CV"), listOf(0, 25, 26, 51, 52, 99).map(CsvTable::columnName))
}
