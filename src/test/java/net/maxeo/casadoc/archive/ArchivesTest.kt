package net.maxeo.casadoc.archive

import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.CasadocException
import org.junit.Assert.assertArrayEquals
import net.maxeo.casadoc.view.ooxml.mismatched
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.Charset
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** La parte degli archivi che non dipende da libarchive; il resto è in src/androidTest. */
class ArchivesTest {
    @get:Rule val temp = TemporaryFolder()

    private fun zip(vararg names: String, charset: Charset = Charsets.UTF_8) = File(temp.root, "a.zip").also { file ->
        ZipOutputStream(file.outputStream(), charset).use { out ->
            for (name in names) {
                out.putNextEntry(ZipEntry(name))
                if (!name.endsWith('/')) out.write(name.toByteArray())
            }
        }
    }

    private fun tree(folder: File) = folder.walkTopDown().filter { it != folder }.map { it.relativeTo(folder).invariantSeparatorsPath + if (it.isDirectory) "/" else "" }.sorted().toList()

    @Test fun folders() {
        Archives.open(zip("b.txt", "Foto/uno.jpg", "Foto/mare/due.jpg", "../../fuori.txt", "__MACOSX/x", "vuota/")).use { a ->
            assertEquals(listOf("Foto" to 2, "vuota" to 0, "b.txt" to 1, "fuori.txt" to 1), a.list("").map { it.name to it.count })
            assertEquals(listOf("Foto/mare", "Foto/uno.jpg"), a.list("Foto").map { it.path })
            val target = File(temp.root, "uscito")
            a.extract(a.list("Foto/mare").single(), target)
            assertEquals("Foto/mare/due.jpg", target.readText())
            assertEquals("Foto/uno.jpg", String(a.read(a.list("Foto")[1], 100)))
            assertThrows(CasadocException::class.java) { a.read(a.list("Foto")[1], 5) }
        }
    }

    @Test fun oldNames() {
        val old = zip("perché.txt", charset = Charset.forName("IBM850"))
        Archives.open(old).use { assertEquals("perché.txt", it.files().single().path) }
    }

    @Test fun nothingLeavesTheFolder() {
        val out = temp.newFolder("dentro")
        Archives.open(zip("../su.txt", "/etc/radice.txt", "C:\\Windows\\unita.txt", "a/../../b.txt", "..\\..\\c.txt", "d:e.txt")).use { it.extractAll("", out, Progress()) }
        assertEquals(listOf("Windows/", "Windows/unita.txt", "a/", "a/b.txt", "c.txt", "e.txt", "etc/", "etc/radice.txt", "su.txt"), tree(out))
        assertEquals(listOf("a.zip", "dentro"), temp.root.list()!!.sorted())
    }

    @Test fun namesForDisk() {
        assertEquals("a_b_.txt", Names.forDisk("a:b?.txt"))
        assertEquals("_", Names.forDisk(".."))
        val long = Names.forDisk("😀".repeat(200) + ".jpg")
        assertTrue(long.toByteArray().size <= 240 && long.endsWith("😀.jpg"))
        assertEquals(null, Names.split("../.."))
        assertEquals(null, Names.split("a/".repeat(5000)))
    }

    @Test fun existingFilesStay() {
        val out = temp.newFolder("dentro")
        File(out, "x.txt").writeText("mio")
        File(out, "dir").writeText("un file dove l'archivio ha una cartella")
        Archives.open(zip("x.txt", "dir/y.tar.gz")).use { it.extractAll("", out, Progress()) }
        assertEquals(listOf("dir", "dir (2)/", "dir (2)/y.tar.gz", "x (2).txt", "x.txt"), tree(out))
        assertEquals("mio", File(out, "x.txt").readText())
    }

    @Test fun someEntries() {
        val out = temp.newFolder("dentro")
        Archives.open(zip("p/a/1.txt", "p/a/b/2.txt", "p/c.txt", "p/d.txt", "q.txt")).use { a ->
            a.extract(a.list("p").filter { it.name != "d.txt" }, out, Progress())
            assertEquals(listOf("a/", "a/1.txt", "a/b/", "a/b/2.txt", "c.txt"), tree(out))
            a.extractAll("p/a/b", File(out, "solo"), Progress())
            assertEquals(listOf("2.txt"), tree(File(out, "solo")))
        }
    }

    @Test fun cancelledExtractionLeavesNothing() {
        val out = temp.newFolder("dentro")
        File(out, "mio.txt").writeText("mio")
        lateinit var progress: Progress
        progress = Progress { _, _, name -> if (name == "3.txt") progress.cancel() }
        Archives.open(zip("a/1.txt", "a/2.txt", "3.txt", "4.txt")).use { a -> assertThrows(CancellationException::class.java) { a.extractAll("", out, progress) } }
        assertEquals(listOf("mio.txt"), tree(out))
    }

