package net.maxeo.casadoc.vault

import net.maxeo.casadoc.Samples
import net.maxeo.casadoc.VaultEditor
import net.maxeo.casadoc.edit.EditableText
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.library.Library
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

/** L'elenco della cassaforte: quello che si vede, si cerca, si sposta, si butta e si scrive. Sul disco non resta mai niente in chiaro. */
class VaultDocumentsTest {
    @get:Rule val temp = TemporaryFolder()
    private var time = 1_766_000_000_000L

    private inner class Made {
        val kit = VaultKit(temp.newFolder())
        var vault = kit.create()
        var d = VaultDocuments(vault.store, kit.library) { time++ }
        fun again() {
            vault.close()
            vault = kit.open()
            d = VaultDocuments(vault.store, kit.library) { time++ }
        }
        fun file(name: String, text: String, folder: String? = null) = d.createFile(name, folder, { SealedSource(it, text.toByteArray(), time) })
        fun row(id: String) = d.list().single { it.id == id }
        fun hidden(vararg words: String) = words.forEach { assertEquals(it, emptyList<String>(), VaultKit.find(kit.root, it)) }
    }

    @Test fun listsNotesAndFiles() {
        val x = Made()
        val note = x.d.createNote("Quaderno $WORD", null)
        x.d.saveText(note, "Testo **$WORD**".toByteArray())
        val file = x.file("conto $WORD.csv", "a;b\n1;2")
        for (turn in 0..1) {
            val rows = x.d.list()
            assertEquals("prima il cambiato più di recente", listOf(file, note), rows.map { it.id })
            assertEquals("conto $WORD.csv", rows[0].title)
            assertEquals("file/conto $WORD.csv", rows[0].path)
            assertEquals(7L, rows[0].size)
            assertEquals("Quaderno $WORD" to CasadocFormat.KIND_NOTES, rows[1].title to rows[1].kind)
            assertEquals("Testo $WORD", rows[1].preview)
            assertTrue(rows.all { it.canRename && it.trashed == null })
            x.again()
        }
        x.hidden(WORD, "Quaderno", "conto ")
    }

    @Test fun searchesInsideAndLeavesNothing() {
        val x = Made()
        val note = x.d.createNote("Quaderno", null).also { x.d.saveText(it, "Il perché di $WORD".toByteArray()) }
        val file = x.file("nota.txt", "qui c'è $WORD")
        val picture = x.d.createFile("$WORD.jpg", null, { SealedSource(it, Samples.JPEG, time) })
        val before = VaultKit.picture(x.kit.root)
        assertEquals(setOf(note, file, picture), x.d.list().map { it.id }.filter { x.d.matches(it, WORD.lowercase()) }.toSet())
        assertEquals("senza accenti", listOf(note), x.d.list().map { it.id }.filter { x.d.matches(it, "perche") })
        assertTrue(x.d.list().none { x.d.matches(it.id, "assente") })
        assertEquals("cercare non scrive niente", before, VaultKit.picture(x.kit.root))
    }

    @Test fun folders() {
        val x = Made()
        val health = x.d.createFolder("Salute $WORD", null)
        val inner = x.d.createFolder("Analisi", health)
        assertThrows(CasadocException::class.java) { x.d.createFolder("salute $WORD", null) }
        val a = x.file("a.txt", "uno")
        val b = x.file("a.txt", "due", inner)
        x.d.move(inner, listOf(a))
        assertEquals("il nome già preso si numera", setOf("a.txt", "a (2).txt"), x.d.list().map { it.title }.toSet())
        assertEquals("uno", String(x.d.read(a, x.d.textPath(a), 100)))
        assertThrows(CasadocException::class.java) { x.d.move(inner, emptyList(), listOf(health)) }
        x.d.renameFolder(inner, "Esami")
        x.d.move(null, emptyList(), listOf(inner))
        x.again()
        assertEquals(listOf("Esami", "Salute $WORD"), x.vault.store.folders().inside(null).map { it.name }.sorted())
        assertEquals(setOf(a, b), x.d.under(inner).toSet())
        x.hidden(WORD, "Esami", "Analisi")
        x.d.deleteFolder(inner)
        assertTrue(x.d.list().all { it.trashed != null })
        x.d.restore(a)
        assertNull("la sua cartella non c'è più", x.row(a).folder)
        assertNotNull(x.vault.store.folders()[health])
    }

