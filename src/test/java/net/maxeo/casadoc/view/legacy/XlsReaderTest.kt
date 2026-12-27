package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.cfb.CompoundBuilder
import net.maxeo.casadoc.view.excel.Xlsx
import net.maxeo.casadoc.view.sheet.CellName
import net.maxeo.casadoc.view.sheet.CellRange
import net.maxeo.casadoc.view.sheet.ExcelSamples
import net.maxeo.casadoc.view.sheet.Sheet
import net.maxeo.casadoc.view.sheet.Workbook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.security.MessageDigest
import kotlin.random.Random

class XlsReaderTest {
    private fun file(bytes: ByteArray) = File.createTempFile("vecchio", ".xls").apply { deleteOnExit(); writeBytes(bytes) }

    private fun <T> text(text: String, charset: Charset = Charsets.UTF_8, action: (Workbook) -> T): T = XlsReader.workbook(file(text.toByteArray(charset)), "estratto.xls").use(action)

    private fun Sheet.rows() = (1..lastRow).map { r -> (1..lastColumn).map { cell(r, it)?.text ?: "" } }

    /** Un flusso BIFF8 scritto un record alla volta. */
    private class Biff {
        private val out = ByteArrayOutputStream()
        val size get() = out.size()

        fun record(id: Int, vararg values: Any): Biff {
            val b = ByteBuffer.allocate(9000).order(ByteOrder.LITTLE_ENDIAN)
            for (v in values) when (v) {
                is Int -> b.putShort(v.toShort())
                is Byte -> b.put(v)
                is Long -> b.putInt(v.toInt())
                is Double -> b.putDouble(v)
                is String -> b.put(v.toByteArray(Charsets.ISO_8859_1))
                is ByteArray -> b.put(v)
            }
            out.write(byteArrayOf(id.toByte(), (id shr 8).toByte(), b.position().toByte(), (b.position() shr 8).toByte()))
            out.write(b.array(), 0, b.position())
            return this
        }

        fun bytes(): ByteArray = out.toByteArray()
    }

    private fun globals(start: Int, vararg extra: Pair<Int, Array<Any>>) = Biff().apply {
        record(XlsRecords.BOF, 0x600, 5, 0, 0, 0L, 0L)
        for ((id, values) in extra) record(id, *values)
        record(XlsRecords.BOUNDSHEET, start.toLong(), 0, 1.toByte(), 0.toByte(), "A")
        record(XlsRecords.EOF)
    }

    private fun sheet(vararg records: Pair<Int, Array<Any>>) = Biff().apply {
        record(XlsRecords.BOF, 0x600, 0x10, 0, 0, 0L, 0L)
        for ((id, values) in records) record(id, *values)
        record(XlsRecords.EOF)
    }

    private fun xls(extra: Array<Pair<Int, Array<Any>>>, vararg records: Pair<Int, Array<Any>>): ByteArray = globals(globals(0, *extra).size, *extra).bytes() + sheet(*records).bytes()

    private fun r(id: Int, vararg values: Any) = id to arrayOf(*values)

    @Test fun readsWhatExcelWrites() {
        for (name in listOf("excel8.xls", "protetto.xls", "xml2003.xls")) XlsReader.workbook(ExcelSamples.file(name)).use { ExcelSamples.check(it) }
        XlsReader.workbook(ExcelSamples.file("excel5.xls")).use { ExcelSamples.check(it, old = true) }
        // la stessa cifratura con un'altra password: la prova della chiave, dentro FILEPASS, non torna
        val locked = ExcelSamples.file("protetto.xls").readBytes()
        val at = String(locked, Charsets.ISO_8859_1).indexOf("\u002f\u0000\u00c8\u0000\u0001\u0000")
        locked[at + 200] = (locked[at + 200] + 1).toByte()
        assertEquals("Il file è protetto da una password.", assertThrows(UnreadableException::class.java) { XlsReader.workbook(file(locked)) }.message)
    }