    @Test fun damagedFileIsSkipped() {
        val file = zip("primo.txt", "secondo.txt")
        val bytes = file.readBytes()
        // il primo byte compresso del primo file: 30 di intestazione più il nome
        bytes[30 + 9] = 0x07
        file.writeBytes(bytes)
        val out = temp.newFolder("dentro")
        Archives.open(file).use { a ->
            assertEquals(listOf("primo.txt"), assertThrows(DamagedException::class.java) { a.extractAll("", out, Progress()) }.names)
            assertEquals(listOf("secondo.txt"), tree(out))
            assertThrows(CasadocException::class.java) { a.extract(a.files()[0], File(out, "x")) }
        }
        assertEquals(listOf("secondo.txt"), tree(out))
    }

    @Test fun linksInZipAreSkipped() {
        val file = zip("vero.txt", "finto.txt")
        val bytes = file.readBytes()
        val at = (0 until bytes.size - 4).last { bytes[it] == 0x50.toByte() && bytes[it + 1] == 0x4b.toByte() && bytes[it + 2] == 1.toByte() }
        bytes[at + 5] = 3
        bytes[at + 41] = 0xa1.toByte()
        file.writeBytes(bytes)
        Archives.open(file).use { a -> assertEquals(listOf("vero.txt"), a.files().map { it.path }) }
    }

    @Test fun badFilesAreRefused() {
        for (bytes in listOf(ByteArray(0), "PK".toByteArray(), "non è un archivio".toByteArray(), zip("a").readBytes().copyOf(40)))
            assertThrows(CasadocException::class.java) { Archives.open(File(temp.root, "x.zip").apply { writeBytes(bytes) }).close() }
    }

    @Test fun create() {
        val from = temp.newFolder("da")
        File(from, "Città/vuota").mkdirs()
        File(from, "Città/è 😀.txt").writeText("ciao")
        val big = File(from, "grande.bin").apply { writeBytes(ByteArray(300_000) { (it * 31).toByte() }) }
        val other = File(temp.newFolder("altra"), "grande.bin").apply { writeText("altro") }
        val target = File(temp.root, "nuovo.zip")
        Archives.create(listOf(File(from, "Città"), big, other), target, ArchiveFormat.ZIP, null, Progress())
        Archives.open(target).use { a ->
            assertEquals(listOf("Città/è 😀.txt", "grande.bin", "grande (2).bin"), a.files().map { it.path })
            assertEquals(listOf("Città/vuota", "Città/è 😀.txt"), a.list("Città").map { it.path })
            assertArrayEquals(big.readBytes(), a.read(a.files()[1], 1 shl 20))
        }
        val before = target.readBytes()
        assertThrows(CasadocException::class.java) { Archives.create(listOf(big), target, ArchiveFormat.ZIP, null, Progress()) }
        assertArrayEquals(before, target.readBytes())
        assertThrows(CasadocException::class.java) { Archives.create(listOf(big), File(temp.root, "b.7z"), ArchiveFormat.SEVEN_ZIP, "segreta", Progress()) }

        val cancelled = File(temp.root, "annullato.zip")
        lateinit var progress: Progress
        progress = Progress { done, _, _ -> if (done > 100_000) progress.cancel() }
        assertThrows(CancellationException::class.java) { Archives.create(listOf(big), cancelled, ArchiveFormat.ZIP, null, progress) }
        assertFalse(cancelled.exists())
        assertTrue(temp.root.list()!!.none { it.endsWith(".part") })
    }

    /** Vale quanto si legge davvero, non la misura scritta nell'indice. */
    @Test fun sizesAreTheRealOnes() {
        val target = File(temp.root, "uscito")
        Archives.open(mismatched(File(temp.root, "a.zip"), "foto.jpg", ByteArray(8 shl 20), 100)).use { a ->
            assertThrows(CasadocException::class.java) { a.extract(a.files().single(), target) }
        }
        assertFalse(target.exists())
    }

    // su un disco solo una di queste può chiamarsi così: le altre prendono un numero
    // il limite scopre solo chi riprova ogni numero da capo: largo, perché a computer pieno 20 secondi non bastavano
    @Test(timeout = 60_000) fun manyFilesWithTheSameName() {
        val to = File(temp.root, "out")
        // nomi tutti diversi, fatti di segni che sul disco diventano lo stesso
        val names = Array(3000) { n -> List(12) { if (n shr it and 1 == 0) '?' else '*' }.joinToString("") + ".txt" }
        Archives.open(zip(*names)).use { it.extractAll("", to, Progress()) }
        assertEquals(3000, to.list()!!.size)
        assertTrue(to.list()!!.any { it.endsWith(" (3000).txt") })
    }
}
