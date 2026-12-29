package net.maxeo.casadoc.vision

import net.maxeo.casadoc.cloud.oauth.Response
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.samplefiles.SampleDownload
import net.maxeo.casadoc.samplefiles.SampleException
import net.maxeo.casadoc.samplefiles.SamplePack
import net.maxeo.casadoc.samplefiles.SampleProblem
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Lo scaricamento del modello, con un server finto e file piccoli: o c'è tutto ed è quello giusto, o non c'è niente. */
class CutoutModelTest {
    @get:Rule val temp = TemporaryFolder()

    private val contents = listOf("first.bin" to ByteArray(200_000) { (it * 31 % 253).toByte() }, "second.bin" to ByteArray(5_000) { (it % 7).toByte() })
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private val parts = contents.map { (name, b) -> CutoutModel.Part(name, b.size.toLong(), sha(b)) }
    private val folder by lazy { File(temp.root, "cutout") }
    private val zip by lazy { File(temp.root, "cutout.zip") }
    private val model by lazy { CutoutModel(folder, parts) }

    private fun pack(files: List<Pair<String, ByteArray>> = contents) = zip.also { f ->
        ZipOutputStream(f.outputStream()).use { z -> for ((name, b) in files) z.putNextEntry(ZipEntry(name)).also { z.write(b) } }
    }

    /** Non è rimasto niente, nemmeno a metà. */
    private fun nothing() {
        assertFalse(model.present)
        assertEquals(emptyList<String>(), temp.root.list()!!.filter { it.startsWith("cutout") && it != "cutout.zip" })
    }

    @Test fun installsAndRemoves() {
        nothing()
        model.install(pack(), Progress())
        assertTrue(model.present)
        model.checked().zip(contents).forEach { (f, c) -> assertArrayEquals(c.second, f.readBytes()) }
        model.remove()
        nothing()
    }

    @Test fun aWrongPackageLeavesNothing() {
        for (files in listOf(contents.take(1), contents.map { (n, b) -> n to b + 1 }, contents.map { (n, b) -> n to b.copyOf().also { it[9] = 99 } }))
            assertEquals(SampleProblem.MISMATCH, assertThrows(SampleException::class.java) { model.install(pack(files), Progress()) }.problem).also { nothing() }
        val progress = Progress { done, _, _ -> if (done == 1L) throw CancellationException() }
        assertThrows(CancellationException::class.java) { model.install(pack(), progress) }
        nothing()
    }

    @Test fun aFileDamagedLaterIsNotOpened() {
        model.install(pack(), Progress())
        val file = File(folder, "first.bin")
        file.writeBytes(file.readBytes().also { it[1000] = (it[1000] + 1).toByte() })
        // la misura è giusta: se ne accorge l'impronta
        assertTrue(model.present)
        assertThrows(CutoutDamaged::class.java) { model.checked() }
        nothing()
        model.install(pack(), Progress())
        File(folder, "second.bin").delete()
        assertFalse(model.present)
    }

    @Test fun aBrokenDownloadLeavesNothingAndCanBeTriedAgain() {
        val data = pack().readBytes()
        zip.delete()
        val pack = SamplePack("", CutoutModel.PACK.url, data.size.toLong(), sha(data))
        fun fetch(body: InputStream) = SampleDownload { Response(200, { null }, body) {} }.fetch(pack, zip, Progress())
        // la rete cade a metà
        val falling = object : InputStream() {
            private var at = 0
            override fun read() = if (at < data.size / 2) data[at++].toInt() and 255 else throw java.net.SocketException("caduta")
        }
        assertEquals(SampleProblem.OFFLINE, assertThrows(SampleException::class.java) { fetch(falling) }.problem)
        assertFalse(zip.exists())
        // la risposta finisce prima
        assertEquals(SampleProblem.MISMATCH, assertThrows(SampleException::class.java) { fetch(data.copyOf(data.size / 2).inputStream()) }.problem)
        assertFalse(zip.exists())
        fetch(data.inputStream())
        model.install(zip, Progress())
        assertTrue(model.present)
    }

    @Test fun theRealOneComesFromGitHub() {
        assertTrue(SampleDownload.allowed(CutoutModel.PACK.url))
        assertTrue(CutoutModel.PACK.url.startsWith("https://github.com/maxeo/casadoc/releases/download/cutout-"))
        for (hash in CutoutModel.PARTS.map { it.sha256 } + CutoutModel.PACK.sha256) assertEquals(64, hash.length)
        assertTrue(CutoutModel.PACK.size in 1..40_000_000L)
    }
}
