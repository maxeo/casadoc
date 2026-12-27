package net.maxeo.casadoc.content

import net.maxeo.casadoc.media.Positions
import net.maxeo.casadoc.view.Readers
import net.maxeo.casadoc.view.UnreadableException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

class ContentTest {
    @get:Rule val temp = TemporaryFolder()

    private val bytes = Random(5).nextBytes(50_000)
    private fun file(b: ByteArray = bytes) = File(temp.root, "a.bin").apply { writeBytes(b) }

    @Test fun samePiecesFromFileAndContent() {
        val hidden = HiddenContent("a", bytes)
        FileContent(file()).input().use { a ->
            for (c in listOf(hidden, BytesContent("a", bytes))) c.input().use { b ->
                val random = Random(9)
                a.seek(0)
                assertEquals(a.length(), b.length())
                repeat(4000) {
                    if (random.nextInt(3) == 0) random.nextInt(bytes.size + 50).toLong().let { a.seek(it); b.seek(it) }
                    val n = random.nextInt(if (random.nextInt(20) == 0) 30_000 else 40)
                    fun read(x: ContentInput) = when (n % 7) {
                        0 -> runCatching { x.readInt() }.getOrElse { "fine" }
                        1 -> x.read()
                        2 -> runCatching { x.readLong() }.getOrElse { "fine" }
                        3 -> runCatching { x.readUnsignedShort() }.getOrElse { "fine" }
                        else -> ByteArray(n).let { b -> x.read(b) to b.toList() }
                    }
                    val ended = a.filePointer + 8 >= bytes.size
                    assertEquals(read(a), read(b))
                    // dopo una lettura finita male il punto non conta
                    if (ended) { a.seek(0); b.seek(0) } else assertEquals(a.filePointer, b.filePointer)
                }
            }
        }
        assertEquals(0, hidden.open.get())
    }

    @Test fun headAndRest() {
        val c = HiddenContent("a", bytes)
        assertArrayEquals(bytes.copyOf(9000), c.head(9000))
        assertArrayEquals(bytes, c.head(60_000))
        assertArrayEquals(bytes, c.readBytes())
        c.input().use {
            it.seek(40_000)
            assertArrayEquals(bytes.copyOfRange(40_000, 50_000), it.rest().readBytes())
            assertThrows(EOFException::class.java) { it.readByte() }
        }
        assertEquals(0, c.open.get())
    }

    @Test fun lockedMeansError() {
        val c = HiddenContent("a", bytes)
        val input = c.input()
        input.read()
        c.lock()
        assertThrows(IOException::class.java) { input.read() }
        assertThrows(IOException::class.java) { c.input() }
        input.close()
        assertEquals(0, c.open.get())
    }

    @Test fun copiesOnlyWhenAllowed() {
        val folder = File(temp.root, "copie")
        val copies = ContentCopies(folder)
        val own = FileContent(file())
        copies.of(own).use { assertSame(own.file, it.file) }
        assertTrue(own.file.isFile)
        assertFalse(folder.exists())

        assertFalse(assertThrows(CopyNeededException::class.java) { copies.of(HiddenContent("a.db", bytes), agreed = true) }.canAsk)
        val asks = HiddenContent("segreto di casa.db", bytes, copies = CopyRule.ASK)
        assertTrue(assertThrows(CopyNeededException::class.java) { copies.of(asks) }.canAsk)
        assertEquals(emptyList<File>(), folder.walk().filter { it.isFile }.toList())
        copies.of(asks, agreed = true).use {
            assertArrayEquals(bytes, it.file.readBytes())
            assertEquals("db", it.file.extension)
            assertFalse("il nome non si scrive", "segreto" in it.file.path)
        }
        assertEquals(emptyList<File>(), folder.walk().filter { it.isFile }.toList())

        val free = HiddenContent("a", bytes, copies = CopyRule.FREE)
        copies.of(free)
        copies.clear()
        assertEquals(emptyList<File>(), folder.walk().filter { it.isFile }.toList())
        // andata male a metà: non resta niente
        free.lock()
        assertThrows(IOException::class.java) { copies.of(free) }
        assertEquals(emptyList<File>(), folder.walk().filter { it.isFile }.toList())
        assertEquals(0, asks.open.get() + free.open.get())
    }

