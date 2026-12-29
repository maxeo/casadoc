package net.maxeo.casadoc.archive

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.cases.HardCases
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.HiddenContent
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.files.Progress
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CancellationException
import java.util.zip.GZIPOutputStream

/** Come ManyEntriesTest, per quello che c'è solo sul dispositivo: libarchive, e lo ZipFile di Android. */
@RunWith(AndroidJUnit4::class)
class ManyEntriesDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val folder = File(instrumentation.targetContext.cacheDir, "many-test").also {
        it.deleteRecursively()
        it.mkdirs()
    }
    private val out = File(folder, "dentro").apply { mkdir() }

    @After fun clean() {
        folder.deleteRecursively()
    }

    private fun tree(folder: File) = folder.walkTopDown().filter { it != folder }.map { it.relativeTo(folder).path + if (it.isDirectory) "/" else "" }.sorted().toList()

    /** Un tar.gz scritto a mano, perché i nomi e i tipi possano essere qualunque: ogni voce è (nome, tipo, dove porta il collegamento), e contiene «n» e il suo numero. */
    private fun tar(vararg entries: Triple<String, Char, String>) = File(folder, "a.tar.gz").apply {
        val bytes = ByteArrayOutputStream()
        for ((i, e) in entries.withIndex()) {
            val data = if (e.second == '0') "n$i".toByteArray() else ByteArray(0)
            val h = ByteArray(512)
            fun put(at: Int, text: String) = text.toByteArray().copyInto(h, at)
            put(0, e.first); put(100, "0000644\u0000"); put(108, "0000000\u0000"); put(116, "0000000\u0000")
            put(124, "%011o\u0000".format(data.size)); put(136, "%011o\u0000".format(1_600_000_000)); put(148, "        ")
            h[156] = e.second.code.toByte()
            put(157, e.third); put(257, "ustar\u000000")
            put(148, "%06o\u0000 ".format(h.sumOf { it.toInt() and 255 }))
            bytes.write(h)
            if (data.isNotEmpty()) bytes.write(data.copyOf(512))
        }
        bytes.write(ByteArray(1024))
        GZIPOutputStream(outputStream()).use { bytes.writeTo(it) }
    }

    private fun file(name: String) = Triple(name, '0', "")

    private fun open(file: File, max: Int, password: String? = null, hidden: Boolean = false): Archive = NativeArchive.open(if (hidden) HiddenContent(file) else file.content(), password, max)

    @Test fun sixtyThousandFiles() {
        val file = HardCases.large.first { it.name == "zip-many.zip" }.file(folder)
        Archives.open(file).use { a ->
            assertFalse(a.truncated)
            assertEquals(60_001, a.files().size)
            assertTrue(a.extractAll("", out, Progress()))
        }
        assertEquals(60_001, out.walk().count { it.isFile })
        assertEquals("ultimo\n", File(out, "zafferano.txt").readText())
        out.deleteRecursively()
        // gli stessi file, dall'archivio scorso voce per voce
        for (content in listOf(file.content(), HiddenContent(file)) as List<Content>) {
            ZipArchive.open(content, 1000)!!.use { a ->
                assertTrue(a.truncated)
                assertEquals(1000, a.files().size)
                assertTrue(a.extractAll("", out, Progress()))
            }
            assertEquals(60_001, out.walk().count { it.isFile })
            out.deleteRecursively()
        }
    }

    @Test fun hostileNamesStayInside() {
        File(out, "mio.txt").writeText("mio")
        File(out, "dir").writeText("un file dove l'archivio ha una cartella")
        val outside = File(folder, "fuori").apply { mkdir() }
        val file = tar(
            file("primo.txt"), file("../su.txt"), file("a/../../../su2.txt"), file("/etc/radice.txt"), file("C:\\Windows\\unita.txt"), file("..\\..\\barre.txt"), file("mio.txt"), file("dir/x.txt"),
            Triple("ponte", '2', outside.path), file("ponte/dentro.txt"), Triple("duro", '1', "primo.txt"), Triple("tubo", '6', ""), file("Nota.txt"), file("nota.txt"), file("due.txt"), file("due.txt"), Triple("vuota/", '5', ""),
        )
        for (hidden in listOf(false, true)) {
            open(file, 1, hidden = hidden).use { a ->
                assertTrue(a.truncated)
                assertEquals(listOf("primo.txt"), a.files().map { it.path })
                val here = File(folder, "copia$hidden").also { out.copyRecursively(it) }
                assertTrue(a.extractAll("", here, Progress()))
                assertEquals(
                    listOf("Nota.txt", "Windows/", "Windows/unita.txt", "a/", "a/su2.txt", "barre.txt", "dir", "dir (2)/", "dir (2)/x.txt", "due.txt", "etc/", "etc/radice.txt", "mio (2).txt", "mio.txt", "nota.txt", "ponte/", "ponte/dentro.txt", "primo.txt", "su.txt", "vuota/"),
                    tree(here),
                )
                assertEquals(listOf("mio", "n6", "n15"), listOf("mio.txt", "mio (2).txt", "due.txt").map { File(here, it).readText() })
                assertTrue(here.walk().none { Files.isSymbolicLink(it.toPath()) })
            }
        }
        assertEquals(emptyList<String>(), tree(outside))
        assertEquals(listOf("a.tar.gz", "copiafalse", "copiatrue", "dentro", "fuori"), folder.list()!!.sorted())
    }

    @Test fun cancelledLeavesNothing() {
        File(out, "mio.txt").writeText("mio")
        lateinit var progress: Progress
        progress = Progress { _, _, name -> if (name == "3.txt") progress.cancel() }
        open(tar(file("1.txt"), file("a/b/2.txt"), file("3.txt"), file("4.txt")), 1).use { a -> assertThrows(CancellationException::class.java) { a.extractAll("", out, progress) } }
        assertEquals(listOf("mio.txt"), tree(out))
    }

    /** Tagliato oltre l'elenco: quello che si legge esce, e si dice che non è tutto. */
    @Test fun cutBeyondTheList() {
        val whole = tar(*Array(3000) { file("$it.txt") })
        val cut = File(folder, "cut.tar.gz").apply { writeBytes(whole.readBytes().let { it.copyOf(it.size / 2) }) }
        open(cut, 10).use { assertFalse(it.extractAll("", out, Progress())) }
        assertTrue(out.list()!!.size in 100..2999)
    }

    @Test fun passwordBeyondTheList() {
        val file = File(folder, "crypto.zip").also { f -> instrumentation.context.assets.open("crypto.zip.bin").use { i -> f.outputStream().use(i::copyTo) } }
        open(file, 1).use { a -> assertFalse(assertThrows(PasswordException::class.java) { a.extractAll("", out, Progress()) }.wrong) }
        assertEquals(emptyList<String>(), tree(out))
        open(file, 1, "segreta").use { a -> assertTrue(a.extractAll("", out, Progress())) }
        assertEquals("ciao", File(out, "Città/mare/è.txt").readText())
    }
}
