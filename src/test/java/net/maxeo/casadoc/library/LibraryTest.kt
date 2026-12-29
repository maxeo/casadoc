package net.maxeo.casadoc.library

import net.maxeo.casadoc.Samples
import net.maxeo.casadoc.Samples.Entry
import net.maxeo.casadoc.Samples.archive
import net.maxeo.casadoc.Samples.entry
import net.maxeo.casadoc.Samples.manifest
import net.maxeo.casadoc.edit.SafeFile
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.CasadocReader
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.l10n.Texts
import net.maxeo.casadoc.l10n.XmlTexts
import org.junit.Assert.assertArrayEquals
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
import java.time.OffsetDateTime
import java.util.Locale

class LibraryTest {
    @get:Rule val temp = TemporaryFolder()
    private var time = OffsetDateTime.parse("2026-12-21T10:00:00+01:00")
    private val root by lazy { temp.newFolder("library") }
    private val library by lazy { Library(root, { time.also { time = time.plusSeconds(1) } }) }

    private fun import(data: ByteArray) = library.import(data.inputStream())
    private fun added(data: ByteArray) = (import(data) as ImportResult.Added).id
    private fun export(id: String) = File(temp.root, "uscita.casadoc").also { library.export(id, it) }.readBytes()
    private fun leftovers() = File(root, ".temp").list()!!.toList()

    /** Chi ricorda qualcosa di un file lo ritrova anche se ha cambiato nome, è nel cestino, o non c'è più. */
    @Test fun ownerSurvivesNameAndTrash() {
        val folder = library.createFolder("Salute", null)
        val id = library.createFile("x".byteInputStream(), "a.txt", folder)
        fun owner() = Library.ownerIn(root.walk().single { it.isFile && it.parentFile!!.name == Library.FILE }.path)
        assertEquals(id, owner())
        library.rename(id, "b")
        assertEquals(id, owner())
        library.trash(id)
        assertEquals(id, owner())
        library.restore(id)
        library.deleteFolder(folder)
        assertEquals("dentro una cartella del cestino", id, owner())
        for (other in listOf("/storage/emulated/0/Foto/a.jpg", "/x/library/documents/a.jpg", "/x/library/trash/b/a.jpg")) assertEquals(other, Library.ownerIn(other))
    }

    @Test fun sizeCountsEverythingInside() {
        val id = (library.import(Samples.full().inputStream()) as ImportResult.Added).id
        val content = library.open(id).folder
        val inside = content.walkTopDown().filter { it.isFile && (it.parentFile!!.name in setOf("audio", "images", "attachments") || it.name == "testo.md") }.sumOf { it.length() }
        assertTrue(File(content, "images").list()!!.isNotEmpty())
        assertEquals(inside, library.list().single().size)
    }

    /** Una nota nuova lasciata bianca se ne va; appena c'è qualcosa, anche solo il titolo, resta. */
    @Test fun onlyBlankNotesLeave() {
        fun note() = library.create("Appunti del 21 dicembre")
        val blank = note()
        val written = note().also { library.saveText(it, "latte") }
        val titled = note().also { library.rename(it, "Spesa") }
        val attached = note().also { library.addAttachment(it, "x".byteInputStream(), "a.txt", "text/plain") }
        val file = library.createFile("x".byteInputStream(), "Appunti del 21 dicembre", null)
        assertTrue(library.deleteIfBlank(blank, "Appunti del 21 dicembre"))
        for (id in listOf(written, titled, attached, file, blank)) assertFalse(library.deleteIfBlank(id, "Appunti del 21 dicembre"))
        assertEquals(setOf(written, titled, attached, file), library.list().map { it.id }.toSet())
        // svuotata, torna una nota bianca
        library.saveText(written, " \n")
        assertTrue(library.deleteIfBlank(written, "Appunti del 21 dicembre"))
    }

