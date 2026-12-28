package net.maxeo.casadoc.vault

import net.maxeo.casadoc.Samples
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.library.Library
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Random
import java.util.concurrent.CancellationException

/** Spostando un documento non lo si perde mai, dovunque ci si fermi. */
class VaultMovesTest {
    @get:Rule val temp = TemporaryFolder()
    private var count = 0
    private val big = ByteArray(400_000).also { Random(5).nextBytes(it) }

    private inner class Made(breaker: Breaker = Breaker()) {
        val kit = VaultKit(temp.newFolder("p${count++}"), breaker = breaker)
        val folder = kit.library.createFolder("Salute", null)
        val document = kit.library.create("Visita $WORD", folder).also {
            kit.library.saveText(it, "Testo $WORD")
            kit.library.addAudio(it, File(kit.root, "rec.ogg").apply { writeBytes(Samples.OGG + big) }, "a1", "Prima $WORD", "2026-12-21T10:00:00+01:00", 3.0)
            kit.library.addAttachment(it, "allegato $WORD".byteInputStream(), "$WORD.txt", null)
        }
        val file = kit.library.createFile(big.inputStream(), "$WORD.bin", folder)
        val vault = kit.create()
        val moves = kit.moves(vault.folder)
    }

    /** I file di un documento, senza le cose dell'app che cambiano per forza. */
    private fun content(home: File) = VaultKit.picture(home).filterKeys { it != Library.INFO }
    private fun content(s: SealedStore, item: String): Map<String, String> = s.item(item).entries.filter { it.path != Library.INFO }.associate { e ->
        val b = s.stream(item, e.path).use { it.readBytes() }
        e.path to b.contentHashCode().toString() + "/" + b.size
    }

    @Test fun inAndOut() {
        val x = Made()
        val library = x.kit.library
        for (id in listOf(x.document, x.file)) {
            val before = content(library.home(id))
            val dates = library.home(id).walkTopDown().filter { it.isFile }.associate { it.name to it.lastModified() }
            var last = 0L to 0L
            val item = x.moves.moveIn(x.vault.store, id, null, Progress { done, total, _ -> last = done to total })
            assertEquals("l'avanzamento arriva in fondo", last.second, last.first)
            assertFalse(library.has(id))
            assertEquals(before, content(x.vault.store, item))
            assertTrue(x.kit.forgotten.isNotEmpty())
            val back = x.moves.moveOut(x.vault.store, item, x.folder)
            assertEquals(before, content(library.home(back)))
            assertEquals(x.folder, library.folderOf(back))
            assertEquals(dates.filterKeys { it != Library.INFO }, library.home(back).walkTopDown().filter { it.isFile && it.name != Library.INFO }.associate { it.name to it.lastModified() })
            assertTrue(x.vault.store.items().isEmpty())
        }
        assertEquals(2, library.list().size)
        assertEquals(emptyList<Move>(), x.vault.folder.moves.all())
        x.vault.close()
        x.kit.open().use { assertTrue(it.store.report.missing.isEmpty()) }
    }

    /** Fuori il nome può essere già preso, e la cartella non esserci più. */
    @Test fun outWhereThingsChanged() {
        val x = Made()
        val item = x.moves.moveIn(x.vault.store, x.file, null)
        x.kit.library.createFile("altro".byteInputStream(), "$WORD.bin", null)
        val back = x.moves.moveOut(x.vault.store, item, "sparita")
        assertEquals("$WORD (2).bin", x.kit.library.file(back)!!.name)
        assertEquals(null, x.kit.library.folderOf(back))
    }

    @Test fun nothingLeaks() {
        val x = Made()
        assertTrue("la ricerca deve prima trovare la parola", VaultKit.find(x.kit.root, WORD).size >= 4)
        x.moves.moveIn(x.vault.store, x.document, null)
        x.moves.moveIn(x.vault.store, x.file, null)
        x.kit.library.list()
        File(x.kit.root, "rec.ogg").delete()
        assertEquals(emptyList<String>(), VaultKit.find(x.kit.root, WORD))
        x.vault.close()
        assertEquals(emptyList<String>(), VaultKit.find(x.kit.root, WORD))
    }

