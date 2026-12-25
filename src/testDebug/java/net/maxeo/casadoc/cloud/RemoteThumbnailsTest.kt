package net.maxeo.casadoc.cloud

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.maxeo.casadoc.files.Progress
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Le anteprime dei collegamenti, con una cartella al posto del server e un fabbricante finto che dice da dove è partito. */
class RemoteThumbnailsTest {
    @get:Rule val temp = TemporaryFolder()
    private val server by lazy { temp.newFolder("server") }
    private val home by lazy { temp.newFolder("thumbs") }
    private val copies by lazy { RemoteCache(temp.newFolder("copies")) }
    private var trouble = FolderStore.Trouble()
    private val store by lazy { FolderStore(server, setOf(RemoteFeature.RANGE)) { trouble } }
    private var metered = false

    /** L'anteprima «fatta» è il nome di quello da cui viene, e i suoi primi byte. */
    private val maker = object : ThumbnailMaker {
        override fun fromImage(bytes: ByteArray, side: Int, swapped: Boolean) = "image $side $swapped ${bytes.size}".toByteArray()
        override fun fromFile(file: File, side: Int) = "file ${file.extension} ${file.readBytes().take(8).joinToString("") { "${it.toInt().toChar()}" }}".toByteArray()
    }

    private fun thumbnails(limit: Long = RemoteThumbnails.LIMIT) = RemoteThumbnails(home, maker, { metered }, copies, limit)
    private fun entry(name: String) = store.entry("/$name")
    private fun load(name: String, t: RemoteThumbnails = thumbnails(), s: RemoteStore = store) = t.load("a", s, entry(name), 320)?.let { String(it) }
    private fun reads() = store.calls.count { it.startsWith("read") }

    @Before fun shorter() {
        RemoteThumbnailSession.pause = 50
    }

    @After fun back() {
        RemoteThumbnailSession.pause = 5_000
    }

    @Test fun photoFromWholeFileThenFromDisk() {
        File(server, "a.jpg").writeText("fotografia")
        assertEquals("file jpg fotograf", load("a.jpg"))
        assertEquals(1, reads())
        // il file intero non resta
        assertEquals(listOf("a"), home.list()!!.filter { !it.startsWith(".") })
        assertEquals(emptyList<String>(), File(home, ".work").list()!!.toList())
        // la seconda volta, anche ripartendo, non si chiede niente
        store.calls.clear()
        assertEquals("file jpg fotograf", load("a.jpg"))
        assertEquals("file jpg fotograf", String(thumbnails().cached("a", entry("a.jpg"), 320)!!))
        assertEquals(0, reads())
        assertNull("un altro lato è un'altra anteprima", thumbnails().cached("a", entry("a.jpg"), 96))
    }

    @Test fun newVersionNewThumbnail() {
        val f = File(server, "a.png").apply { writeText("prima") }
        assertEquals("file png prima", load("a.png"))
        f.writeText("dopo!")
        f.setLastModified(f.lastModified() + 5000)
        assertEquals("file png dopo!", load("a.png"))
    }

    @Test fun serviceThumbnailFirstEvenOnMeteredNetwork() {
        File(server, "v.mp4").writeText("video")
        File(server, "a.jpg").writeText("foto")
        metered = true
        val service = object : RemoteStore by store {
            override fun thumbnail(entry: RemoteEntry, side: Int): InputStream? = if (entry.name == "v.mp4") ByteArray(1234).inputStream() else null
        }
        assertEquals("image 320 false 1234", load("v.mp4", s = service))
        // senza anteprima del servizio e sulla rete a consumo, la foto non si scarica
        assertNull(load("a.jpg", s = service))
        assertEquals(0, reads())
        metered = false
        assertEquals("file jpg foto", load("a.jpg", s = service))
    }

    @Test fun onlyPhotosAndPdfFromTheFile() {
        File(server, "v.mp4").writeText("video")
        File(server, "s.mp3").writeText("audio")
        File(server, "t.txt").writeText("testo")
        File(server, "d.pdf").writeText("%PDF-1.7")
        assertNull(load("v.mp4"))
        assertNull(load("s.mp3"))
        assertNull(load("t.txt"))
        assertEquals(0, reads())
        assertEquals("file pdf %PDF-1.7", load("d.pdf"))
    }