    @Test fun aCoveredFileStaysCoveredUntilItLeaves() {
        val x = Made()
        val note = x.d.createNote("Quaderno", null).also { x.d.saveText(it, "Testo $WORD".toByteArray()) }
        val file = x.file("conto.csv", "a;b")
        val before = x.d.list().associate { it.id to it.changed }
        assertTrue("all'inizio nessuno", x.d.list().none { it.covered })
        for (id in listOf(note, file)) x.d.cover(id, true)
        x.d.cover(file, true)
        x.again()
        assertTrue(x.d.list().all { it.covered })
        assertEquals("non è una modifica del documento", before, x.d.list().associate { it.id to it.changed })
        assertEquals("nell'elenco solo il nome", "Quaderno" to "", x.row(note).run { title to preview })
        assertTrue("si cerca ancora", x.d.matches(note, WORD))
        // rinominare, spostare, scrivere, il punto a cui si era, il cestino
        val folder = x.d.createFolder("Salute", null)
        x.d.rename(file, "spese.csv")
        x.d.move(folder, listOf(file, note))
        x.d.saveText(file, "c;d".toByteArray())
        VaultPlaces(x.vault.store).run { put(file, x.d.textPath(file), "page", "3"); flush() }
        x.d.trash(file)
        x.d.restore(file)
        x.again()
        assertTrue(x.row(file).run { covered && title == "spese.csv" && this.folder == folder })
        x.hidden("covered")
        x.d.cover(note, false)
        assertEquals(false to "Testo $WORD", x.row(note).run { covered to preview })
        // fuori non resta niente, e rientrando si ricomincia
        val out = x.kit.moves(x.vault.folder).moveOut(x.vault.store, file, null)
        assertTrue(VaultKit.find(File(x.kit.root, "library"), "covered").isEmpty())
        val back = x.kit.moves(x.vault.folder).moveIn(x.vault.store, out, null)
        assertFalse(x.row(back).covered)
    }

    @Test fun theWholeVaultCovered() {
        val x = Made()
        fun all() = VaultLevel.entries.map { VaultCover.all(x.vault.store, it) }
        assertEquals("parte accesa solo in Massima", listOf(false, false, true), all())
        // anche in Massima si spegne, e la scelta degli altri livelli non la tocca
        VaultCover.setAll(x.vault.store, VaultLevel.MAXIMUM, false)
        assertEquals(listOf(false, false, false), all())
        VaultCover.setAll(x.vault.store, VaultLevel.EASY, true)
        x.d.createFolder("Salute", null)
        x.file("a.txt", "uno")
        x.again()
        assertEquals("resta col resto del catalogo", listOf(true, true, false), all())
        VaultCover.setAll(x.vault.store, VaultLevel.RECOMMENDED, false)
        VaultCover.setAll(x.vault.store, VaultLevel.MAXIMUM, true)
        x.again()
        assertEquals(listOf(false, false, true), all())
        assertEquals("Salute", x.vault.store.folders().all.single().name)
        x.hidden("covered")
        x.vault.close()
        assertThrows("per cambiarla serve aperta", VaultException::class.java) { VaultCover.setAll(x.vault.store, VaultLevel.EASY, true) }
    }

    @Test fun trashCountsTheDaysWhenOpening() {
        val x = Made()
        val old = x.file("vecchio.txt", "a")
        val fresh = x.file("nuovo.txt", "b")
        x.d.trash(old)
        time += 29 * DAY
        x.d.trash(fresh)
        x.again()
        x.d.tidyTrash()
        assertEquals(2, x.d.list().size)
        time += 2 * DAY
        x.d.tidyTrash()
        assertEquals(listOf(fresh), x.d.list().map { it.id })
        val twin = x.file("nuovo.txt", "c")
        x.d.restore(fresh)
        assertEquals("nuovo (2).txt", x.row(fresh).title)
        x.d.delete(twin)
        assertEquals(1, x.d.list().size)
        x.again()
        assertTrue(x.vault.store.report.missing.isEmpty())
    }

