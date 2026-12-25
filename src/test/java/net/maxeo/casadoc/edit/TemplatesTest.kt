package net.maxeo.casadoc.edit

import net.maxeo.casadoc.Samples
import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Trash
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.l10n.AppLanguage
import net.maxeo.casadoc.library.ImportResult
import net.maxeo.casadoc.library.Library
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.OffsetDateTime

class TemplatesTest {
    @get:Rule val temp = TemporaryFolder()
    private var time = OffsetDateTime.parse("2026-12-24T10:00:00+01:00")
    private val volume by lazy { temp.newFolder("phone") }
    private val library by lazy { Library(temp.newFolder("library"), { time.also { time = time.plusSeconds(1) } }) }
    private val place by lazy { NewPlace.Phone(File(volume, "Lavoro").apply { mkdirs() }, volume) }
    private val done by lazy { File(temp.root, "stato/pronti") }

    private class Base(private val files: Map<String, String>) : BaseTemplates {
        override fun list(path: String) = files.keys.filter { path.isEmpty() || it.startsWith("$path/") }.map { if (path.isEmpty()) it.substringBefore('/') else it.substringAfter('/') }.distinct()
        override fun open(path: String) = files.getValue(path).byteInputStream()
    }

    private val italian = mapOf("it/Diario.md" to "# Diario", "it/Spese.csv" to "Data;Importo")
    private fun templates(files: Map<String, String> = italian) = Templates(volume, Base(files), done)

    // un modello dell'utente nella cartella vera
    private fun own(name: String, bytes: ByteArray): Template {
        val all = templates()
        all.folder.mkdirs()
        File(all.folder, name).writeBytes(bytes)
        return all.list()!!.first { it.name == name }
    }

    private val noise = ByteArray(700_000) { (it * 31 + it / 7).toByte() }

    private fun assertNoLeftovers() = assertEquals(emptyList<String>(), File(volume, "${Trash.FOLDER}/temp").list().orEmpty().toList())

    @Test fun phoneCopyIsIdentical() {
        val t = own("Contratto.docx", noise)
        val copy = t.copyTo(place, "Contratto di Anna", library)
        assertEquals("Contratto di Anna.docx", copy.name)
        assertArrayEquals(noise, copy.readBytes())
        assertArrayEquals(noise, t.entry.file.readBytes())
        assertNoLeftovers()
    }

    @Test fun takenNameIsRefused() {
        val t = own("Nota.txt", "modello".toByteArray())
        val there = File(place.folder, "Nota.txt").apply { writeText("mio") }
        assertThrows(FileProblem::class.java) { t.copyTo(place, "Nota.txt", library) }
        assertThrows(FileProblem::class.java) { t.copyTo(place, "a/b", library) }
        assertEquals("mio", there.readText())
        assertEquals(listOf("Nota.txt"), place.folder.list()!!.toList())
    }

    @Test fun extensionStays() {
        val t = own("Dati.tar.gz", noise)
        assertEquals("nuovo.tar.gz", t.fileName("nuovo"))
        assertEquals("nuovo.tar.gz", t.fileName(" nuovo.tar.gz "))
        assertEquals("nuovo.txt.tar.gz", t.fileName("nuovo.txt"))
        assertEquals("Foto.JPG", own("a.jpg", noise).fileName("Foto.JPG"))
        // anche un nome lunghissimo tiene la sua
        assertTrue(library.file(t.copyTo(NewPlace.Documents(null), "n".repeat(300), library))!!.name.endsWith(".tar.gz"))
    }

    @Test fun sameTemplateTwiceMakesTwoDocuments() {
        val t = own("Modulo.pdf", "%PDF-1.7 finto".toByteArray())
        val folder = library.createFolder("Lavoro", null)
        // già importato come file: la copia non deve riaprire quello
        library.importFile(t.open(), t.name, null)
        val made = List(2) { t.copyTo(NewPlace.Documents(folder), t.name, library) }
        assertEquals(3, library.list().size)
        assertNotEquals(made[0], made[1])
        assertEquals(listOf("Modulo.pdf", "Modulo (2).pdf"), made.map { library.file(it)!!.name })
        for (id in made) {
            assertArrayEquals(t.open().readBytes(), library.file(id)!!.readBytes())
            assertEquals(folder, library.folderOf(id))
        }
    }