    @Test fun tooLargeIsNotDownloaded() {
        File(server, "grande.jpg").writeBytes(ByteArray((RemoteThumbnails.WHOLE + 1).toInt()))
        assertNull(load("grande.jpg"))
        assertEquals(0, reads())
    }

    @Test fun copyAlreadyOnThePhone() {
        File(server, "a.jpg").writeText("scaricata")
        copies.fetch("a", store, entry("a.jpg"), Progress())
        store.calls.clear()
        metered = true
        assertEquals("file jpg scaricat", load("a.jpg"))
        assertEquals(0, reads())
    }

    @Test fun withoutVersionNothingStays() {
        trouble = FolderStore.Trouble(versions = false)
        val f = File(server, "a.jpg").apply { writeText("foto") }
        // la data e la misura bastano
        assertNotNull(load("a.jpg"))
        assertEquals(1, home.walk().count { it.isFile })
        val bare = entry("a.jpg").copy(modified = null)
        assertNotNull(thumbnails().load("a", store, bare, 320))
        assertNull(thumbnails().cached("a", bare, 320))
        assertEquals(1, home.walk().count { it.isFile })
        assertTrue(f.exists())
    }

    @Test fun psdFromItsHeadAlsoOnMeteredNetwork() {
        metered = true
        File(server, "grande.psd").writeBytes(psd() + ByteArray(12 shl 20))
        assertEquals("image 320 false 9", load("grande.psd"))
        File(server, "vecchio.psb").writeBytes(psd(1033))
        assertEquals("image 320 true 9", load("vecchio.psb"))
        // senza miniatura, grande e a consumo: icona
        File(server, "senza.psd").writeBytes(psd(null) + ByteArray(12 shl 20))
        assertNull(load("senza.psd"))
        // piccolo e non a consumo: dal file intero
        metered = false
        File(server, "piccolo.psd").writeBytes(psd(null))
        assertEquals("file psd 8BPS\u0000\u0001\u0000\u0000", load("piccolo.psd"))
    }

    @Test fun oldestGoWhenFull() {
        val t = thumbnails(limit = 100)
        for (n in 1..6) {
            File(server, "$n.jpg").writeText("foto numero $n")
            load("$n.jpg", t)
            File(home, "a").listFiles()!!.forEach { it.setLastModified(it.lastModified() - 10_000) }
        }
        val left = File(home, "a").listFiles()!!
        assertTrue(left.sumOf { it.length() } <= 100)
        assertNotNull("l'ultima resta", t.cached("a", entry("6.jpg"), 320))
        assertNull("la prima no", t.cached("a", entry("1.jpg"), 320))
    }

    @Test fun removedConnectionTakesThemAway() {
        File(server, "a.jpg").writeText("foto")
        val t = thumbnails()
        load("a.jpg", t)
        t.load("b", store, entry("a.jpg"), 320)
        t.forget("a")
        assertNull(t.cached("a", entry("a.jpg"), 320))
        assertNotNull(t.cached("b", entry("a.jpg"), 320))
    }

    // ---------------------------------------------------------------- una cartella aperta

    private fun session(s: RemoteStore = store) = RemoteThumbnailSession(thumbnails(), "a", 320) { it(s) }

    @Test fun atMostThreeTogether() = runBlocking {
        for (n in 1..10) File(server, "$n.jpg").writeText("foto $n")
        val now = AtomicInteger()
        val most = AtomicInteger()
        val slow = object : RemoteStore by store {
            override fun thumbnail(entry: RemoteEntry, side: Int): InputStream {
                most.accumulateAndGet(now.incrementAndGet(), ::maxOf)
                Thread.sleep(50)
                now.decrementAndGet()
                return ByteArray(10).inputStream()
            }
        }
        val s = session(slow)
        val all = (1..10).map { n -> async(kotlinx.coroutines.Dispatchers.Default) { s.get(entry("$n.jpg")) } }
        assertTrue(all.all { it.await() != null })
        assertEquals(RemoteThumbnailSession.TURNS, most.get())
    }

