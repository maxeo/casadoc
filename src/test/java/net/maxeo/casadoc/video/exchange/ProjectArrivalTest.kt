package net.maxeo.casadoc.video.exchange

import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.Reader
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import net.maxeo.casadoc.view.UnreadableException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Dal progetto di un altro editor al montaggio con i suoi file fra quelli del telefono. */
class ProjectArrivalTest {
    @get:Rule val temp = TemporaryFolder()

    private val s = 1_000_000L
    private val phone by lazy { temp.newFolder("telefono") }
    private val videos get() = File(phone, "Movies/CasaDoc")
    private val nowhere get() = File(temp.root, "nessuno")
    private val projects by lazy { VideoProjects(temp.newFolder("progetti")) }
    private var room = Long.MAX_VALUE / 2

    private fun media(f: File): MediaInfo? = if (!f.isFile || f.name.startsWith("strano")) null else when (f.extension) {
        "mp4", "MOV" -> MediaInfo(MediaKind.VIDEO, 10 * s, 30.0, width = 1920, height = 1080, channels = 2, bytes = f.length())
        "m4a" -> MediaInfo(MediaKind.AUDIO, 10 * s, channels = 2, bytes = f.length())
        "png" -> MediaInfo(MediaKind.PHOTO, width = 300, height = 200, bytes = f.length())
        else -> null
    }

    private val original by lazy { temp.newFolder("girato") }
    private fun shot(name: String, size: Int = 200_000) = File(original, name).apply { writeBytes(ByteArray(size) { (it * 31 + name.length).toByte() }) }

    /** Uno ZIP come quelli di «Salva come…». */
    private fun packed(p: VideoProject, format: ExchangeFormat = ExchangeFormat.FCPXML): File = File(temp.newFolder(), "progetto.zip").also { z ->
        z.outputStream().use { ProjectExport.prepare(p, format, "Vacanze", { f -> media(f) ?: MediaInfo(MediaKind.VIDEO, 10 * s, 30.0, width = 1920, height = 1080).takeIf { _ -> f.isFile } }).writeTo(it) }
    }

    private fun arrival() = ProjectArrival(videos, FileOperations({ phone }, freeSpace = { room }), ::media, nowhere)
    private fun bring(file: File, name: String = "Vacanze", progress: Progress = Progress()) = arrival().bring(ProjectImport.open(file), name, progress, projects::save)

    /** Niente nella cartella dei video, niente a metà nella cartella di lavoro e nessun montaggio. */
    private fun assertNothingLeft() {
        assertEquals(emptyList<String>(), videos.list().orEmpty().toList())
        assertEquals(emptyList<File>(), phone.walk().filter { it.isFile }.toList())
        assertTrue(projects.list().isEmpty())
    }

    private val trip by lazy { VideoProject("p", "Vacanze", listOf(Clip("a", shot("uno.mp4"), 0, 2 * s), Clip("b", shot("due.mp4"), s, 3 * s)), sounds = listOf(Sound("m", shot("musica.m4a"), 0, 0, 3 * s, 0f, false))) }

    @Test fun iFileVannoInUnaCartellaLoro() {
        for ((n, format) in ExchangeFormat.entries.withIndex()) {
            val made = bring(packed(trip, format))
            val home = File(videos, if (n == 0) "Vacanze" else "Vacanze (${n + 1})")
            assertEquals(home, made.folder)
            assertEquals(setOf("uno.mp4", "due.mp4", "musica.m4a"), home.list()!!.toSet())
            for (f in home.listFiles()!!) assertArrayEquals(File(original, f.name).readBytes(), f.readBytes())
            assertEquals(listOf("uno.mp4", "due.mp4").map { File(home, it) }, made.project.clips.map { it.file })
            assertEquals(File(home, "musica.m4a"), made.project.sounds.single().file)
            assertTrue(made.missing.isEmpty() && made.unreadable.isEmpty())
            // salvato, e uguale rileggendolo
            assertEquals(made.project, projects.load(made.project.id))
        }
        // eliminare il progetto non tocca i file, come per le riprese
        val p = projects.list().first()
        projects.delete(p.id)
        assertTrue(p.files.all { it.isFile })
    }

    @Test fun annullandoNonRestaNiente() {
        val zip = packed(trip)
        lateinit var progress: Progress
        progress = Progress { done, _, _ -> if (done > 250_000) progress.cancel() }
        assertThrows(CancellationException::class.java) { bring(zip, progress = progress) }
        assertNothingLeft()
        // anche dopo che i file sono arrivati, mentre si guarda come sono
        var looked = 0
        progress = Progress()
        assertThrows(CancellationException::class.java) {
            ProjectArrival(videos, FileOperations({ phone }, freeSpace = { room }), { f -> if (++looked == 2) progress.cancel(); media(f) }, nowhere).bring(ProjectImport.open(zip), "Vacanze", progress, projects::save)
        }
        assertEquals(2, looked)
        assertNothingLeft()
    }