    @Test fun casadocHasItsOwnIdentity() {
        val bytes = Samples.full(""","creato":"2026-01-02T03:04:05+01:00"""")
        val t = own("Visita.casadoc", bytes)
        val original = (library.import(bytes.inputStream()) as ImportResult.Added).id
        val made = List(2) { t.copyTo(NewPlace.Documents(null), "Copia $it", library).also { x -> assertNull(library.file(x)) } }
        assertEquals(3, library.list().size)
        val documents = (made + original).map(library::open)
        assertEquals(3, documents.map { it.manifest.created }.toSet().size)
        assertEquals(documents[2].text, documents[0].text)
        assertEquals(3012, documents[0].file(documents[0].manifest.attachments[0].file).length().toInt())
        // il modello, importato di nuovo, è ancora solo l'originale
        assertEquals(original, (library.import(bytes.inputStream()) as ImportResult.Existing).id)
        library.delete(original)
        assertTrue(library.import(bytes.inputStream()) is ImportResult.Added)
    }

    @Test fun casadocOnThePhoneIsNewToTheLibrary() {
        val bytes = Samples.valid(extra = ""","creato":"2026-01-02T03:04:05+01:00"""")
        val t = own("Domande.casadoc", bytes)
        library.import(bytes.inputStream())
        val files = List(2) { t.copyTo(place, "Domande $it", library) }
        for (f in files) {
            assertTrue(CasadocFormat.isCasadoc(f.readBytes().copyOf(8)))
            val id = (f.inputStream().use(library::import) as ImportResult.Added).id
            assertEquals(f.nameWithoutExtension, library.open(id).manifest.title)
            assertEquals("2026-12-24", library.open(id).manifest.date)
        }
        assertArrayEquals(bytes, t.entry.file.readBytes())
        assertNoLeftovers()
    }

    @Test fun baseTemplatesArriveOnce() {
        val all = templates()
        assertEquals(setOf("Diario.md", "Spese.csv"), all.prepare("it").map { it.name }.toSet())
        assertEquals("# Diario", File(all.folder, "Diario.md").readText())
        File(all.folder, "Diario.md").delete()
        File(all.folder, "Spese.csv").writeText("cambiato")
        assertEquals(emptyList<File>(), templates().prepare("it"))
        assertEquals(listOf("Spese.csv"), all.list()!!.map { it.name })
        // a richiesta tornano solo quelli che mancano
        assertEquals(listOf("Diario.md"), all.restore("it").map { it.name })
        assertEquals("cambiato", File(all.folder, "Spese.csv").readText())
        assertNoLeftovers()
    }

    @Test fun fileAlreadyThereIsKept() {
        own("Diario.md", "il mio".toByteArray())
        val all = templates()
        assertEquals(listOf("Spese.csv"), all.prepare("it").map { it.name })
        assertEquals("il mio", File(all.folder, "Diario.md").readText())
    }

    @Test fun otherLanguagesFallBackToEnglish() {
        val both = templates(italian + ("en/Diary.md" to "# Diary"))
        assertEquals(listOf("Diario.md", "Spese.csv"), both.builtIn("it").map { it.name })
        assertEquals(listOf("Diary.md"), both.builtIn("de").map { it.name })
        assertEquals("# Diary", both.builtIn("de")[0].open().reader().readText())
        assertEquals(7L, both.builtIn("de")[0].entry.size)
        // se manca anche l'inglese, l'italiano
        assertEquals(listOf("Diario.md", "Spese.csv"), templates(italian + ("fr/Journal.md" to "# Journal")).builtIn("de").map { it.name })
    }

    @Test fun countMatchesWhatTheScreenShows() {
        val all = templates()
        // senza accesso ai file solo quelli di base; prima della prima apertura anche quelli che arriveranno
        assertEquals(2, all.count("it", granted = false))
        assertEquals(2, all.count("it", granted = true))
        own("Mio.txt", "x".toByteArray())
        assertEquals(3, all.count("it", granted = true))
        all.prepare("it")
        File(all.folder, ".nascosto").writeText("x")
        File(all.folder, "Lavoro/Contratto.md").apply { parentFile!!.mkdirs() }.writeText("x")
        File(all.folder, "Vuota").mkdirs()
        assertEquals(4, all.count("it", granted = true))
        // chi cancella quelli di base non se li ritrova contati
        File(all.folder, "Spese.csv").delete()
        assertEquals(3, all.count("it", granted = true))
    }

    @Test fun guideKnowsOwnTemplates() {
        val all = templates(italian + ("en/Diary.md" to "# Diary"))
        assertFalse(all.hasOwn())
        all.prepare("it")
        all.restore("en")
        File(all.folder, ".nascosto").writeText("x")
        File(all.folder, "Vuota").mkdirs()
        assertFalse(all.hasOwn())
        assertEquals(listOf("Vuota", "Diario.md", "Diary.md", "Spese.csv"), all.list()!!.map { it.name })
        val inside = File(all.folder, "Vuota/Diario.md").apply { writeText("mio") }
        assertTrue(all.hasOwn())
        assertEquals(listOf("Diario.md"), all.list(inside.parentFile!!)!!.map { it.name })
    }

    @Test fun shotLandsWithAFreeName() {
        val names = List(2) {
            val shot = place.shot("jpg").apply { writeText("foto $it") }
            place.land(shot, "Foto.jpg").name
        }
        assertEquals(listOf("Foto.jpg", "Foto (2).jpg"), names)
        assertEquals("foto 0", File(place.folder, "Foto.jpg").readText())
        assertNoLeftovers()
        // in Documenti il file si sposta
        val shot = File(temp.root, "scatto.mp4").apply { writeBytes(Samples.MP4) }
        val id = library.createFile(shot, "Video del 24 dicembre 2026.mp4", null)
        assertFalse(shot.exists())
        assertEquals("Video del 24 dicembre 2026.mp4", library.file(id)!!.name)
        assertArrayEquals(Samples.MP4, library.file(id)!!.readBytes())
    }

    @Test fun placeSurvivesTheApp() {
        for (x in listOf(NewPlace.Documents(null), NewPlace.Documents("abc"), place)) assertEquals(x, NewPlace.decode(x.encoded()))
    }

    // di ogni riga dei modelli Markdown solo il segno con cui comincia
    private fun shapes(language: String) = File("src/main/assets/templates/$language").listFiles()!!.filter { it.extension == "md" }
        .map { f -> f.readLines().map { Regex("^(#+|- \\[ ]|-|\\d\\.) |^").find(it)!!.value } }.toSet()

    @Test fun shippedTemplatesAreReadable() {
        val italian = File("src/main/assets/templates/it").list()!!.toSet()
        assertEquals(setOf("Cose da fare.md", "Lista della spesa.md", "Verbale di riunione.md", "Diario.md", "Spese.csv"), italian)
        // una cartella per ogni lingua dell'app, coi nomi che usa Templates
        val languages = AppLanguage.all.map { it.language }.toSet()
        assertEquals(languages, File("src/main/assets/templates").list()!!.toSet())
        for (language in languages) {
            val files = File("src/main/assets/templates/$language").listFiles()!!.sortedBy { it.name }
            assertEquals(language, 5, files.size)
            for (f in files) assertNull(f.name, FileNames.problem(f.name))
            val table = files.single { it.extension == "csv" }.readText()
            assertEquals(language, 5, CsvTable.parse(table, if (language in setOf("en", "ja", "zh", "ko")) ',' else ';')!!.columnCount)
            // stessa struttura dell'italiano: titoli, caselle ed elenchi
            assertEquals(language, shapes("it"), shapes(language))
        }
    }
}