    @Test fun renames() {
        val x = Made()
        val note = x.d.createNote("Prima", null)
        val file = x.file("prima.txt", "uguale")
        x.d.rename(note, "Dopo $WORD")
        x.d.rename(file, "dopo")
        assertEquals("Dopo $WORD", x.row(note).title)
        assertEquals("l'estensione resta", "dopo.txt", x.row(file).title)
        assertEquals("uguale", String(x.d.read(file, x.d.textPath(file), 100)))
        x.hidden(WORD, "dopo.txt")
    }

    /** Chi scrive e la cassaforte che si chiude: il testo arriva dentro, e in chiaro non passa mai. */
    @Test fun editorSavesWhileClosing() {
        val x = Made()
        val note = x.d.createNote("Quaderno", null)
        val file = x.d.createFile("righe.txt", null, { SealedSource(it, "\uFEFFuno\r\ndue\r\n".toByteArray(), time) })
        var told = 0
        for (id in listOf(note, file)) {
            val e = VaultEditor(id, "", x.d, code = false) { told++ }
            assertTrue(e.live.markdown == (id == note))
            e.live.received("$WORD\nultima riga", 0, 0, 0)
            assertEquals(VaultEditor.Saving.PENDING, e.saving)
            e.save()
            e.save()
        }
        assertEquals(2, told)
        x.again()
        assertEquals("$WORD\nultima riga", String(x.d.read(note, x.d.textPath(note), 100)))
        // fine riga e segno iniziale restano quelli del file
        assertArrayEquals("\uFEFF$WORD\r\nultima riga".toByteArray(), x.d.read(file, x.d.textPath(file), EditableText.MAX_BYTES.toLong()))
        x.hidden(WORD, "ultima riga")
        val late = VaultEditor(note, "", x.d, code = false) { }
        late.live.received("dopo", 0, 0, 0)
        x.vault.close()
        assertEquals(VaultProblem.CLOSED, assertThrows(VaultException::class.java) { late.save() }.problem)
        assertEquals("quello di prima è intero", "$WORD\nultima riga", x.kit.open().use { v -> VaultDocuments(v.store, x.kit.library).run { String(read(note, textPath(note), 100)) } })
    }

    /** Un testo rimasto da scrivere arriva alla prossima apertura com'era il file, e mai sopra una versione più nuova o in un'altra cassaforte. */
    @Test fun whatWasNotSavedComesBackAsItWas() {
        val x = Made()
        for ((charset, start) in listOf(Charsets.UTF_8 to "\uFEFF", Charsets.UTF_16LE to "\uFEFF", Charsets.ISO_8859_1 to "")) {
            val file = x.d.createFile("righe.txt", null, { SealedSource(it, "${start}perché\r\ndue\r\n".toByteArray(charset), time) })
            fun lost(text: String) = VaultEditor(file, "", x.d, code = false) { }.let { e ->
                e.live.received(text, 0, 0, 0)
                x.vault.close()
                e.unsaved().also { x.again() }
            }
            val first = lost("però\nultima")
            // una miniatura fatta intanto non è un'altra versione del testo
            x.d.savePicture(file, Samples.JPEG)
            assertTrue(x.d.save(first))
            assertArrayEquals("$charset", "${start}però\r\nultima".toByteArray(charset), x.d.read(file, x.d.textPath(file), 1000))
            assertTrue("due volte è lo stesso", x.d.save(first))
            val late = lost("vecchio")
            x.d.saveText(file, "più nuovo".toByteArray())
            assertFalse(x.d.save(late))
            assertEquals("più nuovo", String(x.d.read(file, x.d.textPath(file), 1000)))
            assertFalse(x.d.save(UnsavedText("altra", file, x.vault.store.item(file)[x.d.textPath(file)]!!.sha256, ByteArray(1))))
        }
    }