    @Test fun readsEveryKindOfCell() {
        val special = { type: Int, value: Int -> byteArrayOf(type.toByte(), 0, value.toByte(), 0, 0, 0, -1, -1) }
        val bytes = xls(
            arrayOf(r(XlsRecords.DATEMODE, 1), r(XlsRecords.SST, 2L, 2L, 3, 0.toByte(), "ab"), r(XlsRecords.CONTINUE, 1.toByte(), 0x20AC, 2, 8.toByte(), 1, "cd", 0L)),
            r(XlsRecords.LABELSST, 0, 0, 0, 0L), r(XlsRecords.LABELSST, 0, 1, 0, 1L), r(XlsRecords.LABELSST, 0, 2, 0, 99L),
            // interi e decimali accorciati, anche divisi per cento
            r(XlsRecords.MULRK, 1, 0, 0, (-5L shl 2) or 2, 0, (1234L shl 2) or 3, 0, (1.5.toRawBits() ushr 32), 2),
            r(XlsRecords.FORMULA, 2, 0, 0, special(0, 0), 0, 0L, 0), r(0x4BC, 0L), r(XlsRecords.STRING, 2, 0.toByte(), "sì"),
            r(XlsRecords.FORMULA, 2, 1, 0, special(1, 1), 0, 0L, 0), r(XlsRecords.FORMULA, 2, 2, 0, special(2, 42), 0, 0L, 0), r(XlsRecords.FORMULA, 2, 3, 0, 2.25, 0, 0L, 0),
            r(XlsRecords.BOF, 0x600, 0x20, 0, 0, 0L, 0L), r(XlsRecords.NUMBER, 9, 9, 0, 1.0), r(XlsRecords.EOF),
            r(XlsRecords.LABEL, 3, 0, 0, 2, 0.toByte(), "ok"), r(XlsRecords.BOOLERR, 3, 1, 0, 7.toByte(), 1.toByte()),
            r(XlsRecords.MERGEDCELLS, 1, 4, 5, 0, 1), r(XlsRecords.COLINFO, 1, 1, 2560, 0, 1, 0),
        )
        for (f in listOf(file(CompoundBuilder.build("Workbook" to bytes)), file(bytes))) XlsReader.workbook(f).use { book ->
            assertTrue(book.date1904)
            val sheet = book.sheet(0)
            assertEquals(listOf("ab€", "cd", null), (1..3).map { sheet.cell(1, it)?.text })
            assertEquals(listOf(-5.0, 12.34, 1.5), (1..3).map { sheet.cell(2, it)!!.number })
            assertEquals(listOf("sì", "", "#N/A", ""), (1..4).map { sheet.cell(3, it)!!.text })
            assertEquals(listOf(1.0, 2.25), listOf(2, 4).map { sheet.cell(3, it)!!.number })
            assertEquals(listOf("ok", "#DIV/0!"), (1..2).map { sheet.cell(4, it)!!.text })
            assertNull(sheet.cell(10, 10))
            assertEquals(listOf(CellRange(5, 1, 6, 2)), sheet.merges)
        }
    }

