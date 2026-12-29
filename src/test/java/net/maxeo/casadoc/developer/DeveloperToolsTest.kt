package net.maxeo.casadoc.developer

import net.maxeo.casadoc.cloud.RemoteEntry
import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteFeature
import net.maxeo.casadoc.cloud.RemotePage
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.cloud.RemoteStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream

class DeveloperToolsTest {
    @get:Rule val temp = TemporaryFolder()

    // ---------------------------------------------------------------- accendere e spegnere

    private val saved = HashMap<String, Boolean>()
    private val applied = ArrayList<Pair<DeveloperTool, Boolean>>()
    private var unlocked = true
    private fun switches() = DeveloperSwitches({ saved[it] == true }, { name, on -> saved[name] = on }, { unlocked }, { t, on -> applied += t to on }).also { it.start() }

    @Test fun nascondendoSiSpegneTutto() {
        val s = switches()
        assertTrue(s.active.isEmpty())
        DeveloperTool.entries.forEach { s.set(it, true) }
        assertEquals(DeveloperTool.entries.toSet(), s.active)
        applied.clear()
        // le opzioni sono già nascoste quando si spegne
        unlocked = false
        s.clear()
        assertTrue(s.active.isEmpty())
        assertEquals(DeveloperTool.entries.map { it to false }.toSet(), applied.toSet())
        unlocked = true
        assertTrue("al prossimo avvio non torna niente", switches().active.isEmpty())
    }

    @Test fun alRiavvioRestaSoloQuelloCheDura() {
        switches().let { s -> DeveloperTool.entries.forEach { s.set(it, true) } }
        val again = switches().active
        assertEquals(DeveloperTool.entries.filter { it.lasting }.toSet(), again)
        assertFalse(DeveloperTool.WEB_INSPECTION in again)
        assertTrue(again.none { it.simulated })
    }

    @Test fun senzaSbloccoNonSiAccendeNiente() {
        saved[DeveloperTool.COUNTER.name] = true
        unlocked = false
        val s = switches()
        DeveloperTool.entries.forEach { s.set(it, true) }
        assertTrue(s.active.isEmpty())
        assertTrue(applied.isEmpty())
    }

    // ---------------------------------------------------------------- doppioni

    private fun problem(vararg frames: Pair<String, Int>) = IllegalStateException().apply { stackTrace = frames.map { (c, line) -> StackTraceElement(c, "m", "F.kt", line) }.toTypedArray() }

    @Test fun iDoppioniSiRaggruppano() {
        val r = Repeats()
        assertEquals(listOf(1, 10, 100, 1000), (1..5000).mapNotNull { r.seen("a") })
        assertEquals(1, r.seen("b"))
        val small = Repeats(limit = 2)
        assertEquals(listOf(1, 1, null, null), listOf("a", "b", "c", "a").map(small::seen))
    }

    @Test fun ugualiSeVengonoDalloStessoPuntoDellApp() {
        val first = sameWork(problem("android.os.StrictMode" to 1, "java.io.File" to 5, "net.maxeo.casadoc.A" to 10))
        assertEquals("cambia solo il giro dentro Android", first, sameWork(problem("android.os.StrictMode" to 1, "java.io.FileInputStream" to 9, "net.maxeo.casadoc.A" to 10, "android.os.Looper" to 3)))
        assertNotEquals(first, sameWork(problem("android.os.StrictMode" to 1, "java.io.File" to 5, "net.maxeo.casadoc.A" to 11)))
        assertNotEquals("senza niente dell'app contano quelli di Android", sameWork(problem("android.a.B" to 1)), sameWork(problem("android.a.B" to 2)))
        val opened = IllegalStateException(problem("net.maxeo.casadoc.Opened" to 4)).apply { stackTrace = emptyArray() }
        assertTrue("di una risorsa conta dove è stata aperta", "Opened" in sameWork(opened))
    }

    @Test fun fotogrammi() {
        val f = FrameRate()
        val second = 1_000_000_000L
        for (i in 0 until 120) f.add(i * second / 60, i % 10 == 0)
        assertEquals(60 to 12, f.read(2 * second - second / 60))
        assertEquals(0 to 6, f.read(11 * second - second / 60))
        assertEquals(0 to 0, f.read(20 * second))
    }

    // ---------------------------------------------------------------- codec

    @Test fun codecInOrdine() {
        fun codec(name: String, mime: String, hardware: Boolean) = Codec(name, mime, false, hardware, 4)
        val all = listOf(codec("e", "image/heic", true), codec("d", "audio/opus", false), codec("c", "video/hevc", true), codec("b", "video/avc", false), codec("a", "video/avc", true))
        assertEquals(listOf("a", "b", "c", "d"), Codecs.ordered(all).map { it.name })
    }

