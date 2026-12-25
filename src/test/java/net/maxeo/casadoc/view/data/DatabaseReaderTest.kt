package net.maxeo.casadoc.view.data

import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.sheet.Sheet
import net.maxeo.casadoc.view.sheet.Workbook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/** I database di prova li crea src/test/resources/sheet/databases.py. */
class DatabaseReaderTest {
    private fun sample(name: String): File {
        val folder = File.createTempFile("database", "").apply { delete(); mkdirs(); deleteOnExit() }
        for (n in listOf(name, "$name-wal")) javaClass.getResourceAsStream("/sheet/$n")?.use { s -> File(folder, n).apply { deleteOnExit() }.outputStream().use { s.copyTo(it) } }
        return File(folder, name)
    }

    private fun Sheet.row(row: Int) = (1..lastColumn).map { c -> cell(row, c)?.let { if (it.text.isEmpty()) it.number else it.text } }

    private fun Workbook.named(name: String) = sheet(names.indexOf(name))

    @Test fun listsTables() = DatabaseReader.workbook(sample("tables.sqlite")).use { book ->
        assertEquals(listOf("Tabelle", "Piante di casa", "chiavi", "calcoli", "vuota"), book.names)
        assertEquals(emptyList<String>(), book.warnings)
        val list = book.sheet(0)
        assertEquals(listOf("Nome", "Righe", "Comando di creazione"), list.row(1))
        assertEquals(listOf("Piante di casa", 592.0), list.row(2).take(2))
        assertTrue(list.cell(2, 3)!!.text.startsWith("CREATE TABLE"))
        assertEquals(listOf("alte", "vista"), list.row(6).take(2))
    }

    @Test fun readsRowsAcrossPages() = DatabaseReader.workbook(sample("tables.sqlite")).use { book ->
        val sheet = book.named("Piante di casa")
        assertEquals(listOf("id", "nome", "altezza", "foto", "peso", "vaso"), sheet.row(1))
        assertEquals(listOf(-7.0, "Nuova", null, null, null, "latta"), sheet.row(2))
        // la colonna aggiunta dopo ha il suo valore solito, e l'identificativo è il numero della riga
        assertEquals(listOf(1.0, "Pianta 1 è verde", 0.25, null, 1.0, "coccio"), sheet.row(3))
        assertEquals("(250 byte)", sheet.cell(492, 4)!!.text)
        assertEquals(593, sheet.lastRow)
        val last = sheet.row(593)
        assertEquals("à".repeat(3000) + "fine", last[1])
        assertEquals("9007199254740993", last[4])
    }

    @Test fun readsTablesWithoutRowIdAndGeneratedColumns() = DatabaseReader.workbook(sample("tables.sqlite")).use { book ->
        val keys = book.named("chiavi")
        assertEquals(301, keys.lastRow)
        for (i in 0 until 300) assertEquals(listOf("v$i", i.toDouble(), "b%03d".format(i)), keys.row(i + 2))
        assertEquals(listOf(5.0, "(calcolata)", 15.0, "cinque"), book.named("calcoli").row(2))
        assertEquals(1, book.named("vuota").lastRow)
    }

    @Test fun splitsBigTables() = DatabaseReader.workbook(sample("tables.sqlite"), pieceCells = 1200).use { book ->
        val pieces = book.names.withIndex().filter { it.value.startsWith("Piante") }.map { it.index }
        assertTrue(pieces.size > 2)
        assertEquals(592, pieces.sumOf { book.sheet(it).lastRow - 1 })
        assertTrue(pieces.all { book.sheet(it).lastRow <= 201 && book.sheet(it).cell(1, 1)!!.text == "id" })
        assertTrue(book.names[pieces[0]].startsWith("Piante di casa 1–"))
        // la riga 1 è sempre l'intestazione, le altre continuano da un pezzo all'altro
        val (first, second) = book.sheet(pieces[0]) to book.sheet(pieces[1])
        assertEquals(listOf(1, 2, first.lastRow), listOf(1, 2, first.lastRow).map(first::rowNumber))
        assertEquals(listOf(1, first.lastRow + 1), listOf(1, 2).map(second::rowNumber))
    }