    @Test fun noPositionsWithoutFile() {
        val store = File(temp.root, "posizioni")
        val positions = Positions(store)
        val c = HiddenContent("a.mp3", bytes)
        positions.put(c, 100.0, 1000.0)
        assertEquals(0.0, positions.get(c), 0.0)
        assertFalse(store.exists())
        positions.put(FileContent(file()), 100.0, 1000.0)
        assertEquals(100.0, positions.get(FileContent(file())), 0.0)
    }

    private fun samples(): List<Pair<String, ByteArray>> {
        val folder = File("src/test/resources")
        val epub = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> z.putNextEntry(ZipEntry("x.xml")); z.write(bytes) } }.toByteArray()
        val mail = "From: a@b.it\r\nSubject: x\r\nContent-Type: multipart/mixed; boundary=q\r\n\r\n--q\r\n\r\nciao\r\n--q\r\nContent-Disposition: attachment; filename=a.txt\r\n\r\nx\r\n--q--\r\n".toByteArray()
        return listOf("text/sample.doc", "text/sample.odt", "sheet/tables.sqlite", "officeedit/libreoffice.docx", "officeedit/libreoffice.xlsx").map { it.substringAfterLast('/') to File(folder, it).readBytes() } + listOf(
            "a.epub" to epub, "a.eml" to mail, "a.mbox" to "From x\n".toByteArray() + mail, "a.csv" to "a;b\n1;2\n".repeat(500).toByteArray(), "a.txt" to "ciao\n".repeat(3000).toByteArray(), "a.rtf" to "{\\rtf1 ciao}".toByteArray(),
            "a.stl" to "solid a\nendsolid a\n".toByteArray(), "a.html" to "<p>ciao".toByteArray(), "a.vcf" to "BEGIN:VCARD\r\nFN:Prova\r\nEND:VCARD\r\n".toByteArray(), "a.ttf" to bytes, "a.p7m" to bytes, "a.mobi" to bytes, "a.xls" to bytes, "a.msg" to bytes, "a.glb" to bytes)
    }

    private fun readAll(c: Content) = Readers.open(c, c.name).use { source -> for (i in 0 until minOf(3, source.info.parts.size)) source.html(i) }

    private fun attempt(what: String, action: () -> Unit) = try {
        action()
    } catch (e: IOException) {
        // si legge male: errore pulito
    } catch (e: UnreadableException) {
        // anche questo
    } catch (e: Throwable) {
        throw AssertionError(what, e)
    }

    @Test fun everyChannelIsClosed() {
        val before = File(System.getProperty("java.io.tmpdir")!!).list().orEmpty().toSet()
        for ((name, b) in samples()) for (n in listOf(b.size, b.size / 2, b.size - 1, 40, 0)) {
            val c = HiddenContent(name, b.copyOf(minOf(n, b.size)))
            attempt("$name $n") { readAll(c) }
            assertEquals("$name tagliato a $n", 0, c.open.get())
        }
        assertEquals("file lasciati in giro", emptyList<String>(), File(System.getProperty("java.io.tmpdir")!!).list().orEmpty().filter { it !in before && it.startsWith("signed") })
    }

    @Test fun lockedAfterOpening() {
        for ((name, b) in samples()) {
            val c = HiddenContent(name, b)
            attempt(name) {
                Readers.open(c, name).use { source ->
                    c.lock()
                    for (i in 0 until minOf(3, source.info.parts.size)) source.html(i)
                }
            }
            assertEquals(name, 0, c.open.get())
        }
    }

    /** I lettori prendono i byte da un [Content]: chi apre un percorso da sé non leggerebbe quello che sul disco non c'è. */
    @Test fun readersNeverOpenPaths() {
        val sources = File("src/main/java/net/maxeo/casadoc")
        val found = listOf("view", "photo/decode", "archive").flatMap { File(sources, it).walk().filter { f -> f.extension == "kt" } }.flatMap { f ->
            val path = f.relativeTo(sources).invariantSeparatorsPath
            f.readLines().map { it.substringBefore("//") }.filter { OPENING.containsMatchIn(it) }.map { "$path: ${it.trim()}" }
        }.filter { line -> ALLOWED.none { line.startsWith(it.first) && it.second in line } }
        assertEquals("", found.joinToString("\n"))
    }

    private companion object {
        val OPENING = Regex("""\b(RandomAccessFile|ZipFile|FileInputStream)\(|\bfile\.inputStream\(\)|readOpenFileName""")

        /** Dove si legge un file che c'è per forza, o byte già in memoria. */
        val ALLOWED = listOf("archive/NativeArchive.kt" to "file.file?.let", "archive/Compressor.kt" to "")
    }
}
