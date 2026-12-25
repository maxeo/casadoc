package net.maxeo.casadoc.library

import net.maxeo.casadoc.Samples
import net.maxeo.casadoc.archive.ArchiveFormat
import net.maxeo.casadoc.archive.Archives
import net.maxeo.casadoc.archive.CompressionLevel
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.StorageException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.OffsetDateTime
import java.util.concurrent.CancellationException

class BundlesTest {
    @get:Rule val temp = TemporaryFolder()
    private var time = OffsetDateTime.parse("2026-12-24T10:00:00+01:00")
    private var free = Long.MAX_VALUE / 2
    private val root by lazy { temp.newFolder("library") }
    private val library by lazy { Library(root, { time.also { time = time.plusSeconds(1) } }, { free }) }
    private val noise = ByteArray(700_000) { (it * 31 + it / 7).toByte() }

    private fun file(name: String, data: ByteArray, folder: String?) = library.createFile(data.inputStream(), name, folder)
    private fun leftovers() = File(root, ".temp").list()!!.toList()

    /** Tutto quello che c'è in una cartella, col contenuto; di un casadoc testo e allegati. */
    private fun content(folder: String?): Map<String, String> {
        val tree = library.folders()
        val top = tree.path(folder)
        return library.list().filter { folder == null || tree.way(it.folder).any { f -> f.id == folder } }.associate { d ->
            val inside = d.file?.readBytes()?.contentHashCode()?.toString() ?: library.open(d.id).let { x -> "casadoc ${x.text} ${x.manifest.attachments.map { a -> a.title to x.file(a.file).readBytes().contentHashCode() }}" }
            "${tree.path(d.folder).removePrefix(top)}/${d.title}" to inside
        }
    }

    /** Bollette › 2026, con nomi uguali in cartelle diverse, un casadoc e una cartella vuota. */
    private fun sample(): String {
        val bills = library.createFolder("Bollette", null)
        val year = library.createFolder("2026", bills)
        library.createFolder("Vuota", bills)
        file("Luce.PDF", "%PDF-1.7 luce".toByteArray(), bills)
        file("Luce.PDF", "%PDF-1.7 luce nuova".toByteArray(), year)
        file("Dati.bin", noise, year)
        file("LEGGIMI", "ciao".toByteArray(), year)
        val id = (library.import(Samples.full().inputStream()) as ImportResult.Added).id
        library.moveTo(year, listOf(id))
        return bills
    }