    @Test fun cancelledStopsAndIsAskedAgain() = runBlocking {
        File(server, "a.jpg").writeText("foto")
        val started = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        var block = true
        val stuck = object : RemoteStore by store {
            override fun thumbnail(entry: RemoteEntry, side: Int): InputStream {
                if (!block) return ByteArray(5).inputStream()
                started.countDown()
                try {
                    Thread.sleep(10_000)
                } catch (e: InterruptedException) {
                    stopped.countDown()
                    throw RemoteException(RemoteProblem.BROKEN, "interrotto")
                }
                return ByteArray(5).inputStream()
            }
        }
        val s = session(stuck)
        val job = async(kotlinx.coroutines.Dispatchers.Default) { s.get(entry("a.jpg")) }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        job.cancel()
        assertTrue("la richiesta si ferma davvero", stopped.await(5, TimeUnit.SECONDS))
        // tornando a vedere la riga si chiede di nuovo
        block = false
        assertEquals("image 320 false 5", s.get(entry("a.jpg"))?.let { String(it) })
    }

    @Test fun failedIsNotAskedAgainInTheSameFolder() = runBlocking {
        File(server, "a.jpg").writeText("foto")
        val asked = AtomicInteger()
        val missing = object : RemoteStore by store {
            override fun thumbnail(entry: RemoteEntry, side: Int): InputStream = asked.incrementAndGet().let { throw RemoteException(RemoteProblem.NOT_FOUND, "404") }
        }
        val s = session(missing)
        assertNull(s.get(entry("a.jpg")))
        assertNull(s.get(entry("a.jpg")))
        assertEquals(1, asked.get())
        // in un'altra visita della cartella si riprova
        assertNull(session(missing).get(entry("a.jpg")))
        assertEquals(2, asked.get())
    }

    @Test fun busyWaitsAndOfflineStops() = runBlocking {
        for (n in 1..3) File(server, "$n.jpg").writeText("foto $n")
        val times = ArrayList<Long>()
        var problem = RemoteProblem.BUSY
        val tired = object : RemoteStore by store {
            override fun thumbnail(entry: RemoteEntry, side: Int): InputStream {
                synchronized(times) { times += System.currentTimeMillis() }
                if (times.size < 3) throw RemoteException(problem, "429")
                return ByteArray(3).inputStream()
            }
        }
        val s = session(tired)
        assertNotNull(withTimeout(5_000) { s.get(entry("1.jpg")) })
        assertEquals(3, times.size)
        assertTrue("si è fermato un po'", times[1] - times[0] >= RemoteThumbnailSession.pause - 5)
        // senza rete si smette: le altre non si chiedono nemmeno
        problem = RemoteProblem.OFFLINE
        times.clear()
        val off = session(tired)
        assertNull(off.get(entry("2.jpg")))
        assertNull(off.get(entry("3.jpg")))
        assertEquals(1, times.size)
        // ma quelle già su disco si vedono lo stesso
        assertNotNull(off.get(entry("1.jpg")))
    }

    @Test fun diskBeforeAnyRequest() = runBlocking {
        File(server, "a.jpg").writeText("foto")
        load("a.jpg")
        val nothing = object : RemoteStore by store {
            override fun thumbnail(entry: RemoteEntry, side: Int): InputStream = error("niente rete")
        }
        assertEquals("file jpg foto", session(nothing).get(entry("a.jpg"))?.let { String(it) })
    }

    // ---------------------------------------------------------------- psd

    private fun psd(id: Int? = 1036): ByteArray {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 4, 5, 0xFF.toByte(), 0xD9.toByte())
        val data = ByteArrayOutputStream().also { DataOutputStream(it).apply { writeInt(1); writeInt(160); writeInt(120); writeInt(480); writeInt(57600); writeInt(jpeg.size); writeShort(24); writeShort(1); write(jpeg) } }.toByteArray()
        val res = if (id == null) ByteArray(0) else ByteArrayOutputStream().also { DataOutputStream(it).apply { writeBytes("8BIM"); writeShort(id); writeShort(0); writeInt(data.size); write(data); writeByte(0) } }.toByteArray()
        return ByteArrayOutputStream().also {
            DataOutputStream(it).apply { writeBytes("8BPS"); writeShort(1); write(ByteArray(6)); writeShort(3); writeInt(100); writeInt(100); writeShort(8); writeShort(3); writeInt(0); writeInt(res.size); write(res); writeInt(0) }
        }.toByteArray()
    }
}
