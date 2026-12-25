package net.maxeo.casadoc.format

import net.maxeo.casadoc.Samples
import net.maxeo.casadoc.library.ImportResult
import net.maxeo.casadoc.library.Library
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

/** Nei due sensi con lo strumento del PC (tools/casadoc.mjs); si salta dove Node non c'è. */
class CasadocInteropTest {
    @get:Rule val temp = TemporaryFolder()
    private val tool = File(System.getProperty("casadoc.tool") ?: "")

    private fun node(vararg args: String): Pair<Int, String> {
        val p = ProcessBuilder("node", *args).redirectErrorStream(true).start()
        val out = p.inputStream.readBytes().toString(Charsets.UTF_8)
        assertTrue(p.waitFor(60, TimeUnit.SECONDS))
        return p.exitValue() to out
    }

    /** Il TAR compresso da Node con la qualità data, dietro la firma. */
    private fun compressed(tar: ByteArray, quality: Int, window: Int): ByteArray {
        val from = temp.newFile().apply { writeBytes(tar) }
        val to = temp.newFile()
        val (code, out) = node("-e", """const z=require('zlib'),f=require('fs'),c=z.constants;
            f.writeFileSync(process.argv[2],z.brotliCompressSync(f.readFileSync(process.argv[1]),
            {params:{[c.BROTLI_PARAM_QUALITY]:$quality,[c.BROTLI_PARAM_LGWIN]:$window}}))""", from.path, to.path)
        assertEquals(out, 0, code)
        return CasadocFormat.MAGIC + 1 + to.readBytes()
    }

    @Before fun needsNode() = assumeTrue(tool.isFile && runCatching { node("--version").first == 0 }.getOrDefault(false))

    @Test fun readsWhatTheToolWrites() {
        val text = temp.newFile("a.md").apply { writeText(Samples.TEXT + "\n![Pianta](images/pianta.jpg)\n") }
        val images = temp.newFolder("immagini").also { File(it, "pianta.jpg").writeBytes(Samples.JPEG) }
        val attachments = temp.newFolder("allegati").also { File(it, "Esame di prova.pdf").writeText("%PDF finto") }
        val out = File(temp.root, "a.casadoc")
        val (code, log) = node(tool.path, "crea", text.path, "--titolo", "Domande inventate", "--data", "2026-12-18",
            "--immagini", images.path, "--allegati", attachments.path, "-o", out.path)
        assertEquals(log, 0, code)
        val folder = temp.newFolder("letto")
        val c = CasadocReader(folder).read(out.inputStream())
        assertEquals(text.readText(), c.text)
        assertEquals("Esame di prova", c.manifest.attachments.single().title)
        assertArrayEquals(Samples.JPEG, File(folder, "images/pianta.jpg").readBytes())
    }

    @Test fun readsTheVisitsTheToolWrites() {
        val source = temp.newFile("visit.json").apply { writeText(Samples.VISIT.replace(Regex(",\\s*\"listening\".*", RegexOption.DOT_MATCHES_ALL), "}").replace(Regex("\"audio\":\"\\w+\","), "")) }
        val out = File(temp.root, "visita.casadoc")
        val (code, log) = node(tool.path, "crea", source.path, "--tipologia", "visita", "--titolo", "Sopralluogo", "-o", out.path)
        assertEquals(log, 0, code)
        val sections = CasadocReader().read(out.inputStream()).visit!!.sections
        assertEquals(listOf("Decisioni", "Misure", "Preventivi"), sections.map { it.title })
        assertEquals(4, sections.last().items.first().details.size)
    }

    @Test fun readsEveryQuality() {
        val content = CasadocReader().read(Samples.full().inputStream()).digest
        val tar = org.brotli.dec.BrotliInputStream(Samples.full().inputStream().also { it.skip(9) }).readBytes()
        for ((q, w) in listOf(0 to 22, 5 to 22, 11 to 24, 11 to 10))
            assertEquals(content, CasadocReader().read(compressed(tar, q, w).inputStream()).digest)
    }

    @Test fun bombsStopEarly() {
        // 30 MB di zeri in pochi byte: il testo si ferma al tetto, un allegato allo spazio libero
        val zeros = ByteArray(30 * 1024 * 1024)
        val text = compressed(Samples.tar(Samples.manifest(), Samples.Entry("testo.md", zeros)), 5, 22)
        assertTrue(text.size < 200 * 1024)
        assertTrue("oltre 1 MB" in assertThrows(CasadocException::class.java) { CasadocReader().read(text.inputStream()) }.message!!)
        val attachment = compressed(Samples.tar(Samples.manifest(), Samples.entry("testo.md", "x"), Samples.Entry("attachments/x.bin", zeros)), 5, 22)
        val folder = temp.newFolder()
        assertThrows(StorageException::class.java) {
            CasadocReader(folder, freeSpace = { CasadocReader.RESERVE + 10_000_000 }).read(attachment.inputStream())
        }
        assertTrue(folder.walkTopDown().sumOf { it.length() } < 100_000)
    }

    @Test fun theToolAcceptsWhatTheAppWrites() {
        val library = Library(temp.newFolder("library"))
        fun verify(id: String, expected: String) {
            val out = File(temp.root, "$id.casadoc")
            library.export(id, out)
            val (code, log) = node(tool.path, "verifica", out.path)
            assertEquals(log, 0, code)
            assertTrue(log, expected in log)
        }
        val notes = library.create("Appunti nuovi à €")
        library.saveText(notes, "- [ ] una cosa\n")
        library.addAttachment(notes, Samples.MP4.inputStream(), "video.mp4", "video/mp4")
        library.addAudio(notes, File(temp.root, "r.ogg").apply { writeBytes(Samples.OGG) }, "r1", "Registrazione 1", "2026-12-21T10:00:00+01:00", 3.0)
        verify(notes, "1 registrazioni, 1 allegati")
        val full = (library.import(Samples.full().inputStream()) as ImportResult.Added).id
        library.rename(full, "Rinominato")
        verify(full, "«Rinominato»")
        val visit = (library.import(Samples.visit().inputStream()) as ImportResult.Added).id
        library.setTodo(visit, "d1", true)
        verify(visit, "versione 2: 2 interventi di 2 persone, 1 appunti, 2 cose da fare, 3 sezioni, 1 copie per l'ascolto")
        library.delete(visit)
        val old = (library.import(Samples.visit(Samples.VISIT_V1).inputStream()) as ImportResult.Added).id
        library.setTodo(old, "d1", true)
        verify(old, "versione 1: 2 interventi di 2 persone, 1 appunti, 2 cose da fare, 3 sezioni, 1 copie per l'ascolto")
        verify((library.import(Samples.full(kind = "raccolta").inputStream()) as ImportResult.Added).id, "tipologia raccolta")
    }
}
