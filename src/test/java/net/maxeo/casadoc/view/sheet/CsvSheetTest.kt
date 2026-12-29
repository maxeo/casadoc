package net.maxeo.casadoc.view.sheet

import net.maxeo.casadoc.content.HiddenContent
import net.maxeo.casadoc.content.MemoryBudget
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.Reader
import net.maxeo.casadoc.view.Box
import net.maxeo.casadoc.view.UnreadableException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.Charset
import kotlin.random.Random

class CsvSheetTest {
    private fun file(bytes: ByteArray) = File.createTempFile("righe", ".csv").apply { deleteOnExit(); writeBytes(bytes) }

    private fun <T> read(text: String, name: String = "a.csv", charset: Charset = Charsets.UTF_8, piece: Int = 1000, action: (Workbook) -> T): T =
        CsvSheet.workbook(file(text.toByteArray(charset)), name, piece).use(action)

    private fun Sheet.rows() = (1..lastRow).map { r -> (1..lastColumn).map { cell(r, it)?.text ?: "" } }

    private fun rows(text: String, name: String = "a.csv", charset: Charset = Charsets.UTF_8) = read(text, name, charset) { it.sheet(0).rows() }

    @Test fun findsTheSeparator() {
        val expected = listOf(listOf("a", "1"), listOf("b", "2"))
        for ((mark, name) in listOf(";" to "x.csv", "," to "x.csv", "\t" to "x.tsv", "|" to "x.psv", ";" to "x.ssv", "   " to "x.ssv")) assertEquals(expected, rows("a${mark}1\nb${mark}2\n", name))
        // la virgola dei decimali non inganna
        assertEquals(listOf("1,5", "2,5"), rows("1,5;2,5\n3,5;4,5")[0])
        assertEquals(listOf("a,b", "c"), rows("sep=|\r\na,b|c\r\n")[0])
        assertEquals(listOf(listOf("una riga"), listOf("due righe")), rows("una riga\ndue righe"))
    }

    @Test fun followsQuotes() {
        assertEquals(listOf(listOf("a;\"b\"\nc", "d"), listOf("", "e")), rows("\"a;\"\"b\"\"\nc\";d;\r\n;e;"))
        assertEquals(listOf(listOf("1", "2"), listOf("\"mai chiuse", "3"), listOf("4", "5")), rows("1;2\n\"mai chiuse;3\n4;5"))
        assertEquals(listOf(listOf("a", "b"), listOf("", ""), listOf("c", "d")), rows("a;b\r\rc;d"))
    }

    @Test fun readsEveryEncoding() {
        val expected = listOf(listOf("perché", "€"), listOf("città", "1"))
        val text = "perché;€\ncittà;1"
        for (c in listOf("UTF-8", "windows-1252", "UTF-16")) assertEquals(c, expected, rows(text, charset = charset(c)))
        for (c in listOf("UTF-8", "UTF-16LE", "UTF-16BE")) assertEquals(c, expected, rows("\uFEFF$text", charset = charset(c)))
    }

    @Test fun alignsNumbersAndShowsThemAsWritten() {
        for (n in listOf("1.234,56", "1,234.56", "12", "-3,5", "€ 12,00", "1.234.567", "50%", "1.5E+10", "+7", "0,5", "1234,5")) assertTrue(n, PlainCells.isNumber(n))
        for (n in listOf("", "-", "00123", "12.03.2024", "1.23,4,5", "12a", "3331234567890123", "1/2", "12345.678.901", "1.2.3", "5.")) assertFalse(n, PlainCells.isNumber(n))
        read("Nome;Importo\nMario;1.234,50\nLucia;-7") { book ->
            val sheet = book.sheet(0)
            assertTrue(sheet.cell(1, 2)!!.style.bold)
            assertEquals("1.234,50", sheet.cell(2, 2)!!.text)
            assertEquals("right", sheet.cell(2, 2)!!.style.horizontalAlign)
            assertFalse(sheet.cell(2, 1)!!.style.bold)
        }
        read("Mario;Rossi\nLucia;Bianchi") { assertFalse(it.sheet(0).cell(1, 1)!!.style.bold) }
    }