    @Test fun decryptsTheOldCipher() {
        fun hash(vararg parts: ByteArray) = MessageDigest.getInstance("MD5").run { parts.forEach(::update); digest() }
        val salt = ByteArray(16) { it.toByte() }
        val short = hash("VelvetSweatshop".toByteArray(Charsets.UTF_16LE)).copyOf(5)
        val base = hash(*Array(32) { if (it % 2 == 0) short else salt }).copyOf(5)
        fun stream(length: Int) = (0..(length / 1024)).map { block ->
            val c = javax.crypto.Cipher.getInstance("RC4")
            c.init(javax.crypto.Cipher.ENCRYPT_MODE, javax.crypto.spec.SecretKeySpec(hash(base, byteArrayOf(block.toByte(), 0, 0, 0)), "RC4"))
            c.update(ByteArray(1024))
        }.reduce(ByteArray::plus)
        val check = ByteArray(16) { (it * 3).toByte() }
        val keys = stream(32)
        val filePass = r(XlsRecords.FILEPASS, 1, 1, 1, salt, (check + hash(check)).mapIndexed { i, b -> (b.toInt() xor keys[i].toInt()).toByte() }.toByteArray())
        val bytes = xls(arrayOf(filePass), *Array(200) { r(XlsRecords.LABEL, it, 0, 0, 7, 0.toByte(), "riga%03d".format(it)) })
        val all = stream(bytes.size)
        var at = 0
        while (at < bytes.size) {
            val id = (bytes[at].toInt() and 255) or (bytes[at + 1].toInt() and 255 shl 8)
            val size = (bytes[at + 2].toInt() and 255) or (bytes[at + 3].toInt() and 255 shl 8)
            if (id != XlsRecords.BOF && id != XlsRecords.FILEPASS) for (i in at + 4 + (if (id == XlsRecords.BOUNDSHEET) 4 else 0) until at + 4 + size) bytes[i] = (bytes[i].toInt() xor all[i].toInt()).toByte()
            at += 4 + size
        }
        XlsReader.workbook(file(CompoundBuilder.build("Workbook" to bytes))).use { book ->
            assertEquals(listOf("A"), book.names)
            for (i in 0 until 200) assertEquals("riga%03d".format(i), book.sheet(0).cell(i + 1, 1)!!.text)
        }
    }

    @Test fun stopsAtTheCellLimit() = XlsReader.workbook(file(xls(emptyArray(), *Array(50) { r(XlsRecords.NUMBER, it, 0, 0, 1.0) })), maxCells = 20).use { book ->
        assertEquals(listOf("Il foglio «A» è molto grande: ci sono solo le prime 20 celle."), book.warnings)
        assertTrue(book.sheet(0).let { it.truncated && it.cellCount in 20..21 })
    }

    @Test fun recognisesOtherFormats() {
        XlsReader.workbook(Xlsx().sheet("Vero", "<sheetData><row><c><v>5</v></c></row></sheetData>").save()).use { assertEquals("Vero", it.names[0]) }
        text("Data\tImporto\n01/02/2026\t1.234,50\n", charset("windows-1252")) { assertEquals(listOf("01/02/2026", "1.234,50"), it.sheet(0).rows()[1]) }
        text("a;b\n1;2") { assertEquals(listOf("a", "b"), it.sheet(0).rows()[0]) }
        assertThrows(UnreadableException::class.java) { text("<html><body></body></html>") {} }
        assertThrows(UnreadableException::class.java) { XlsReader.workbook(file(Random(2).nextBytes(5000))) }
        assertThrows(UnreadableException::class.java) { XlsReader.workbook(file(ByteArray(0))) }
        assertTrue(assertThrows(UnreadableException::class.java) { XlsReader.workbook(file(CompoundBuilder.build("EncryptedPackage" to ByteArray(9)))) }.message!!.contains("password"))
    }