    @Test fun editsOnlyTexts() {
        val x = Made()
        assertTrue(x.d.canEdit(x.d.createNote("a", null)))
        assertTrue(x.d.canEdit(x.file("a.md", "# a")))
        assertFalse(x.d.canEdit(x.d.createFile("a.jpg", null, { SealedSource(it, Samples.JPEG, time) })))
    }

    /** Quello che nasce o cambia qui deve poter tornare in Documenti. */
    @Test fun whatIsMadeInsideComesOutWhole() {
        val x = Made()
        val note = x.d.createNote("Quaderno", null).also { x.d.saveText(it, "ciao".toByteArray()) }
        val file = x.file("nota.txt", "ciao")
        x.d.savePicture(file, Samples.JPEG)
        val places = VaultPlaces(x.vault.store)
        places.put(file, "file/nota.txt", "seconds", "12.5")
        places.flush()
        assertFalse(places.dirty)
        assertEquals("12.5", VaultPlaces(x.vault.store).get(file, "file/nota.txt", "seconds"))
        x.hidden("12.5")
        val moves = x.kit.moves(x.vault.folder)
        val library = x.kit.library
        val outNote = moves.moveOut(x.vault.store, note, null)
        val outFile = moves.moveOut(x.vault.store, file, null)
        assertEquals("ciao", File(library.home(outNote), "${Library.CONTENT}/${CasadocFormat.TEXT}").readText())
        assertEquals("ciao", library.file(outFile)!!.readText())
        assertEquals("la miniatura non esce", setOf("nota.txt", Library.INFO), library.home(outFile).walkTopDown().filter { it.isFile }.map { it.name }.toSet())
        assertEquals(setOf("Quaderno", "nota.txt"), library.list().map { it.title }.toSet())
    }

    @Test fun picturesGoAway() {
        val x = Made()
        val file = x.file("a.pdf", "%PDF")
        x.d.savePicture(file, Samples.JPEG)
        assertArrayEquals(Samples.JPEG, x.d.picture(file))
        x.d.dropPictures()
        // disegnata prima di passare a Massima, e pronta dopo
        x.d.savePicture(file, Samples.JPEG) { false }
        x.again()
        assertNull(x.d.picture(file))
        assertEquals("%PDF", String(x.d.read(file, x.d.textPath(file), 100)))
    }

    /** Tanti documenti, e l'app che muore a ogni passo: ognuno è fuori o dentro, mai in nessuno dei due posti, e chi è dentro si legge. */
    @Test fun manyMovesInterrupted() {
        fun run(breaker: Breaker): Triple<VaultKit, List<String>, Breaker> {
            val kit = VaultKit(temp.newFolder(), breaker = breaker)
            val ids = List(3) { i -> kit.library.createFile("testo $i".byteInputStream(), "f$i.txt", null) }
            val vault = kit.create()
            breaker.armed = true
            try {
                ids.forEach { kit.moves(vault.folder).moveIn(vault.store, it, null) }
            } catch (e: Killed) {
            }
            breaker.armed = false
            return Triple(kit, ids, breaker)
        }
        val steps = run(Breaker()).third.steps
        assertTrue(steps > 10)
        for (at in 0 until steps) {
            val again = run(Breaker(at)).first.again()
            again.moves(again.folder).settle()
            again.open().use { v ->
                val d = VaultDocuments(v.store, again.library)
                val inside = d.list().map { it.title to String(d.read(it.id, it.path!!, 100)) }
                val outside = again.library.list().map { it.title to it.file!!.readText() }
                assertEquals("passo $at", List(3) { "f$it.txt" to "testo $it" }, (inside + outside).sortedBy { it.first })
                assertTrue("passo $at", v.store.report.run { damaged.isEmpty() && missing.isEmpty() })
            }
        }
    }

    private companion object {
        const val WORD = "Zefirantes"
        const val DAY = 24L * 60 * 60 * 1000
    }
}