    @Test fun splitsBigFilesWithoutLosingRows() {
        val text = "Nome;Numero\n" + (1..1000).joinToString("\n") { "\"riga\n$it\";$it" }
        read(text, piece = 300) { book ->
            assertEquals("Righe 1–150", book.names[0])
            assertEquals("Righe 901–1.001", book.names.last())
            val found = book.names.indices.flatMap { p -> book.sheet(p).let { s -> assertEquals("Nome", s.cell(1, 1)!!.text); (2..s.lastRow).map { s.cell(it, 2)!!.text.toInt() } } }
            assertEquals((1..1000).toList(), found)
            assertEquals(1, book.warnings.size)
        }
    }

    // il contenuto senza file è quello della Cassaforte: i pezzi si contano allo stesso modo
    @Test fun splitsInSmallerPartsWithLessMemory() {
        val before = MemoryBudget.heapMb
        val bytes = "a;b;c;d\n".repeat(150_000).toByteArray()
        fun parts(heap: Int): Pair<Int, Int> {
            MemoryBudget.heapMb = heap
            val onDisk = CsvSheet.workbook(file(bytes), "a.csv").use { it.names.size }
            val hidden = CsvSheet.workbook(HiddenContent("a.csv", bytes), "a.csv").use { it.names.size }
            return onDisk to hidden
        }
        try {
            assertEquals(1 to 1, parts(256))
            assertEquals(2 to 2, parts(192))
            assertEquals(3 to 3, parts(128))
        } finally {
            MemoryBudget.heapMb = before
        }
    }

    @Test fun rowNumbersGoOnInTheNextPiece() {
        fun check(text: String, heading: Boolean) = read(text, piece = 300) { book ->
            SheetPage(book).use { page ->
                val names = book.names
                // «Righe 151–300»: con l'intestazione ripetuta sopra, che resta la riga 1
                assertEquals("Righe 151–300", names[1])
                page.select(1)
                val html = page.window(Box(0.0, 0.0, 400.0, 400.0), "")!!.html
                assertTrue("data-at=\"A151\"" in html && "data-at=\"A152\"" in html)
                assertEquals(heading, "data-at=\"A1\"" in html)
                assertEquals(if (heading) 20.0 else 0.0, page.locate("B151")!!.box.top, 0.0)
                assertEquals(heading, page.locate("1") != null)
                assertNull(page.locate("150"))
                assertNull(page.locate("301"))
            }
        }
        check("codice;nome\n" + (1..999).joinToString("") { "$it;voce\n" }, true)
        check((1..1000).joinToString("") { "voce;altra\n" }, false)
    }

    @Test fun cutsHugeCells() {
        assertEquals(PlainCells.MAX_TEXT, rows("a;" + "x".repeat(200_000) + "\nb;c")[0][1].length)
        // virgolette aperte e mai chiuse in un file lungo
        assertEquals(400_001, read("\"a;b\n" + "c;d\n".repeat(400_000), piece = 2_000_000) { it.sheet(0).lastRow })
    }

    @Test fun neverFailsOnNoise() {
        val random = Random(3)
        repeat(300) { n ->
            val bytes = ByteArray(random.nextInt(1, 3000)) { "\";,\n\r\t a1\u00e8\u0000".random(random).code.toByte() }
            if (n % 3 == 0) { bytes[0] = -1; bytes[bytes.size - 1] = -2; if (bytes.size > 1) bytes[1] = -2 }
            try {
                CsvSheet.workbook(file(bytes), "a.csv", 50).use { book -> for (i in book.names.indices) book.sheet(i) }
            } catch (_: UnreadableException) {
            }
        }
    }

    @Test fun belongsToTheGrid() {
        assertEquals(Reader.CSV, FileTypes.readerOf("a.TSV"))
        assertEquals("text/csv", FileTypes.mimeOf("a.csv"))
        assertEquals(FileKind.OTHER, FileTypes.kindOf(ByteArray(10), "a.csv"))
        assertThrows(UnreadableException::class.java) { CsvSheet.workbook(file(ByteArray(0)), "a.csv") }
    }
}