    @Test fun spazioErroriEFileRovinati() {
        val zip = packed(trip)
        room = 100_000
        assertThrows(FileProblem::class.java) { bring(zip) }
        assertNothingLeft()
        room = Long.MAX_VALUE / 2
        // il montaggio non si riesce a scrivere
        assertThrows(IOException::class.java) { arrival().bring(ProjectImport.open(zip), "Vacanze", Progress()) { throw IOException() } }
        assertNothingLeft()
        val bytes = zip.readBytes()
        val at = String(bytes, Charsets.ISO_8859_1).indexOf("media/due.mp4") + 5000
        for (i in 0 until 500) bytes[at + i] = 0
        zip.writeBytes(bytes)
        assertThrows(UnreadableException::class.java) { bring(zip) }
        assertNothingLeft()
    }

    @Test fun quelliCheMancanoNonSiCercanoDoveDiceIlProgetto() {
        val zip = packed(trip)
        val alone = File(temp.newFolder(), "solo.fcpxml").apply { writeBytes(java.util.zip.ZipFile(zip).use { z -> z.getInputStream(z.entries().asSequence().first { it.name.endsWith(".fcpxml") }).readBytes() }) }
        // accanto ci sono file con lo stesso nome: non li ha scelti nessuno
        File(alone.parentFile, "media").mkdirs()
        File(alone.parentFile, "media/uno.mp4").writeText("altro")
        val made = bring(alone)
        assertNull(made.folder)
        assertEquals(setOf("uno.mp4", "due.mp4", "musica.m4a"), made.missing.toSet())
        assertTrue(made.project.files.all { it.startsWith(nowhere) && !it.exists() })
        assertEquals(listOf(2 * s, 2 * s), made.project.clips.map { it.length })
        assertEquals(emptyList<String>(), videos.list()!!.toList())
    }

    @Test fun quelloCheIlTelefonoNonLeggeSiPuoSostituire() {
        val made = bring(packed(VideoProject("p", "", listOf(Clip("a", shot("uno.mp4"), 0, 2 * s), Clip("b", shot("strano.mxf"), 0, 2 * s)))))
        assertEquals(listOf("strano.mxf"), made.unreadable)
        assertTrue(made.missing.isEmpty())
        assertTrue(File(made.folder, "strano.mxf").isFile)
        assertFalse(made.project.clips[1].file.exists())
    }

    @Test fun nomiStraniRestanoNellaCartella() {
        for (name in listOf("../../fuori", "a/b: c?", "..", "con", ".nascosto", "x".repeat(400))) {
            val made = bring(packed(trip), name)
            assertEquals(videos, made.folder!!.parentFile)
            assertTrue(made.project.files.all { it.parentFile == made.folder && it.isFile })
        }
        assertEquals(setOf("Movies"), phone.list()!!.filterNot { it.startsWith(".") }.toSet())
    }

    private fun file(name: String, text: String) = File(temp.newFolder(), name).apply { writeText(text) }
    private fun zip(name: String, vararg entries: Pair<String, String>) = File(temp.newFolder(), name).also { f -> ZipOutputStream(f.outputStream()).use { z -> for ((k, v) in entries) { z.putNextEntry(ZipEntry(k)); z.write(v.toByteArray()); z.closeEntry() } } }

    @Test fun gliAltriXmlEZipRestanoQuelloCheSono() {
        val project = "<?xml version=\"1.0\"?><!DOCTYPE xmeml><xmeml version=\"5\"></xmeml>"
        assertTrue(ProjectImport.recognizes(file("a.XML", project)))
        assertTrue(ProjectImport.recognizes(file("a.fcpxml", "<fcpxml version=\"1.9\"/>")))
        assertTrue(ProjectImport.recognizes(file("a.otio", "{\"OTIO_SCHEMA\":\"Timeline.1\"}")))
        assertTrue(ProjectImport.recognizes(zip("a.zip", "p.xml" to project, "media/uno.mp4" to "")))
        assertTrue(ProjectImport.recognizes(zip("a.zip", "Vacanze/p.fcpxml" to "<fcpxml/>")))
        assertFalse(ProjectImport.recognizes(file("a.xml", "<rss><item>ciao</item></rss>")))
        assertFalse(ProjectImport.recognizes(file("a.otio", "ciao")))
        assertFalse(ProjectImport.recognizes(file("a.txt", project)))
        assertFalse(ProjectImport.recognizes(file("vuoto.xml", "")))
        assertFalse(ProjectImport.recognizes(file("a.zip", "non è uno zip")))
        assertFalse(ProjectImport.recognizes(File(temp.root, "nonc'è.xml")))
        assertFalse(ProjectImport.recognizes(zip("a.zip", "word/document.xml" to "<w/>", "foto.jpg" to "")))
        // un archivio con un progetto in fondo resta un archivio; dall'editor si apre lo stesso
        assertFalse(ProjectImport.recognizes(zip("a.zip", "copia/lavori/2025/p.xml" to project)))
    }

    @Test fun nelSelettoreENeiTipiDiFile() {
        for (x in listOf("a.xml", "a.FCPXML", "a.otio", "a.zip")) assertTrue(x, PickKind.VIDEO_PROJECTS.accepts(x))
        for (x in listOf("a.mp4", "a.json", "a", "zip")) assertFalse(x, PickKind.VIDEO_PROJECTS.accepts(x))
        assertEquals(Reader.TEXT, FileTypes.of("a.fcpxml")?.reader)
        assertEquals(Reader.TEXT, FileTypes.of("a.otio")?.reader)
    }
}