    /** L'app muore, un passo non riesce o il disco è pieno, prima di ogni passo: riaprendo il documento c'è una volta sola, intero. */
    @Test fun brokenAtEveryStep() {
        for (out in listOf(false, true)) for (trouble in Trouble.entries) {
            var at = 0
            while (true) {
                val b = Breaker(at, trouble)
                val x = Made(b)
                val before = content(x.kit.library.home(x.document))
                val s = x.vault.store
                val item = if (out) x.moves.moveIn(s, x.document, null) else ""
                b.armed = true
                val result = runCatching { if (out) x.moves.moveOut(s, item, x.folder) else x.moves.moveIn(s, x.document, null) }
                b.armed = false
                val case = "${if (out) "fuori" else "dentro"} $trouble $at"
                if (trouble != Trouble.KILLED) {
                    // senza riaprire: chi usa l'app lo vede, e di là non c'è se si è detto che è riuscito
                    val outside = x.kit.library.list().filter { it.kind != "file" }.map { it.id }
                    assertTrue(case, outside.size + s.items().size >= 1)
                    if (result.isSuccess) assertEquals(case, if (out) 1 else 0, outside.size)
                    // un passo solo non riuscito: si riprova subito, e va
                    if (result.isFailure && trouble == Trouble.FAILED) {
                        if (out) x.moves.moveOut(s, s.items().single().id, x.folder) else if (outside.isNotEmpty()) x.moves.moveIn(s, outside.single(), null)
                    }
                }
                x.vault.close()

                val again = x.kit.again()
                val f = again.folder
                again.moves(f).settle()
                again.open(f).use { w ->
                    val outside = again.library.list().filter { it.kind != "file" }
                    val inside = w.store.items()
                    assertEquals(case, 1, outside.size + inside.size)
                    assertEquals(case, before, outside.firstOrNull()?.let { content(again.library.home(it.id)) } ?: content(w.store, inside.single().id))
                    val r = w.store.report
                    assertTrue(case, r.damaged.isEmpty() && r.older.isEmpty() && r.missing.isEmpty() && !r.foldersLost)
                    if (inside.isNotEmpty()) assertEquals(case, emptyList<String>(), VaultKit.find(f.root, WORD) + VaultKit.find(File(again.root, "library/.temp"), WORD))
                    // si può ancora spostare avanti e indietro
                    if (inside.isNotEmpty()) assertNotNull(again.moves(f).moveOut(w.store, inside.single().id, null))
                    assertEquals(case, emptyList<Move>(), f.moves.all().filter { it.kind != Move.Kind.GONE })
                }
                assertEquals(case, 0, f.incoming.list()!!.size)
                assertTrue(case, again.library.has(x.file))
                if (!b.hit) break
                at++
            }
            assertTrue("$out $trouble: $at passi", at >= 8)
        }
    }

    @Test fun cancelled() {
        val x = Made()
        val before = content(x.kit.library.home(x.file))
        var calls = 0
        lateinit var p: Progress
        p = Progress { _, _, _ -> if (++calls == 2) p.cancel() }
        assertThrows(CancellationException::class.java) { x.moves.moveIn(x.vault.store, x.file, null, p) }
        assertEquals(before, content(x.kit.library.home(x.file)))
        assertEquals(0, x.vault.folder.incoming.list()!!.size)
        assertTrue(x.vault.store.items().isEmpty())
    }

    /** Il documento cambia mentre lo si copia: dentro va quello nuovo. */
    @Test fun changedWhileMoving() {
        val x = Made()
        var once = true
        val item = x.moves.moveIn(x.vault.store, x.document, null, Progress { _, _, _ ->
            if (once) {
                once = false
                x.kit.library.saveText(x.document, "Testo cambiato")
            }
        })
        assertEquals("Testo cambiato", x.vault.store.stream(item, "content/testo.md").use { String(it.readBytes()) })
        // se cambia sempre si rinuncia, e resta dov'era
        var n = 0
        val again = x.moves.moveOut(x.vault.store, item, null)
        val e = assertThrows(VaultException::class.java) { x.moves.moveIn(x.vault.store, again, null, Progress { _, _, _ -> x.kit.library.saveText(again, "giro ${n++}") }) }
        assertEquals(VaultProblem.CHANGING, e.problem)
        assertTrue(x.kit.library.has(again) && x.vault.store.items().isEmpty())
    }

    /** Fra la verifica e il riavvio l'originale è cambiato (una versione vecchia dell'app, un ripristino, un originale tolto a metà): non si sa quale sia quello buono, e restano tutti e due. */
    @Test fun changedAfterTheLine() {
        var at = 0
        var seen = false
        while (!seen) {
            val b = Breaker(at++)
            val x = Made(b)
            b.armed = true
            runCatching { x.moves.moveIn(x.vault.store, x.file, null) }
            b.armed = false
            x.vault.close()
            val again = x.kit.again()
            val f = again.folder
            if (f.moves.all().any { it.kind == Move.Kind.IN } && again.library.has(x.file)) {
                seen = true
                again.library.file(x.file)!!.writeText("cambiato dopo")
                again.moves(f).settle()
                assertEquals("cambiato dopo", again.library.file(x.file)!!.readText())
                again.open(f).use { v -> assertTrue(big.contentEquals(v.store.stream(v.store.items().single().id, "file/$WORD.bin").use { it.readBytes() })) }
                assertEquals(emptyList<Move>(), f.moves.all())
            }
            assertTrue("mai trovato il passo giusto", b.hit)
        }
    }

    private companion object {
        const val WORD = "zafferanoSegreto"
    }
}