    @Test fun stopsAtThePageLimit() = DatabaseReader.workbook(sample("tables.sqlite"), maxPages = 20).use { book ->
        assertTrue(book.warnings.toString(), book.warnings.any { it.startsWith("La tabella «Piante di casa» è molto grande") })
        assertTrue(book.sheet(1).lastRow in 2..500)
    }

    @Test fun readsEveryEncodingAndTheLog() {
        for (name in listOf("utf16le.sqlite", "utf16be.sqlite")) DatabaseReader.workbook(sample(name)).use { assertEquals("Forlì", it.named("città").cell(2, 1)!!.text) }
        val live = sample("wal.sqlite")
        DatabaseReader.workbook(live).use { book -> assertEquals(listOf("cambiata", "solo nel registro"), (2..3).map { book.sheet(1).cell(it, 1)!!.text }) }
        // un registro tagliato vale fino all'ultima modifica intera
        File(live.path + "-wal").run { writeBytes(readBytes().copyOf(32 + 1048 + 500)) }
        DatabaseReader.workbook(live).use { book -> assertEquals("cambiata", book.sheet(1).cell(2, 1)!!.text); assertNull(book.sheet(1).cell(3, 1)) }
    }

    @Test fun understandsCreationCommands() {
        val t = SqliteTable.parse("create table [a b](`x``y` integer default -3, \"k\" text /* , */ collate nocase, primary key(\"k\" desc, `x``y`)) without rowid, strict")!!
        assertEquals(listOf("x`y", "k"), t.columns.map { it.name })
        assertEquals(-3L, t.columns[0].default)
        assertEquals(listOf(1L, "chiave"), t.arrange(9, listOf("chiave", 1L)).toList())
        assertEquals(listOf<Any?>(9L), SqliteTable.parse("CREATE TABLE t(a INTEGER, PRIMARY KEY(a DESC))")!!.arrange(9, listOf(null)).toList())
        assertEquals(listOf<Any?>(null), SqliteTable.parse("CREATE TABLE t(a INTEGER PRIMARY KEY DESC)")!!.arrange(9, listOf(null)).toList())
        assertNull(SqliteTable.parse("CREATE TABLE"))
    }

    @Test fun refusesWhatIsNotADatabase() {
        val file = File.createTempFile("cifrato", ".db").apply { deleteOnExit(); writeBytes(Random(1).nextBytes(4096)) }
        assertTrue(assertThrows(UnreadableException::class.java) { DatabaseReader.workbook(file) }.message!!.contains("cifrato"))
        file.writeBytes(ByteArray(0))
        assertThrows(UnreadableException::class.java) { DatabaseReader.workbook(file) }
    }

    @Test(timeout = 5000) fun survivesLoops() {
        val file = sample("tables.sqlite")
        val good = file.readBytes()
        val root = DatabaseReader.workbook(file).use { SqliteFile.open(file).use { d -> (1..d.pageCount).first { p -> d.page(p)[if (p == 1) 100 else 0].toInt() == 5 && p > 1 } } }
        // un nodo che ha sé stesso come ultimo figlio
        val bad = good.copyOf()
        val at = (root - 1) * 512 + 8
        for (i in 0..3) bad[at + i] = (root shr (24 - i * 8)).toByte()
        file.writeBytes(bad)
        DatabaseReader.workbook(file).use { book -> for (i in book.names.indices) runCatching { book.sheet(i) }.exceptionOrNull()?.let { assertTrue("$it", it is UnreadableException) } }
    }

    @Test(timeout = 60_000) fun neverFailsOnDamagedFiles() {
        val file = sample("tables.sqlite")
        val good = file.readBytes()
        val random = Random(7)
        repeat(400) { round ->
            val bad = if (round % 4 == 0) good.copyOf(random.nextInt(good.size)) else good.copyOf().also { b -> repeat(random.nextInt(1, 60)) { b[if (round % 2 == 0) random.nextInt(b.size) else random.nextInt(4096)] = random.nextInt().toByte() } }
            file.writeBytes(bad)
            try {
                DatabaseReader.workbook(file).use { book -> for (i in book.names.indices) try { book.sheet(i) } catch (_: UnreadableException) {} }
            } catch (_: UnreadableException) {
            }
        }
    }
}