    @Test fun casadocAndBack() {
        val bills = sample()
        val note = file("Nota.md", "# Nota".toByteArray(), null)
        val before = content(null)
        val states = File(root, "documents").listFiles()!!.associate { it.name to File(it, "info.json").readText() }
        val id = library.putInCasadoc(listOf(note), listOf(bills), "Casa 2026", null, Progress())
        val d = library.open(id)
        assertEquals("Casa 2026", d.manifest.title)
        assertEquals(mapOf(null to 1, "Bollette" to 1, "Bollette/2026" to 4), d.manifest.attachments.groupBy { it.folder }.mapValues { it.value.size })
        assertEquals(setOf("Domande inventate.casadoc", "Luce.PDF", "Dati.bin", "LEGGIMI"), d.manifest.attachments.filter { it.folder == "Bollette/2026" }.map(Library::nameOf).toSet())
        assertEquals(CasadocFormat.MIME, d.manifest.attachments.first { it.title == "Domande inventate" }.type)
        assertNull(d.manifest.raw["richiede"])
        // gli originali non sono stati toccati, nemmeno come segno d'uscita
        assertEquals(before, content(null) - "/Casa 2026")
        for ((x, info) in states) assertEquals(info, File(root, "documents/$x/info.json").readText())

        // esce, lo si ricontrolla con tools/casadoc.mjs, rientra e si estrae
        val out = File(temp.root, "casa.casadoc")
        library.export(id, out)
        val node = ProcessBuilder("node", System.getProperty("casadoc.tool")!!, "verifica", out.path).redirectErrorStream(true).start()
        val said = node.inputStream.bufferedReader().readText()
        assertEquals(said, 0, node.waitFor())
        assertTrue(said, "6 allegati" in said)
        library.delete(id)
        val again = (out.inputStream().use { library.import(it) } as ImportResult.Added).id
        val folder = library.unpackCasadoc(again, Progress())
        assertEquals("CasaDoc/Casa 2026", library.folders().path(folder))
        assertEquals(before, content(folder))
        assertTrue(library.exists(again))
        // la seconda volta la cartella prende un altro nome, e il casadoc di prima si riconosce ancora
        val second = library.unpackCasadoc(again, Progress())
        assertEquals("CasaDoc/Casa 2026 (2)", library.folders().path(second))
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun zipAndBack() {
        val bills = sample()
        val note = file("Nota.md", "# Nota".toByteArray(), null)
        val before = content(null)
        val into = library.createFolder("Archivi", null)
        val made = List(2) { library.compress(listOf(note), listOf(bills), "Casa", into, ArchiveFormat.ZIP, CompressionLevel.NORMAL, null, Progress()) }
        assertEquals(listOf("Casa.zip", "Casa (2).zip"), made.map { library.file(it)!!.name })
        assertEquals(into, library.folderOf(made[0]))
        val work = File(temp.root, "estratto")
        Archives.open(library.file(made[0])!!).use { it.extractAll("", work, Progress()) }
        assertTrue(File(work, "Bollette/Vuota").isDirectory)
        assertTrue(File(work, "Bollette/2026/Domande inventate.casadoc").inputStream().use { s -> CasadocFormat.isCasadoc(ByteArray(8).also { s.read(it) }) })
        val folder = library.adopt(work, "Casa", into)
        assertEquals("CasaDoc/Archivi/Casa", library.folders().path(folder))
        assertEquals(before, content(folder))
        assertTrue(library.folders().let { t -> t.all.any { t.path(it.id) == "CasaDoc/Archivi/Casa/Bollette/Vuota" } })
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun cancellingLeavesNothing() {
        val bills = sample()
        val before = content(null)
        val folders = library.folders().all
        // si annulla dopo un po' di byte
        fun stopping(): Progress {
            lateinit var p: Progress
            p = Progress { done, _, _ -> if (done > 100_000) p.cancel() }
            return p
        }
        assertThrows(CancellationException::class.java) { library.putInCasadoc(emptyList(), listOf(bills), "A metà", null, stopping()) }
        assertThrows(CancellationException::class.java) { library.compress(emptyList(), listOf(bills), "A metà", null, ArchiveFormat.ZIP, CompressionLevel.NORMAL, null, stopping()) }
        val id = library.putInCasadoc(emptyList(), listOf(bills), "Intero", null, Progress())
        assertThrows(CancellationException::class.java) { library.unpackCasadoc(id, stopping()) }
        assertEquals(before, content(null) - "/Intero")
        assertEquals(folders, library.folders().all)
        // e senza spazio non si comincia
        free = 1000
        assertThrows(StorageException::class.java) { library.putInCasadoc(emptyList(), listOf(bills), "Pieno", null, Progress()) }
        assertThrows(StorageException::class.java) { library.unpackCasadoc(id, Progress()) }
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun tooManyFilesAreRefusedBeforeCopying() {
        val folder = library.createFolder("Tanti", null)
        val name = "n".repeat(180)
        // scritti sul disco come farebbe la libreria, che uno per uno ci metterebbe troppo
        for (i in 0 until 3000) {
            val home = File(root, "documents/f$i/file").also { it.mkdirs() }
            File(home, "$name $i.txt").writeText("x")
            File(home.parentFile, "info.json").writeText("""{"changed":1,"digests":[],"edited":true,"touched":true,"folder":"$folder"}""")
        }
        var copied = false
        val e = assertThrows(CasadocException::class.java) { library.putInCasadoc(emptyList(), listOf(folder), "Troppi", null, Progress { _, _, _ -> copied = true }) }
        assertTrue(e.message!!, "3000" in e.message!!)
        assertFalse(copied)
    }

    @Test fun attachmentsComeAndGo() {
        val folder = library.createFolder("Note", null)
        val a = file("Foto.JPG", Samples.JPEG, folder)
        val b = file("Spese.csv", "a;b".toByteArray(), null)
        val id = library.create("Diario", folder)
        library.attachFrom(id, listOf(a, b), Progress())
        assertEquals(listOf("Foto", "Spese"), library.open(id).manifest.attachments.map { it.title })
        assertEquals("a;b", library.file(b)!!.readText())
        val out = library.copyOut(id, library.open(id).manifest.attachments[0].id, Progress())
        // accanto al casadoc, dove quel nome c'è già
        assertEquals(listOf("Foto (2).JPG", folder), listOf(library.file(out)!!.name, library.folderOf(out)))
        assertArrayEquals(Samples.JPEG, library.file(out)!!.readBytes())
        assertEquals(2, library.open(id).manifest.attachments.size)
        assertThrows(CasadocException::class.java) { library.putInCasadoc(emptyList(), listOf(library.createFolder("Vuota", null)), "Niente", null, Progress()) }
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun hostileFoldersStayOnTop() {
        val bad = listOf("/etc", "../fuori", "a/../b", "a//b", "a/", "", " ", "a\\\\b", "C:/Windows", "a\\u0000b", "a\\nb", "./a", "x/".repeat(40) + "x", "n".repeat(1001))
        val good = listOf("Bollette", "Bollette/2026", "è/ü 1.0", ".nascosta")
        val items = (bad + good).mapIndexed { i, f -> """{"id":"f$i","file":"attachments/f$i.txt","titolo":"File $i","tipo":"text/plain","dimensione":1,"aggiunto":"2026-12-18T10:06:00+01:00","folder":"$f"}""" } +
            """{"id":"n","file":"attachments/n.txt","titolo":"Numero","tipo":"text/plain","dimensione":1,"aggiunto":"2026-12-18T10:06:00+01:00","folder":7}"""
        val entries = List(items.size) { i -> Samples.entry(if (i < bad.size + good.size) "attachments/f$i.txt" else "attachments/n.txt", "x") }
        val data = Samples.archive(Samples.manifest(""","allegati":[${items.joinToString(",")}]"""), Samples.entry("testo.md", "x"), *entries.toTypedArray())
        val id = (library.import(data.inputStream()) as ImportResult.Added).id
        assertEquals(List(bad.size) { null } + good + null, library.open(id).manifest.attachments.map { it.folder })
        val folder = library.unpackCasadoc(id, Progress())
        val tree = library.folders()
        assertEquals(setOf("", "/Bollette", "/Bollette/2026", "/è", "/è/ü 1.0", "/.nascosta"), tree.under(folder).map { tree.path(it.id).removePrefix(tree.path(folder)) }.toSet())
        assertEquals(bad.size + 1, library.list().count { it.folder == folder })
        // il campo resta com'era anche riscrivendo il manifesto
        library.renameItem(id, Library.Collection.ATTACHMENTS, "f0", "Altro")
        assertTrue("\"/etc\"" in File(library.open(id).folder, CasadocFormat.MANIFEST).readText())
    }

    @Test fun plainCasadocsHaveNoFolders() {
        val id = (library.import(Samples.full().inputStream()) as ImportResult.Added).id
        library.addAttachment(id, "x".byteInputStream(), "a.txt", null)
        val m = library.open(id).manifest
        assertFalse("folder" in String(m.bytes()))
        assertTrue(m.attachments.size == 2 && m.attachments.all { it.folder == null })
    }
}
