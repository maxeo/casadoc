package net.maxeo.casadoc.archive

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.CasadocException
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CancellationException
import kotlin.random.Random

/**
 * Gli archivi che legge e scrive libarchive, il cui codice nativo c'è solo per Android. Gli archivi di prova sono in assets: quelli
 * «a.*» contengono tutti la stessa cartellina; rar, cab e lha vengono dalle prove di libarchive. Il «.bin» in fondo al nome serve
 * perché chi costruisce l'app non scompatti da sé i .gz.
 */
@RunWith(AndroidJUnit4::class)
class NativeArchiveTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val folder = File(instrumentation.targetContext.cacheDir, "archive-test").also {
        it.deleteRecursively()
        it.mkdirs()
    }
    private val numbers = (1..2000).joinToString("") { "$it\n" }

    @After fun clean() {
        folder.deleteRecursively()
    }

    private fun sample(name: String) = File(folder, name).also { f -> instrumentation.context.assets.open("$name.bin").use { i -> f.outputStream().use(i::copyTo) } }

    private fun out(name: String) = File(folder, "out-$name")

    private fun tree(f: File) = f.walkTopDown().filter { it.isFile }.map { it.relativeTo(f).path }.sorted().toList()

    /** La libreria nell'app è quella scritta in tools/libarchive/versions.txt. */
    @Test fun version() = assertEquals(3_008_012, me.zhanghai.android.libarchive.Archive.versionNumber())

    @Test fun sameFolderInEveryFormat() {
        for (name in listOf("a.7z", "a.tar", "a.tar.gz", "a.tar.bz2", "a.tar.xz", "a.tar.zst", "a.tar.lz4", "a.tar.Z", "a.iso", "a.cpio")) {
            Archives.open(sample(name)).use { a ->
                assertEquals(name, listOf("Città", "due.txt", "numeri.txt"), a.list("").map { it.path })
                assertEquals(name, listOf("Città/mare/è.txt"), a.list("Città/mare").map { it.path })
                assertEquals(name, numbers, String(a.read(a.list("").last(), 1 shl 20)))
                a.extractAll("", out(name), Progress())
            }
            assertEquals(name, listOf("Città/mare/è.txt", "due.txt", "numeri.txt"), tree(out(name)))
            assertEquals(name, "ciao", File(out(name), "Città/mare/è.txt").readText())
        }
    }

    @Test fun singleCompressedFile() {
        for (x in listOf("gz", "bz2", "xz", "zst", "lz4")) Archives.open(sample("numeri.txt.$x")).use { a ->
            assertEquals(x, listOf("numeri.txt"), a.files().map { it.path })
            assertEquals(x, numbers, String(a.read(a.files()[0], 1 shl 20)))
        }
    }

    @Test fun otherFormats() {
        val expected = mapOf(
            "rar4.rar" to listOf("test.txt", "testdir/test.txt"),
            "rar5.rar" to listOf("test1.bin", "test2.bin", "test3.bin", "test4.bin"),
            "rar5-link.rar" to listOf("file.txt"),
            "a.cab" to listOf("dir1/file1", "dir2/file2", "empty"),
            "a.lzh" to listOf("file1", "file2"),
            "a.deb" to listOf("data.tar.xz", "debian-binary"),
        )
        for ((name, files) in expected) Archives.open(sample(name)).use { a ->
            assertEquals(name, files, a.files().map { it.path }.filter { !it.startsWith("dir/") }.sorted())
            a.extractAll("", out(name), Progress())
            assertEquals(name, files, tree(out(name)).filter { !it.startsWith("dir/") })
        }
        Archives.open(sample("rar4-names.rar")).use { a -> assertTrue(a.files().any { it.name == "abcdefghijklmnopqrsテスト.txt" }) }
        Archives.open(sample("rar5-names.rar")).use { a -> assertEquals(listOf("👋🌎.txt"), a.files().map { it.name }) } // gli altri due sono collegamenti
    }

    @Test fun passwords() {
        for (name in listOf("crypto.zip", "aes.zip")) {
            val file = sample(name)
            Archives.open(file).use { a ->
                assertEquals(name, 3, a.files().size)
                assertFalse(name, assertThrows(PasswordException::class.java) { a.extractAll("", out(name), Progress()) }.wrong)
                assertEquals(name, emptyList<String>(), tree(out(name)))
            }
            Archives.open(file, "sbagliata").use { a -> assertTrue(name, assertThrows(PasswordException::class.java) { a.extract(a.files().last(), File(folder, "x")) }.wrong) }
            assertFalse(File(folder, "x").exists())
            Archives.open(file, "segreta").use { a -> a.extractAll("", out(name), Progress()) }
            assertEquals(name, "ciao", File(out(name), "Città/mare/è.txt").readText())
        }
        // libarchive non li sa decifrare: si dice, senza chiedere una password che non servirebbe
        for (name in listOf("locked.7z", "locked.rar", "header.7z")) {
            val e = assertThrows(name, CasadocException::class.java) { Archives.open(sample(name), "segreta").use { it.extractAll("", out(name), Progress()) } }
            assertTrue(e.message, "password" in e.message!!)
        }
    }

    @Test fun createAndReadBack() {
        val from = File(folder, "da").apply { mkdirs() }
        File(from, "Città/vuota").mkdirs()
        File(from, "Città/è 😀.txt").writeText("ciao")
        val big = ByteArray(3_000_000) { (it * it ushr 7).toByte() }
        File(from, "grande.bin").writeBytes(big)
        val kinds = ArchiveFormat.entries.map { it to null } + (ArchiveFormat.ZIP to "pàss")
        for ((format, password) in kinds) for (level in CompressionLevel.entries) {
            val name = "nuovo$password-$level.${format.extension}"
            val target = File(folder, name)
            Archives.create(from.listFiles()!!.toList(), target, format, password, Progress(), level)
            Archives.open(target, password).use { a ->
                assertEquals(name, listOf("Città/vuota", "Città/è 😀.txt"), a.list("Città").map { it.path })
                assertArrayEquals(name, big, a.read(a.files().first { it.name == "grande.bin" }, 1 shl 23))
            }
            if (password != null) Archives.open(target).use { a -> assertThrows(PasswordException::class.java) { a.read(a.files()[0], 1 shl 23) } }

            val cancelled = File(folder, "annullato")
            lateinit var progress: Progress
            progress = Progress { done, _, _ -> if (done > 1_000_000) progress.cancel() }
            assertThrows(CancellationException::class.java) { Archives.create(from.listFiles()!!.toList(), cancelled, format, password, progress, level) }
            assertTrue(folder.list()!!.none { it == "annullato" || it.endsWith(".part") })
        }
    }

    /** Compresso due volte si apre ancora; tante volte di fila si dice subito che non si può. */
    @Test(timeout = 20_000) fun compressedOverAndOver() {
        fun zipped(times: Int) = File(folder, "volte$times.gz").also { f ->
            var b = sample("a.tar").readBytes()
            repeat(times) { b = java.io.ByteArrayOutputStream().also { o -> java.util.zip.GZIPOutputStream(o).use { it.write(b) } }.toByteArray() }
            f.writeBytes(b)
        }
        Archives.open(zipped(2)).use { assertEquals(3, it.files().size) }
        assertThrows(CasadocException::class.java) { Archives.open(zipped(8)) }
    }

    @Test fun damagedArchives() {
        val small = File(folder, "a.bin").apply { writeBytes(Random(1).nextBytes(300_000)) }
        val big = File(folder, "b.bin").apply { writeBytes(Random(2).nextBytes(1_000_000)) }
        val whole = File(folder, "whole.tar.gz")
        Archives.create(listOf(small, big), whole, ArchiveFormat.TAR_GZ, null, Progress())
        // tagliato a metà del secondo file: il primo si salva
        val cut = File(folder, "cut.tar.gz").apply { writeBytes(whole.readBytes().copyOf(700_000)) }
        Archives.open(cut).use { a ->
            assertEquals(listOf("a.bin", "b.bin"), a.files().map { it.path })
            assertEquals(listOf("b.bin"), assertThrows(DamagedException::class.java) { a.extractAll("", out("cut"), Progress()) }.names)
        }
        assertEquals(listOf("a.bin"), tree(out("cut")))
        val junk = File(folder, "junk.7z").apply { writeBytes(ByteArray(5000) { (it * 7).toByte() }) }
        assertThrows(CasadocException::class.java) { Archives.open(junk) }
    }
}