    @Test fun profiliHdr() {
        assertEquals(emptyList<String>(), Codecs.hdr("video/hevc", listOf(1)))
        assertEquals(listOf("HLG"), Codecs.hdr("video/hevc", listOf(1, 2)))
        assertEquals(listOf("HLG", "HDR10", "HDR10+"), Codecs.hdr("video/hevc", listOf(1, 2, 0x1000, 0x2000)))
        assertEquals(listOf("HLG", "HDR10"), Codecs.hdr("video/av01", listOf(1, 2, 0x1000)))
        assertEquals("il profilo 2 di VP9 vale 4", listOf("HLG"), Codecs.hdr("video/x-vnd.on2.vp9", listOf(1, 4)))
        assertEquals(listOf("Dolby Vision"), Codecs.hdr("video/dolby-vision", emptyList()))
        assertEquals("per H.264 quei numeri sono altro", emptyList<String>(), Codecs.hdr("video/avc", listOf(2, 0x1000)))
    }

    @Test fun rigaDaCopiare() {
        assertEquals("c2.x | video/hevc | decoder | hardware | 3840x2160@60, 1920x1080@240 | HLG/HDR10 | x16",
            Codecs.line(Codec("c2.x", "video/hevc", false, true, 16, listOf(CodecSize(3840, 2160, 60), CodecSize(1920, 1080, 240)), listOf("HLG", "HDR10"))))
        assertEquals("c2.y | audio/opus | encoder | software | 48000 Hz | 2 ch | x32", Codecs.line(Codec("c2.y", "audio/opus", true, false, 32, maxRate = 48000, channels = 2)))
    }

    // ---------------------------------------------------------------- spazio

    @Test fun spazioDiviso() {
        val data = temp.newFolder("data")
        fun put(path: String, size: Int) = File(data, path).apply { parentFile!!.mkdirs(); writeBytes(ByteArray(size)) }
        put("files/library/documents/a/testo.md", 100)
        put("files/video-projects/p.json", 20)
        put("files/draft/draft.txt", 3)
        put("files/recordings/x.ogg", 4)
        put("no_backup/index/files.db", 50)
        put("cache/ocr/k/1", 8)
        val thumbnail = put("cache/thumbnails/k", 30)
        put("cache/remote-thumbnails/conto/k", 5)
        val edited = put("cache/remote/conto/h/nota.txt", 11)
        put("shared_prefs/settings.xml", 2)
        // quello che è solo di un progetto conta con lui
        put("files/shots/voice/Voce.m4a", 3)
        put("files/shots/made/fermo.jpg", 4)
        val space = AppSpace(data, File(data, "files"), File(data, "cache"), File(data, "no_backup"))
        val sizes = space.measure()
        assertEquals(mapOf(SpacePart.DOCUMENTS to 100L, SpacePart.PROJECTS to 27L, SpacePart.UNFINISHED to 7L, SpacePart.INDEX to 50L, SpacePart.OCR to 8L,
            SpacePart.THUMBNAILS to 35L, SpacePart.TEMPORARY to 11L, SpacePart.OTHER to 2L), sizes)
        space.empty(SpacePart.THUMBNAILS)
        assertEquals(sizes + (SpacePart.THUMBNAILS to 0L), space.measure())
        assertFalse(thumbnail.exists())
        assertTrue(thumbnail.parentFile!!.isDirectory)
        assertTrue("una copia modificata può non essere ancora tornata al servizio", edited.exists())
        for (p in SpacePart.entries) if (!p.renewable) assertThrows(IllegalStateException::class.java) { space.empty(p) }
        assertEquals(listOf(SpacePart.THUMBNAILS), SpacePart.entries.filter { it.renewable })
    }

    // ---------------------------------------------------------------- rete assente

    private class Shelf : RemoteStore {
        var written = 0
        var closed = false
        override val root = "/"
        override val features = setOf(RemoteFeature.MOVE)
        override fun check() = Unit
        override fun list(folder: String, next: String?) = RemotePage(emptyList())
        override fun entry(id: String) = RemoteEntry(id, id, false)
        override fun read(id: String, from: Long): InputStream = ByteArray(10) { it.toByte() }.inputStream()
        override fun write(folder: String, name: String, size: Long, source: InputStream, replacing: RemoteEntry?) = entry(name).also { written++ }
        override fun createFolder(folder: String, name: String) = entry(name)
        override fun rename(entry: RemoteEntry, name: String) = entry
        override fun move(entry: RemoteEntry, folder: String) = entry
        override fun delete(entry: RemoteEntry) = Unit
        override fun space() = null
        override fun close() { closed = true }
    }

    @Test fun senzaReteOgniOperazioneDiceOffline() {
        var offline = false
        val shelf = Shelf()
        val s = UnreliableStore(shelf) { offline }
        val e = s.entry("a")
        assertArrayEquals(ByteArray(10) { it.toByte() }, s.read("a").readBytes())
        val half = s.read("a").also { it.read() }
        offline = true
        val all = listOf<() -> Any?>({ s.check() }, { s.list("/") }, { s.entry("a") }, { s.read("a") }, { half.read() }, { half.read(ByteArray(4)) }, { s.write("/", "b", 0, ByteArray(0).inputStream()) },
            { s.createFolder("/", "c") }, { s.rename(e, "d") }, { s.move(e, "/") }, { s.delete(e) }, { s.space() }, { s.thumbnail(e, 100) })
        for ((i, f) in all.withIndex()) assertEquals("operazione $i", RemoteProblem.OFFLINE, assertThrows(RemoteException::class.java) { f() }.problem)
        assertEquals(0, shelf.written)
        s.close()
        assertTrue(shelf.closed)
    }
}
