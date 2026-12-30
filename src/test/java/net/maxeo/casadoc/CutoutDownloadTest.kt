package net.maxeo.casadoc

import net.maxeo.casadoc.cloud.oauth.Response
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.samplefiles.SampleDownload
import net.maxeo.casadoc.samplefiles.SamplePack
import net.maxeo.casadoc.ui.Notice
import net.maxeo.casadoc.vision.CutoutModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Lo stato dello scaricamento, che la schermata legge quando si riapre: l'operazione si fa finire qui, dopo aver guardato a metà. */
class CutoutDownloadTest {
    @get:Rule val temp = TemporaryFolder()

    private val content = ByteArray(50_000) { (it % 251).toByte() }
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private val zip by lazy { File(temp.newFolder(), "pack.zip").also { f -> ZipOutputStream(f.outputStream()).use { it.putNextEntry(ZipEntry("one.bin")); it.write(content) } }.readBytes() }
    private var answer = 200
    private var asked = 0
    private var job: ((Progress) -> Notice?)? = null
    private var free = true
    private val download by lazy {
        val pack = SamplePack("", CutoutModel.PACK.url, zip.size.toLong(), sha(zip))
        val source = SampleDownload { asked++; Response(answer, { null }, zip.inputStream()) {} }
        CutoutDownload(temp.root, CutoutModel(File(temp.root, "cutout"), listOf(CutoutModel.Part("one.bin", content.size.toLong(), sha(content)))), pack, source) { fetch -> free.also { if (it) job = fetch } }
    }

    @Test fun whoComesBackFindsItRunningAndThenThere() {
        download.download()
        // la schermata si è chiusa e riaperta: lo scaricamento risulta in corso, e chiederlo ancora non lo fa ripartire
        assertTrue(download.running)
        val first = job
        job = null
        download.download()
        assertNull(job)
        // finisce senza nessuno davanti: lo dice un avviso, e chi arriva trova il modello
        assertNotNull(first!!(Progress()))
        assertEquals(listOf(true, false, 1), listOf(download.present, download.running, asked))
        download.download()
        assertNull(job)
    }

    @Test fun anOpenPanelNeedsNoNotice() {
        download.watching = 1
        download.download()
        assertNull(job!!(Progress()))
        assertTrue(download.present)
    }

    @Test fun aFailureIsKeptAndCanBeTriedAgain() {
        answer = 404
        download.download()
        assertNotNull(job!!(Progress())!!.retry)
        assertNotNull(download.failure)
        assertFalse(download.running || download.present)
        answer = 200
        download.download()
        assertNull(download.failure)
        job!!(Progress())
        assertTrue(download.present)
        download.files.remove()
        download.gone(broken = true)
        assertTrue(download.damaged && !download.present)
    }

    /** L'app si è chiusa col pacchetto arrivato intero ma non ancora al suo posto: riaprendola non si richiede. */
    @Test fun whatHasArrivedIsNotAskedAgain() {
        File(temp.root, "cutout.zip").writeBytes(zip)
        download.download()
        job!!(Progress())
        assertEquals(listOf(true, 0), listOf(download.present, asked))
        assertFalse(File(temp.root, "cutout.zip").exists())
    }

    @Test fun aHalfArrivedPackageIsAskedAgain() {
        File(temp.root, "cutout.zip").writeBytes(zip.copyOf(zip.size / 2))
        download.download()
        job!!(Progress())
        assertEquals(listOf(true, 1), listOf(download.present, asked))
    }

    @Test fun cancelledOrRefusedItIsNotRunning() {
        download.download()
        assertThrows(CancellationException::class.java) { job!!(Progress { _, _, _ -> throw CancellationException() }) }
        assertEquals(listOf(false, false, null), listOf(download.running, download.present, download.failure))
        free = false
        download.download()
        assertFalse(download.running)
    }
}