    @Test fun reopeningNeverDuplicatesNorOverwrites() {
        val id = added(Samples.full())
        assertEquals(id, (import(Samples.full()) as ImportResult.Existing).id)
        // modificato qui: lo stesso file riapre la copia con le modifiche
        library.saveText(id, "Cambiato qui")
        val again = import(Samples.full()) as ImportResult.Existing
        assertTrue(again.edited)
        assertEquals("Cambiato qui", library.open(again.id).text)
        // il file uscito da qui si riconosce
        val out = export(id)
        assertFalse((import(out) as ImportResult.Existing).edited)
        assertEquals(1, library.list().size)
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun differentContentAsks() {
        val id = added(Samples.valid())
        library.saveText(id, "Mio")
        val conflict = import(Samples.valid("Altro testo")) as ImportResult.Conflict
        assertEquals(id, conflict.pending.existing.id)
        assertTrue(conflict.pending.existingEdited)
        assertEquals("Mio", library.open(id).text)
        val copy = library.keepBoth(conflict.pending)
        assertEquals("Altro testo", library.open(copy).text)
        assertEquals(2, library.list().size)
        library.delete(copy)
        assertEquals(id, library.replace((import(Samples.valid("Terzo")) as ImportResult.Conflict).pending))
        assertEquals("Terzo", library.open(id).text)
        library.discard((import(Samples.valid("Quarto")) as ImportResult.Conflict).pending)
        assertEquals("Terzo", library.open(id).text)
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun filesStayAsTheyAre() {
        val pdf = "%PDF-1.7 finto".toByteArray()
        val folder = library.createFolder("Moduli", null)
        val id = (library.importFile(pdf.inputStream(), "Modulo di prova.PDF", "application/pdf", folder) as ImportResult.Added).id
        val d = library.list().single()
        assertEquals(listOf("Modulo di prova.PDF", folder, pdf.size.toLong(), false), listOf(d.title, d.folder, d.size, d.touched))
        assertArrayEquals(pdf, d.file!!.readBytes())
        assertEquals(listOf("file", "info.json"), File(root, "documents/$id").list()!!.sorted())
        assertEquals(id, library.idOf(d.file!!))
        assertFalse(library.exists(id))
        // lo stesso PDF riapre quello che c'è, anche se intanto è cambiato di nome
        assertFalse((library.importFile(pdf.inputStream(), "Altro nome.pdf", null) as ImportResult.Existing).edited)
        library.rename(id, "Contratto")
        assertEquals(id, (library.importFile(pdf.inputStream(), "Altro nome.pdf", null) as ImportResult.Existing).id)
        assertEquals("Contratto.PDF", library.file(id)!!.name)
        // un altro con lo stesso nome non lo tocca
        val other = (library.importFile("%PDF-1.7 altro".byteInputStream(), "contratto.pdf", null, folder) as ImportResult.Added).id
        assertEquals("contratto (2).pdf", library.file(other)!!.name)
        // senza estensione la dicono i primi byte, o il tipo
        fun named(name: String, data: ByteArray, type: String?) = library.file((library.importFile(data.inputStream(), name, type) as ImportResult.Added).id)!!.name
        assertEquals("Scansione.jpg", named("Scansione", Samples.JPEG, null))
        assertEquals("Foglio.docx", named("Foglio", byteArrayOf(1), "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
        assertEquals("LEGGIMI", named("LEGGIMI", byteArrayOf(65), "text/plain"))
        assertEquals("a-b-c.txt", named("a/b\\c.txt", byteArrayOf(66), null))
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun oldWrappedFilesAreRecognized() {
        // come faceva l'app una volta: il PDF fra gli allegati di un casadoc
        val pdf = "%PDF-1.7 vecchio".toByteArray()
        val id = library.create("Vecchio")
        library.addAttachment(id, pdf.inputStream(), "Vecchio.pdf", null)
        val info = File(root, "documents/$id/info.json")
        info.writeText(info.readText().replace(Regex("\"digests\"\\s*:\\s*\\[\\s*]"), "\"digests\":[\"pdf:${SafeFile.digest(pdf)}\"]"))
        assertEquals(id, (library.importFile(pdf.inputStream(), "Vecchio.pdf", null) as ImportResult.Existing).id)
        assertEquals("Vecchio", library.open(id).manifest.title)
        assertEquals(library.open(id).manifest.attachments.single().id, library.firstShown(id))
    }

    @Test fun newFilesAndTheirNames() {
        val folder = library.createFolder("Note", null)
        fun new(name: String, folder: String? = null) = library.createFile(ByteArray(0).inputStream(), name, folder)
        fun name(id: String) = library.file(id)!!.name
        // due file nuovi sono uguali, ma sono due documenti
        val a = new("Testo.md", folder)
        val b = new("testo.MD", folder)
        val c = new("Testo.md")
        assertEquals(listOf("Testo.md", "testo (2).MD", "Testo.md"), listOf(a, b, c).map(::name))
        assertEquals(mapOf(a to folder, b to folder, c to null), library.list().associate { it.id to it.folder })

        // si cambia solo se è ancora quello che ci si aspetta
        assertFalse(library.replaceFile(a, "perso".toByteArray()) { false })
        assertEquals(0L, library.file(a)!!.length())
        assertTrue(library.replaceFile(a, "pane\nlatte".toByteArray()) { it.length() == 0L })
        assertEquals("pane\nlatte", library.file(a)!!.readText())
        assertEquals(a, library.list().first().id)

        fun renamed(old: String, typed: String) = Library.renamed(old, typed)
        assertEquals("lista.txt", renamed("a.txt", "lista"))
        assertEquals("lista.md", renamed("a.txt", "lista.md"))
        assertEquals("versione 2.1.txt", renamed("a.txt", "versione 2.1"))
        assertEquals("Foto.JPG", renamed("a.jpg", "Foto.JPG"))
        assertEquals("dati.tar.gz", renamed("a.tar.gz", "dati"))
        assertEquals("dati", renamed("LEGGIMI", "dati"))
        assertThrows(CasadocException::class.java) { library.rename(a, " ") }
        // il nome preso, anche spostando
        library.rename(a, "TESTO (2)")
        assertEquals("TESTO (2) (2).md", name(a))
        library.rename(a, "Testo")
        library.moveTo(null, listOf(a))
        assertEquals("Testo (2).md", name(a))
        assertEquals("Testo.md", name(c))
        library.moveTo(null, listOf(a, c))
        assertEquals("Testo (2).md", name(a))
        assertTrue(Library.realName("è".repeat(200) + ".tar.gz").let { it.endsWith(".tar.gz") && it.toByteArray().size <= 200 })
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun cartellaColNumero() {
        val first = library.createFolder("Pagine", null, numbered = true)
        val second = library.createFolder("pagine", null, numbered = true)
        // dentro un'altra cartella il nome è libero
        val inside = library.createFolder("Pagine", first, numbered = true)
        assertEquals(listOf("Pagine", "pagine (2)", "Pagine"), listOf(first, second, inside).map { library.folders()[it]!!.name })
        assertThrows(net.maxeo.casadoc.format.CasadocException::class.java) { library.createFolder("Pagine", null) }
    }

    @Test fun filesGoToTheTrashAndBack() {
        val folder = library.createFolder("Note", null)
        fun new(text: String) = library.createFile(text.byteInputStream(), "Nota.txt", folder)
        val alone = new("prima")
        library.trash(alone)
        assertEquals(emptyList<DocumentSummary>(), library.list())
        val t = library.trashed().single()
        assertEquals(listOf("Nota.txt", 5L, true, "CasaDoc/Note"), listOf(t.title, t.size, t.file, t.from))
        // intanto il nome l'ha preso un altro
        val other = new("dopo")
        library.restore(alone)
        assertEquals(mapOf(alone to "Nota (2).txt", other to "Nota.txt"), library.list().associate { it.id to it.title })
        assertEquals("prima", library.file(alone)!!.readText())

        library.deleteFolder(folder)
        assertEquals(2, library.trashed().single().documents)
        assertEquals(9L, library.trashed().single().size)
        library.restore(library.trashed().single().id)
        assertEquals(setOf("Nota (2).txt", "Nota.txt"), library.list().map { it.title }.toSet())
        assertEquals("Note", library.folders().path(library.list().first().folder).substringAfter('/'))
        library.trash(alone)
        library.deleteTrashed(alone)
        assertEquals(listOf(other), library.list().map { it.id })
        // una voce rovinata si vede, e si può eliminare
        library.file(other)!!.delete()
        assertEquals(listOf("File non leggibile", ""), library.list().single().let { listOf(it.title, it.kind) })
        library.trash(other)
        assertEquals("File non leggibile", library.trashed().single().title)
    }

    @Test fun filesAreSearched() {
        fun found(id: String, query: String) = Search.matches(library.searchable(id), query)
        val note = library.createFile("comprare il càvolo".byteInputStream(), "Spesa.txt", null)
        assertTrue(found(note, "cavolo") && found(note, "spesa"))
        val wide = library.createFile("perché no".toByteArray(Charsets.UTF_16).inputStream(), "Largo.txt", null)
        assertTrue(found(wide, "perché"))
        val photo = library.createFile((Samples.JPEG + "nascosto".toByteArray()).inputStream(), "Mare.jpg", null)
        assertTrue(found(photo, "mare"))
        assertFalse(found(photo, "nascosto"))
        // di un testo enorme si guarda solo l'inizio
        val long = library.createFile(("inizio " + "x".repeat(1_100_000) + " fine").byteInputStream(), "Lungo.log", null)
        assertTrue(found(long, "inizio"))
        assertFalse(found(long, "fine"))
    }

    @Test fun interruptedRecordingsAreNotDoubled() {
        fun audio() = File(temp.root, "voce.ogg").apply { writeBytes(Samples.OGG) }
        val folder = library.createFolder("Voci", null)
        repeat(2) { assertEquals("r1", library.createFile(audio(), "Riunione: 1.ogg", folder, "r1")) }
        assertFalse(File(temp.root, "voce.ogg").exists())
        assertEquals("Riunione- 1.ogg", library.list().single().title)
        assertArrayEquals(Samples.OGG, library.file("r1")!!.readBytes())
        // eliminata prima che si riprovasse: non torna
        library.trash("r1")
        library.createFile(audio(), "Riunione.ogg", null, "r1")
        assertEquals(0, library.list().size)
        // fermandosi prima di spostare l'audio resta il posto vuoto, e si riprova lì
        File(root, "documents/r2/file").mkdirs()
        assertEquals("Riunione.ogg", library.createFile(audio(), "Riunione.ogg", null, "r2").let { library.file(it)!!.name })
    }

    @Test fun attachmentsAndTheirNames() {
        val id = library.create("Allegati")
        for ((name, data) in listOf("Foto.JPG" to Samples.JPEG, ".gitignore" to byteArrayOf(65), "dati.tar.gz" to byteArrayOf(66), "LEGGIMI" to byteArrayOf(67), "Lettera.docx" to byteArrayOf(0x50, 0x4b, 3, 4, 0, 0)))
            library.addAttachment(id, data.inputStream(), name, "application/octet-stream")
        val all = library.open(id).manifest.attachments
        assertEquals(listOf("Foto.JPG", ".gitignore", "dati.tar.gz", "LEGGIMI", "Lettera.docx"), all.map(Library::nameOf))
        assertEquals("Lettera", all.last().title)
        assertEquals("application/vnd.openxmlformats-officedocument.wordprocessingml.document", all.last().type)
        assertEquals(FileKind.PAGE, library.kindOf(library.open(id).file(all.last().file), all.last().type))
        // si cambia solo se è ancora quello che ci si aspetta
        val item = all.last().id
        assertFalse(library.replaceAttachment(id, item, "perso".toByteArray()) { false })
        assertTrue(library.replaceAttachment(id, item, "nuovo".toByteArray()) { it.length() == 6L })
        assertEquals("nuovo", library.attachment(id, item)!!.readText())
        assertEquals(5, File(library.open(id).folder, "attachments").list()!!.size)
        export(id)
        library.deleteItem(id, Library.Collection.ATTACHMENTS, item)
        assertEquals(null, library.attachment(id, item))
        assertThrows(CasadocException::class.java) { library.replaceAttachment(id, item, ByteArray(0)) { true } }
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun officeFilesAndArchives() {
        val word = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        val zip = byteArrayOf(0x50, 0x4b, 3, 4)
        assertEquals(FileKind.PAGE, FileTypes.kindOf(zip, "senza-nome", word))
        assertEquals(FileKind.ARCHIVE, FileTypes.kindOf(zip, "a.ZIP"))
        assertEquals(FileKind.OTHER, FileTypes.kindOf(zip, "a.qualcosa"))
        assertEquals(FileKind.PAGE, FileTypes.kindOf("From: a@b.it".toByteArray(), "a.eml"))
        assertEquals(FileKind.PAGE, FileTypes.kindOf("a;b".toByteArray(), "a.csv"))
        // un nome da testo non basta
        assertEquals(FileKind.OTHER, FileTypes.kindOf(byteArrayOf(1, 0, 2, 0), "a.txt"))
        assertEquals(FileKind.PDF, FileTypes.kindOf("%PDF-1.5".toByteArray(), "logo.ai"))
        assertEquals(FileKind.VIDEO, FileTypes.kindOf(ByteArray(512) { if (it % 188 == 0) 0x47 else 0 }, "a.ts"))
        assertEquals(FileKind.PAGE, FileTypes.kindOf("const a = 1".toByteArray(), "a.ts"))
        assertEquals(FileKind.ARCHIVE, FileTypes.kindOf(byteArrayOf(0x1f, 0x8b.toByte(), 8), "a.tar.gz"))
        assertEquals(FileKind.OTHER, FileTypes.kindOf(byteArrayOf(9, 0, 9), "a.dat"))
    }

    @Test fun whatIsDeletedGoesThroughDispose() {
        val gone = ArrayList<List<String>>()
        fun names(f: File) = f.walkTopDown().filter { it.isFile }.map { it.readText() }.filter { it.startsWith("segreto") }.toList()
        // chi butta può non finire: al prossimo avvio ci si riprova
        fun open(finish: Boolean) = Library(root, dispose = { f -> gone += names(f); if (finish) f.deleteRecursively() })
        var library = open(finish = false)
        val id = library.create("Prova")
        val first = library.addAttachment(id, "segreto uno".byteInputStream(), "uno.txt", null)
        library.addAttachment(id, "segreto due".byteInputStream(), "due.txt", null)
        library.deleteItem(id, Library.Collection.ATTACHMENTS, first)
        assertEquals(listOf(listOf("segreto uno")), gone)
        library.delete(id)
        assertEquals(listOf("segreto due"), gone.last())
        assertEquals(emptyList<DocumentSummary>(), library.list())
        assertEquals(2, leftovers().size)

        gone.clear()
        library = open(finish = true)
        assertEquals(emptyList<DocumentSummary>(), library.list())
        assertEquals(setOf("segreto uno", "segreto due"), gone.flatten().toSet())
        assertEquals(emptyList<String>(), leftovers())
    }

    /** Un documento nuovo dice la lingua dell'app; cambiandola dopo, il suo resta com'è. */
    @Test fun `un documento nuovo ha la lingua dell'app`() {
        val before = Texts.current
        fun language(id: String) = (library.open(id).manifest.raw["lingua"] as JsonText).value
        try {
            val made = listOf("values-it" to "it", "values" to "en", "values-es" to "es", "values-fr" to "fr", "values-de" to "de", "values-pt-rBR" to "pt-BR",
                "values-ja" to "ja", "values-zh-rCN" to "zh-CN", "values-ko" to "ko").map { (folder, tag) ->
                Texts.current = XmlTexts(folder, Locale.forLanguageTag(tag))
                val file = library.createFile("a".byteInputStream(), "$tag.txt", null)
                val ids = listOf(library.create(tag), library.putInCasadoc(listOf(file), emptyList(), "$tag 2", null, Progress()))
                assertEquals(listOf(tag, tag), ids.map(::language))
                tag to ids[0]
            }
            for ((tag, id) in made) {
                library.rename(id, "Altro")
                assertEquals(tag, language(id))
            }
        } finally {
            Texts.current = before
        }
    }

    @Test fun trashedDocumentsComeBack() {
        val id = library.create("Da ritrovare")
        val folder = library.createFolder("Bollette", null)
        library.moveTo(folder, listOf(id))
        library.trash(id)
        assertEquals(emptyList<DocumentSummary>(), library.list())
        val gone = library.trashed().single()
        assertEquals(listOf(id, "Da ritrovare", "CasaDoc/Bollette"), listOf(gone.id, gone.title, gone.from))
        library.tidyTrash(30)
        library.restore(id)
        assertEquals(listOf(id to folder), library.list().map { it.id to it.folder })
        assertEquals(emptyList<TrashedEntry>(), library.trashed())

        library.trash(id)
        library.deleteTrashed(id)
        assertEquals(emptyList<TrashedEntry>(), library.trashed())
        assertThrows(CasadocException::class.java) { library.restore(id) }
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun refusedFilesLeaveNothing() {
        assertThrows(CasadocException::class.java) { import(Samples.full().copyOf(5000)) }
        assertThrows(CasadocException::class.java) { import(archive(manifest(), entry("testo.md", "x"), Entry("../x", ByteArray(1)))) }
        assertEquals(emptyList<DocumentSummary>(), library.list())
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun editsKeepWhatIsUnknown() {
        val id = added(Samples.full())
        assertTrue(library.setCheckbox(id, 0, "Chiedere degli esami", true))
        assertFalse(library.setCheckbox(id, 0, "Un'altra", true))
        library.rename(id, "  Titolo\nnuovo ")
        library.addAttachment(id, Samples.JPEG.inputStream(), "Foto di prova à.JPG", "image/*")
        library.addAttachment(id, "ciao".byteInputStream(), "senza estensione", null)
        library.renameItem(id, Library.Collection.AUDIO, "a1", "Altro nome")
        library.deleteItem(id, Library.Collection.ATTACHMENTS, "b1")
        val recording = File(root, "rec.ogg").apply { writeBytes(Samples.OGG) }
        library.addAudio(id, recording, "nuova", "Registrazione 2", "2026-12-21T10:00:00+01:00", 12.3456)
        assertFalse(recording.exists())

        val d = library.open(id)
        assertEquals("Titolo nuovo", d.manifest.title)
        assertEquals(listOf("Altro nome", "Registrazione 2"), d.manifest.audio.map { it.title })
        assertEquals(12.3, d.manifest.audio[1].duration, 0.0)
        assertEquals(listOf("Foto di prova à" to "image/jpeg", "senza estensione" to "application/octet-stream"), d.manifest.attachments.map { it.title to it.type })
        assertFalse(d.file("attachments/b1.mp4").exists())

        val folder = temp.newFolder()
        val out = CasadocReader(folder).read(export(id).inputStream())
        val raw = File(folder, "casadoc.json").readText()
        for (x in listOf("\"x\": 1.50", "1e3", "\"sconosciuto\": \"resta\"", "\"evidenziatore\"", "\"modificato\": \"2026-12-21T10:00")) assertTrue(x, x in raw)
        assertEquals("{\"non\": \"capito\"}", File(folder, "altro.json").readText())
        assertArrayEquals(ByteArray(70_000) { (it * 13).toByte() }, File(folder, "extensions/evidenziatore/sotto/dati.bin").readBytes())
        assertTrue("- [x] Chiedere degli esami" in out.text!!)
    }

    @Test fun readOnlyDocuments() {
        for (data in listOf(Samples.full(""","richiede":["lavagna"]"""), Samples.full(kind = "raccolta"))) {
            val id = added(data)
            assertFalse(library.open(id).canEdit)
            assertThrows(CasadocException::class.java) { library.saveText(id, "x") }
            assertThrows(CasadocException::class.java) { library.setCheckbox(id, 0, "Chiedere degli esami", true) }
            assertThrows(CasadocException::class.java) { library.rename(id, "x") }
            assertThrows(CasadocException::class.java) { library.addAttachment(id, "x".byteInputStream(), "x", null) }
            // scaricarlo si può sempre, uguale
            assertEquals(CasadocReader().read(data.inputStream()).digest, CasadocReader().read(export(id).inputStream()).digest)
            library.delete(id)
        }
    }

    @Test fun visitsOnlyTickTodos() {
        val id = added(Samples.visit())
        assertTrue(Search.matches(library.searchable(id), "nella seconda"))   // solo nel dialogo, non in testo.md
        assertThrows(CasadocException::class.java) { library.saveText(id, "x") }
        library.setTodo(id, "d1", true)
        library.setTodo(id, "d2", false)
        library.rename(id, "Visita rinominata")
        val d = library.open(id)
        assertEquals(listOf(true, false), d.visit!!.todos.map { it.done })
        assertTrue("- [x] Prenotare il controllo (23 dicembre" in d.text!!)
        assertTrue("- [ ] Comprare l'acqua" in d.text!!)
        assertTrue(d.text!!.startsWith("# Visita rinominata\n"))
        val raw = d.file("visit.json").readText()
        assertTrue("\"campoNuovo\": \"resta\"" in raw && "\"extra\": 7" in raw)
        CasadocReader().read(export(id).inputStream())
        library.delete(id)
        // cambia solo la spunta: le sezioni restano com'erano scritte, e una visita della versione 1 resta tale
        for (text in listOf(Samples.VISIT, Samples.VISIT_V1)) {
            val visit = added(Samples.visit(text))
            library.setTodo(visit, "d1", true)
            assertEquals(Json.parse(text.replaceFirst("\"done\":false", "\"done\":true")), Json.parse(library.open(visit).file("visit.json").readText()))
            library.delete(visit)
        }
    }

    @Test fun sectionsAreSearched() {
        val id = added(Samples.visit())
        for (x in listOf("decisioni", "pavimento", "parete nord", "due mani", "consegna", "ditta inventata", "12,5")) assertTrue(x, Search.matches(library.searchable(id), x))
        library.delete(id)
        assertTrue(Search.matches(library.searchable(added(Samples.visit(Samples.VISIT_V1))), "lotto prova1"))
    }

    @Test fun interruptedReplaceIsRepaired() {
        val id = added(Samples.valid())
        // ucciso fra le due rinomine: il documento di prima torna al suo posto
        File(root, "documents/$id").renameTo(File(root, "documents/$id.replaced"))
        File(root, ".temp/avanzo").mkdirs()
        val restarted = Library(root)
        assertEquals(listOf(id), restarted.list().map { it.id })
        assertEquals(emptyList<String>(), leftovers())
        // ucciso dopo: vale quello nuovo
        File(root, "documents/$id").copyRecursively(File(root, "documents/$id.replaced"))
        assertEquals(listOf(id), Library(root).list().map { it.id })
        assertFalse(File(root, "documents/$id.replaced").exists())
    }

    @Test fun newDocumentsAndOrder() {
        val first = library.create("Primo")
        val second = library.create("Secondo")
        assertEquals(listOf(second, first), library.list().map { it.id })
        library.saveText(first, "# Primo\n\nTesto **forte**")
        assertEquals(listOf(first, second), library.list().map { it.id })
        assertEquals("Testo forte", library.list()[0].preview)
        library.saveText(first, "# Primo\n\nTesto **forte**")   // uguale: non è una modifica
        assertTrue(Search.matches(library.searchable(first), "FORTE"))
        CasadocReader().read(export(first).inputStream())
        assertThrows(CasadocException::class.java) { library.create(" \n ") }
        assertThrows(CasadocException::class.java) { library.saveText(first, "x".repeat(1024 * 1024 + 1)) }
        assertEquals("a-b- c.casadoc", Library.fileName("a/b? c...", ".casadoc"))
    }

    @Test fun `la creazione resta distinta dall'ultima modifica`() {
        val id = library.create("Nuovo")
        val born = library.list().single().created!!
        library.saveText(id, "Cambiato")
        val d = library.list().single()
        assertEquals(born, d.created)
        assertTrue(d.changed > born)
        // anche i file e i casadoc che arrivano nascono qui, e chi ne prende il posto resta nato quando era nato
        val file = (library.importFile("x".byteInputStream(), "a.txt", "text/plain") as ImportResult.Added).id
        assertNotNull(library.list().first { it.id == file }.created)
        val other = added(Samples.valid())
        val first = library.list().first { it.id == other }.created
        library.saveText(other, "Mio")
        assertEquals(other, library.replace((import(Samples.valid("Terzo")) as ImportResult.Conflict).pending))
        assertEquals(first, library.list().first { it.id == other }.created)
    }

    @Test fun `per i documenti di prima vale solo una data vera`() {
        // fino alla 0.4.8 info.json non aveva la creazione
        fun forget(id: String) = File(root, "documents/$id/info.json").let { it.writeText(it.readText().replace(Regex(",?\\s*\"created\"\\s*:\\s*\\d+"), "")) }
        fun created(id: String) = library.list().first { it.id == id }.created
        // mai cambiato: è nato quando è arrivato
        val arrived = added(Samples.valid())
        forget(arrived)
        assertEquals(library.list().first { it.id == arrived }.changed, created(arrived))
        // cambiato: vale «creato» scritto nel casadoc
        val written = added(archive(manifest(""","creato":"2026-12-01T09:00:00+01:00"""", title = "Altro"), entry("testo.md", "Testo")))
        library.saveText(written, "Cambiato")
        forget(written)
        assertEquals(OffsetDateTime.parse("2026-12-01T09:00:00+01:00").toInstant().toEpochMilli(), created(written))
        // un file cambiato non ha niente: non si copia l'ultima modifica
        val file = (library.importFile("x".byteInputStream(), "b.txt", "text/plain") as ImportResult.Added).id
        library.replaceFile(file, "y".toByteArray()) { true }
        forget(file)
        assertNull(created(file))
    }

    @Test fun foldersKeepDocuments() {
        val home = library.createFolder("Casa", null)
        val bills = library.createFolder("Bol/lette", home)
        assertEquals("CasaDoc/Casa/Bol-lette", library.folders().path(bills))
        assertThrows(CasadocException::class.java) { library.createFolder("casa", null) }
        val id = added(Samples.valid())
        val before = library.list().single()
        library.moveTo(bills, listOf(id))
        assertEquals(before.copy(folder = bills), library.list().single())
        // la cartella resta anche dopo una modifica e una copia uscita
        library.saveText(id, "Mio")
        export(id)
        assertEquals(bills, library.list().single().folder)
        // e se il documento viene sostituito da un file
        library.replace((import(Samples.valid("Altro testo")) as ImportResult.Conflict).pending)
        assertEquals(bills, library.list().single().folder)
        assertThrows(CasadocException::class.java) { library.moveTo(bills, emptyList(), listOf(home)) }
        library.renameFolder(home, "Vecchia")
        assertEquals("CasaDoc/Vecchia/Bol-lette", library.folders().path(bills))
        assertEquals(emptyList<String>(), leftovers())
    }

    /** Dove sta ogni documento, per titolo. */
    private fun places(l: Library = library) = l.folders().let { tree -> l.list().associate { it.title to tree.path(it.folder) } }
    private fun paths() = library.folders().let { tree -> tree.all.map { tree.path(it.id) }.toSet() }
    private fun document(title: String, folder: String?) = library.create(title).also { library.moveTo(folder, listOf(it)) }

    @Test fun deletedFoldersComeBackWhole() {
        val home = library.createFolder("Casa", null)
        val bills = library.createFolder("Bollette", home)
        val light = library.createFolder("Luce", bills)
        library.createFolder("Vuota", bills)
        document("Fuori", home)
        document("Gas", bills)
        document("Gennaio", light)
        val alone = document("Da solo", bills)
        library.trash(alone)
        val places = places()
        val paths = paths()

        library.deleteFolder(bills)
        assertEquals(mapOf("Fuori" to "CasaDoc/Casa"), places())
        assertEquals(setOf("CasaDoc/Casa"), paths())
        // una voce sola, più il documento eliminato prima
        val (gone, before) = library.trashed()
        assertEquals(listOf("Bollette", 2, "CasaDoc/Casa"), listOf(gone.title, gone.documents, gone.from))
        assertTrue(gone.size > 0)
        assertEquals(listOf(alone, null), listOf(before.id, before.documents))

        library.restore(gone.id)
        assertEquals(places, places())
        assertEquals(paths, paths())
        assertEquals(listOf(alone), library.trashed().map { it.id })
        library.restore(alone)
        assertEquals("CasaDoc/Casa/Bollette", places()["Da solo"])
        assertEquals(emptyList<TrashedEntry>(), library.trashed())
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun emptyFoldersGoToTheTrashToo() {
        library.deleteFolder(library.createFolder("Vuota", null))
        assertEquals(emptySet<String>(), paths())
        val gone = library.trashed().single()
        assertEquals(listOf("Vuota", 0, 0L, "CasaDoc"), listOf(gone.title, gone.documents, gone.size, gone.from))
        library.restore(gone.id)
        assertEquals(setOf("CasaDoc/Vuota"), paths())
    }

    @Test fun restoredFoldersFindAPlace() {
        val home = library.createFolder("Casa", null)
        val bills = library.createFolder("Bollette", home)
        document("Gas", bills)
        library.deleteFolder(bills)
        // il nome intanto è di un'altra cartella
        library.createFolder("bollette", home)
        library.createFolder("Bollette (2)", home)
        library.restore(library.trashed().single().id)
        assertEquals(mapOf("Gas" to "CasaDoc/Casa/Bollette (3)"), places())
        // la cartella di sopra non c'è più
        library.deleteFolder(bills)
        library.deleteFolder(home)
        library.restore(library.trashed().single { it.documents == 1 }.id)
        assertEquals(mapOf("Gas" to "CasaDoc/Bollette (3)"), places())
        assertEquals(setOf("CasaDoc/Bollette (3)"), paths())
    }

    @Test fun interruptedFolderDeletionLosesNothing() {
        val home = library.createFolder("Casa", null)
        val bills = library.createFolder("Bollette", home)
        val first = document("Primo", home)
        document("Secondo", bills)
        val places = places()
        val index = File(root, "folders.json").readBytes()
        library.deleteFolder(home)
        // uccisa prima di riscrivere le cartelle, con un documento ancora da spostare
        File(root, "folders.json").writeBytes(index)
        val entry = File(root, "trash").listFiles()!!.single()
        assertTrue(File(entry, "documents/$first").renameTo(File(root, "documents/$first")))
        assertEquals(mapOf("Primo" to "CasaDoc/Casa"), places(Library(root)))
        assertEquals(1, library.trashed().single().documents)
        // riprovando la parte che manca è un'altra voce, e insieme rifanno tutto
        library.deleteFolder(home)
        assertEquals(emptyMap<String, String>(), places())
        library.trashed().forEach { library.restore(it.id) }
        assertEquals(places, places())
        assertEquals(setOf("CasaDoc/Casa", "CasaDoc/Casa/Bollette"), paths())

        // ripristinando subito si usano le cartelle che ci sono ancora
        library.deleteFolder(home)
        File(root, "folders.json").writeBytes(index)
        library.restore(library.trashed().single().id)
        assertEquals(places, places())
        assertEquals(2, library.folders().all.size)
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun trashedFoldersGoAwayWhole() {
        val old = library.createFolder("Vecchia", null)
        document("Dentro", old)
        val single = document("Voce di prima", null)
        library.deleteFolder(old)
        library.trash(single)
        time = time.plusDays(20)
        val recent = library.createFolder("Recente", null)
        document("Altro", recent)
        library.deleteFolder(recent)
        library.tidyTrash(30)
        assertEquals(3, library.trashed().size)
        time = time.plusDays(15)
        library.tidyTrash(30)
        val left = library.trashed().single()
        assertEquals("Recente", left.title)
        library.deleteTrashed(left.id)
        assertEquals(emptyList<String>(), File(root, "trash").list()!!.toList())
        assertEquals(emptyList<DocumentSummary>(), library.list())
        assertThrows(CasadocException::class.java) { library.restore(left.id) }
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun unreadableTrashedFolderKeepsItsDocuments() {
        val folder = library.createFolder("Casa", null)
        document("Dentro", folder)
        library.deleteFolder(folder)
        val gone = library.trashed().single()
        File(root, "trash/${gone.id}/folder.json").writeText("rotto")
        assertEquals(1, library.trashed().single().documents)
        library.restore(gone.id)
        assertEquals(mapOf("Dentro" to "CasaDoc"), places())
    }

    @Test fun brokenFoldersNeverHideDocuments() {
        val folder = library.createFolder("Casa", null)
        val id = library.create("Prova")
        library.moveTo(folder, listOf(id))
        File(root, "folders.json").writeText("rotto")
        assertEquals(null, library.list().single().folder)
        val loop = FolderTree(listOf(LibraryFolder("a", "A", "b"), LibraryFolder("b", "B", "a"), LibraryFolder("c", "C", "persa")))
        assertEquals(setOf("a", "b", "c"), loop.inside(null).map { it.id }.toSet())
    }
}