    @Test fun readsHtmlTables() = text(
        """<html xmlns:x="urn:schemas-microsoft-com:office:excel"><head><meta charset=iso-8859-1><style>td { color: red }</style><!--[if gte mso 9]><xml><td>no</td></xml><![endif]--></head>
        <h3>Movimenti di <b>prova</b></h3><table border=1><tr><th colspan=2>Conto</th><th rowspan="2">Saldo</th></tr>
        <tr><td bgcolor="#FFFF00">Citt&agrave; &amp; C&ograve;<td align=center>x &lt; y &euro;&nbsp;</tr>
        <tr><td><a href="https://example.org/?a=1&amp;b=2">vai</a></td><td>1.234,50</td><td>uno<br>due<table><tr><td>a</td><td>b</td></tr></table></td></tr></table>
        <table><tr><td>altra è</table></html>""", Charsets.ISO_8859_1,
    ) { book ->
        val sheet = book.sheet(0)
        assertEquals(listOf("estratto"), book.names)
        assertEquals(
            listOf(listOf("Movimenti di prova"), emptyList(), listOf("Conto", "", "Saldo"), listOf("Città & Cò", "x < y €"), listOf("vai", "1.234,50", "uno\ndue a b"), emptyList(), listOf("altra è")),
            sheet.rows().map { row -> row.dropLastWhile { it.isEmpty() } },
        )
        assertTrue(sheet.cell(3, 1)!!.style.bold)
        assertEquals(listOf("#FFFF00", "center", "right"), listOf(sheet.cell(4, 1)!!.style.fillColor, sheet.cell(4, 2)!!.style.horizontalAlign, sheet.cell(5, 2)!!.style.horizontalAlign))
        assertEquals("https://example.org/?a=1&b=2", sheet.links[CellName.key(5, 1)])
        assertEquals(listOf(CellRange(1, 1, 1, 6), CellRange(3, 1, 3, 2), CellRange(3, 3, 4, 3)), sheet.merges)
    }

    @Test(timeout = 90_000) fun neverFailsOnDamagedFiles() {
        val random = Random(11)
        val samples = listOf("excel8.xls", "excel5.xls", "protetto.xls").map { ExcelSamples.file(it).readBytes() } + CompoundBuilder.build("Workbook" to xls(emptyArray(), r(XlsRecords.NUMBER, 1, 1, 0, 1.0)))
        val html = "<table><tr><td rowspan=2 style='color:red'>a&amp;b</td><td><br></td></tr></table><!-- x --><p>c</p>".toByteArray()
        repeat(240) { round ->
            val good = if (round % 6 == 5) html else samples[round % samples.size]
            val bad = if (round % 5 == 0) good.copyOf(random.nextInt(1, good.size)) else good.copyOf().also { b -> repeat(random.nextInt(1, 80)) { b[random.nextInt(if (round % 2 == 0) minOf(b.size, 6000) else b.size)] = random.nextInt().toByte() } }
            val file = file(bad)
            try {
                XlsReader.workbook(file).use { book -> for (i in book.names.indices) try { book.sheet(i) } catch (_: UnreadableException) {} }
            } catch (_: UnreadableException) {
            }
            file.delete()
        }
    }

    /** Ventimila fogli che cominciano tutti nello stesso punto: contarne le celle non deve costare ventimila letture. */
    @Test(timeout = 10_000) fun manySheetsInTheSamePlace() {
        fun extra(start: Int) = Array(20_000) { r(XlsRecords.BOUNDSHEET, start.toLong(), 0, 1.toByte(), 0.toByte(), "B") }
        val start = globals(0, *extra(0)).size
        val cells = Biff().apply {
            record(XlsRecords.BOF, 0x600, 0x10, 0, 0, 0L, 0L)
            repeat(60_000) { record(XlsRecords.NUMBER, it, 0, 0, 1.0) }
            record(XlsRecords.EOF)
        }
        XlsReader.workbook(file(globals(start, *extra(start)).bytes() + cells.bytes())).use { book -> assertEquals(1.0, book.sheet(0).cell(1, 1)!!.number, 0.0) }
    }

    @Test(timeout = 10_000) fun manyLinksOnTheSameCells() {
        val address = "https://example.org\u0000".toByteArray(Charsets.UTF_16LE)
        val link = r(XlsRecords.HLINK, 0, 200, 0, 200, ByteArray(16), 2L, 1L, 0x79EAC9E0L, ByteArray(12), address.size.toLong(), address)
        XlsReader.workbook(file(xls(emptyArray(), r(XlsRecords.NUMBER, 0, 0, 0, 1.0), *Array(20_000) { link }))).use { book ->
            assertEquals("https://example.org", book.sheet(0).links[net.maxeo.casadoc.view.sheet.CellName.key(201, 201)])
        }
    }
}
