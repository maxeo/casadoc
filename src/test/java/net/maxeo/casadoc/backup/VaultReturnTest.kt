package net.maxeo.casadoc.backup

import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.library.FolderTree
import net.maxeo.casadoc.library.LibraryFolder
import net.maxeo.casadoc.vault.Breaker
import net.maxeo.casadoc.vault.Held
import net.maxeo.casadoc.vault.OpenVault
import net.maxeo.casadoc.vault.RecoveryCode
import net.maxeo.casadoc.vault.SealedSource
import net.maxeo.casadoc.vault.Trouble
import net.maxeo.casadoc.vault.VaultCover
import net.maxeo.casadoc.vault.VaultException
import net.maxeo.casadoc.vault.VaultFolder
import net.maxeo.casadoc.vault.VaultKit
import net.maxeo.casadoc.vault.VaultLevel
import net.maxeo.casadoc.vault.VaultProblem
import net.maxeo.casadoc.vault.VaultRemoval
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CancellationException

/** Una copia che torna dove una cassaforte c'è già: niente si sostituisce, e l'unione arriva in fondo dovunque ci si fermi. */
class VaultReturnTest : VaultBackupKit() {
    @Test fun identicalAddsNothing() {
        val from = kit()
        from.fill()
        val data = from.copy()
        val before = VaultKit.picture(from.vaults)
        val plan = from.bring(data)
        assertTrue(plan.nothing)
        assertEquals(VaultBack.SAME, plan.vaults.single().back)
        assertEquals(before, VaultKit.picture(from.vaults))
        // due volte su un telefono nuovo
        val to = kit()
        to.bring(data)
        assertTrue(to.bring(data).nothing)
    }

    @Test fun whatIsCoveredComesBackCovered() {
        val x = kit()
        val f = x.fill(code = null)
        val id = x.open(f).use { v ->
            VaultCover.setAll(v.store, VaultLevel.RECOMMENDED, true)
            v.store.items().first { it["file/a.txt"] != null }.id.also { VaultCover.set(v.store, it, true) }
        }
        val data = x.copy()
        // dove non c'è più torna tutto
        x.withoutVault()
        x.bring(data)
        val back = x.place.ready(x.library)!!
        x.open(back).use { v -> assertTrue(VaultCover.all(v.store, VaultLevel.RECOMMENDED) && VaultCover.of(v.store.item(id))) }
        // dove c'è già, la scelta di qui resta, e il documento tolto torna nascosto
        x.open(back).use { v ->
            VaultCover.setAll(v.store, VaultLevel.RECOMMENDED, false)
            v.store.delete(id)
        }
        x.bring(data)
        x.open(back).use { v ->
            assertEquals(1, v.joinSame().added)
            assertTrue(!VaultCover.all(v.store, VaultLevel.RECOMMENDED) && VaultCover.of(v.store.item(id)))
        }
    }

    @Test fun theSameVaultGetsWhatIsMissing() {
        val x = kit()
        val f = x.fill()
        val data = x.copy()
        val (gone, changed) = x.open(f).use { v ->
            val gone = v.store.items().first { it["file/a.txt"] != null }
            val changed = v.store.items().first { it["file/$WORD.bin"] != null }
            v.store.delete(gone.id)
            v.store.edit(changed.id, changed.revision, listOf(SealedSource("file/$WORD.bin", "cambiato".toByteArray(), 5)))
            v.put("dopo.txt")
            gone.id to changed.id
        }
        val plan = x.bring(data)
        assertEquals(VaultBack.LATER, plan.vaults.single().back)
        assertEquals("da chiusa aspetta", 1, x.place.waiting().size)
        assertEquals(1, VaultFolder.all(x.vaults, x.disk).size)
        // rimessa due volte, non aspetta due volte
        assertTrue(x.bring(data).nothing)
        x.open(f).use { v ->
            assertEquals("aprire non aspetta l'unione", 1, x.place.waiting().size)
            v.joinSame().let { assertEquals(listOf(2, 1, 0), listOf(it.added, it.same, it.left)) }
            assertEquals(listOf("a.txt", "buttato.txt", "dopo.txt", "$WORD.bin", "$WORD.bin"), v.names())
            assertEquals("cambiato", v.store.stream(changed, "file/$WORD.bin").use { String(it.readBytes()) })
            assertEquals("testo $WORD", v.store.stream(gone, "file/a.txt").use { String(it.readBytes()) })
            assertEquals(0, x.place.waiting().size)
        }
        // e un'altra volta ancora: c'è già tutto
        x.bring(data)
        x.open(f).use {
            assertEquals(0, it.joinSame().added)
            assertEquals(5, it.store.items().size)
            assertFine(it)
        }
        assertEquals(0, x.place.waiting().size)
    }

    @Test fun theCodeCameAfterTheCopy() {
        val x = kit()
        val f = x.fill(code = null)
        val data = x.copy()
        x.open(f).use { v ->
            v.addCode(code)
            v.store.items().forEach { v.store.delete(it.id) }
        }
        x.bring(data)
        // la chiave è ancora la stessa: non serve altro
        f.open(code).use { assertEquals(3, it.joinSame().added) }
    }

    @Test fun aNewCodeSinceTheCopyWantsTheOldOne() {
        val x = kit()
        val f = x.fill()
        val data = x.copy()
        val fresh = RecoveryCode.create()
        x.open(f).use { v ->
            v.renewCode(fresh, x.phone.seal(VaultLevel.RECOMMENDED))
            v.store.delete(v.store.items().first { it["file/a.txt"] != null }.id)
        }
        assertEquals(VaultBack.LATER, x.bring(data).vaults.single().back)
        x.open(f).use { v ->
            assertEquals(0, v.joinSame().added)
            assertEquals(2, v.store.items().size)
            val waiting = x.place.waiting().single()
            val before = VaultKit.picture(x.vaults)
            assertThrows(VaultException::class.java) { v.join(waiting, fresh) }
            assertEquals(before, VaultKit.picture(x.vaults))
            val report = v.join(waiting, code)
            assertEquals(1 to 2, report.added to report.same)
            assertEquals(0, report.left)
        }
        assertEquals(0, x.place.waiting().size)
        f.open(fresh).use {
            assertEquals(3, it.view().size)
            assertFine(it)
        }
    }

    @Test fun anotherVaultStaysApartUntilItsCode() {
        val from = kit()
        from.fill()
        val data = from.copy()
        val to = kit()
        val mine = RecoveryCode.create()
        val f = to.create(code = mine).use { v ->
            v.store.writeFolders(FolderTree(listOf(LibraryFolder("mia", "salute $WORD", null))))
            v.put("mio.txt", folder = "mia")
            v.folder
        }
        val before = VaultKit.picture(f.root)
        assertEquals(VaultBack.OTHER_CODE, to.bring(data).vaults.single().back)
        assertEquals(before, VaultKit.picture(f.root))
        to.open(f).use { v ->
            assertEquals(listOf("mio.txt"), v.names())
            val waiting = to.place.waiting().single()
            val files = VaultKit.picture(waiting.items).filterKeys { !it.endsWith("/meta") }
            assertTrue(files.isNotEmpty())
            assertEquals(3, v.join(waiting, code).added)
            // i file sono passati com'erano, e la cartella con lo stesso nome è la stessa
            assertEquals(files, VaultKit.picture(f.items).filterKeys { it in files })
            assertEquals(listOf("mia"), v.store.folders().all.map { it.id })
            assertEquals(2, v.view().count { it.startsWith("CasaDoc/salute $WORD/") })
        }
        assertEquals(0, to.place.waiting().size)
        f.open(mine).use {
            assertEquals(4, it.store.items().size)
            assertArrayEquals(big, it.store.items().first { x -> x["file/$WORD.bin"] != null }.let { x -> it.store.stream(x.id, "file/$WORD.bin").use { s -> s.readBytes() } })
            assertFine(it)
        }
        // nel cestino i giorni ripartono: la prima pulizia non toglie niente
        f.open(mine).use { v ->
            v.store.tidyTrash(System.currentTimeMillis() - 1_000_000)
            assertEquals(4, v.store.items().size)
        }
    }

    /** Una a parte senza codice si apre con la chiave del telefono: chi elimina quelle di troppo deve saperlo. */
    @Test fun theWaitingOneKeepsItsPhoneKey() {
        val from = kit()
        from.fill(code = null)
        val data = from.copy()
        val alias = from.folder.keys().phone!!.alias
        from.withoutVault()
        val f = from.create().use { it.put("nuova.txt"); it.folder }
        assertEquals(VaultBack.OTHER_PHONE, from.bring(data).vaults.single().back)
        assertTrue(alias in f.aliases())
        val waiting = from.place.waiting().single()
        // anche lei entra nella copia successiva
        val both = from.copy()
        from.open(f).use { v -> from.open(waiting).use { assertEquals(3, v.join(it).added) } }
        assertFalse(alias in f.aliases())
        from.withoutVault()
        assertEquals(listOf(VaultBack.PHONE, VaultBack.OTHER_PHONE), from.bring(both).vaults.map { it.back })
        assertEquals(f.root.name, from.folder.root.name)
        // tolta quella di casa, l'altra ne prende il posto
        f.root.deleteRecursively()
        assertEquals(3, from.open(from.place.ready(from.library)!!).use { it.store.items().size })
    }

    /** Lo stesso per l'unione: ogni documento c'è, intero e una volta sola, e quelli di qui non cambiano. */
    @Test fun joinBrokenAtEveryStep() {
        val from = kit()
        from.fill()
        val data = from.copy()
        for (trouble in Trouble.entries) {
            var at = 0
            while (true) {
                val b = Breaker(at, trouble)
                val x = kit(breaker = b)
                val f = x.create().use { it.put("mio.txt"); it.folder }
                x.bring(data)
                val v = x.open(f)
                val waiting = x.place.waiting().single()
                b.armed = true
                val result = runCatching { v.join(waiting, code) }
                b.armed = false
                val case = "$trouble $at"
                if (trouble == Trouble.FAILED && result.isFailure) x.place.waiting().firstOrNull()?.let { v.join(it, code) }
                v.close()
                val again = x.again()
                // quello che succede davvero al riavvio, prima di aprire
                again.moves(again.place.home()!!).settle()
                // una copia fatta adesso ha tutto
                val copy = again.copy()
                again.open(f).use { w ->
                    again.place.waiting().firstOrNull()?.let { w.join(it, code) }
                    assertEquals(case, listOf("a.txt", "buttato.txt", "mio.txt", "$WORD.bin"), w.names())
                    assertEquals(case, 4, w.view().size)
                    assertEquals(case, 1, w.store.folders().all.size)
                    assertFine(w, case)
                    assertEquals(case, 0, again.place.waiting().size)
                }
                again.open(f).use { assertFine(it, case) }
                val to = kit(x.phone)
                to.bring(copy)
                to.open(to.place.home()!!).use { w ->
                    to.place.waiting().firstOrNull()?.let { w.join(it, code) }
                    assertEquals(case, 4, w.view().size)
                }
                if (!b.hit) break
                at++
            }
            assertTrue("$trouble: $at passi", at >= 12)
        }
    }

    /** Un byte cambiato nel file grande di [f], che resta della stessa misura: la scheda dice ancora quello di prima. */
    private fun damage(f: VaultFolder) = f.items.walkTopDown().filter { it.isFile }.maxBy { it.length() }.let { b -> b.writeBytes(b.readBytes().also { it[400_000]++ }) }

    private fun OpenVault.bigs() = store.items().filter { it["file/$WORD.bin"] != null }.map { x -> runCatching { store.stream(x.id, "file/$WORD.bin").use { it.readBytes() } }.getOrNull() }

    /** Si chiude mentre i suoi documenti tornano: l'unione si ferma, le chiavi si azzerano subito, e riaprendo riprende. */
    @Test fun closingStopsTheReturn() {
        for (at in 0..40) {
            val x = kit()
            val f = x.fill()
            val data = x.copy()
            x.open(f).use { v -> v.store.items().filter { it["file/$WORD.bin"] == null }.forEach { v.store.delete(it.id) } }
            x.bring(data)
            val held = Held<OpenVault> { it.close() }
            val v = held.put(x.open(f))
            var steps = 0
            val stop = Progress { _, _, _ -> if (steps++ == at) held.close() }
            val result = runCatching { held.begin(stop)!!.joinSame(stop) }
            held.end(stop)
            if (steps > at) assertFalse("$at", v.store.isOpen)
            if (result.isFailure) assertTrue("$at", result.exceptionOrNull() is CancellationException)
            v.close()
            x.open(f).use { w ->
                w.joinSame()
                assertEquals("$at", listOf("a.txt", "buttato.txt", "$WORD.bin"), w.names())
                assertFine(w, "$at")
            }
            assertEquals("$at", 0, x.place.waiting().size)
            if (steps <= at) return
        }
        error("mai in fondo")
    }

    /** Se resta qualcosa che non si legge, si sa quale cartella: il suo codice non servirebbe. */
    @Test fun theUnreadableStaysAside() {
        val x = kit()
        val f = x.fill()
        val data = x.copy()
        x.open(f).use { v -> v.store.items().forEach { v.store.delete(it.id) } }
        x.bring(data)
        val waiting = x.place.waiting().single()
        File(waiting.items, waiting.items.list()!!.first()).let { File(it, "meta").writeText("rovinata") }
        x.open(f).use { v ->
            val r = v.joinSame()
            assertEquals(listOf(2, 0, 1), listOf(r.added, r.same, r.left))
            assertEquals(setOf(waiting.root), r.stuck)
        }
        assertEquals("non si elimina", 1, x.place.waiting().size)
    }

    /** Senza codice, la copia fatta prima di cambiare livello si apre ancora se la chiave è rimasta; con una chiave nuova no, ed è quello che si dice prima. */
    @Test fun copiesWithoutACodeAfterAChangeOfLevel() {
        for (kept in listOf(true, false)) {
            val x = kit()
            val f = x.fill(code = null)
            val data = x.copy()
            x.open(f).use { v ->
                if (kept) v.reseal(x.phone.seal(VaultLevel.EASY, alias = v.keys.phone!!.alias)) else v.reseal(x.phone.seal(VaultLevel.MAXIMUM, "una frase lunga"))
            }
            // quello che fa PhoneKeys.tidy
            x.phone.keys.keys.retainAll(f.aliases())
            x.withoutVault()
            x.bring(data)
            val back = runCatching { x.open(x.place.ready(x.library)!!).use { it.names() } }
            if (kept) assertEquals(listOf("a.txt", "buttato.txt", "$WORD.bin"), back.getOrThrow())
            else assertEquals(VaultProblem.KEY_GONE, (back.exceptionOrNull() as VaultException).problem)
        }
    }

    /** Tolta quella di casa, la sua stessa copia che aspettava prende il posto: stesso nome, ma si usa. */
    @Test fun afterRemovingTheWaitingOneTakesThePlace() {
        val x = kit()
        val f = x.fill()
        val data = x.copy()
        // se no la copia non porterebbe niente
        x.open(f).use { v -> v.store.delete(v.store.items().first { it["file/a.txt"] != null }.id) }
        x.bring(data)
        val v = x.open(f)
        VaultRemoval(v, x.library, x.moves(f)).run(Progress())
        v.close()
        val back = x.place.ready(x.library)!!
        assertEquals(f.root, back.root)
        back.open(code).use { w ->
            assertEquals(3, w.store.items().size)
            w.put("altra.txt")
            assertFine(w)
        }
        assertThrows(VaultException::class.java) { f.working { } }
    }

    @Test fun aDamagedFileHereDoesNotDiscardTheGoodOne() {
        val x = kit()
        val f = x.fill()
        val data = x.copy()
        damage(f)
        val before = VaultKit.picture(f.root)
        assertEquals("stessa misura, ma non è uguale", VaultBack.LATER, x.bring(data).vaults.single().back)
        x.open(f).use { v ->
            v.joinSame().let { assertEquals(listOf(1, 2, 0), listOf(it.added, it.same, it.left)) }
            val bigs = v.bigs()
            assertEquals(2, bigs.size)
            assertArrayEquals(big, bigs.single { it != null })
            // quello rovinato resta com'è
            assertEquals(before.filterKeys { it.startsWith("items/") }, VaultKit.picture(f.root).filterKeys { it in before && it.startsWith("items/") })
        }
        // un'altra volta: adesso quello sano c'è
        x.bring(data)
        x.open(f).use { v ->
            v.joinSame().let { assertEquals(listOf(0, 3, 0), listOf(it.added, it.same, it.left)) }
            assertEquals(4, v.store.items().size)
        }
        assertEquals(0, x.place.waiting().size)
    }

    @Test fun norWhenItComesFromAnotherVault() {
        val from = kit()
        from.fill()
        val data = from.copy()
        val to = kit()
        val f = to.create().use { it.put("$WORD.bin", big); it.folder }
        damage(f)
        to.bring(data)
        to.open(f).use { v ->
            assertEquals(0, v.joinSame().added)
            v.join(to.place.waiting().single(), code).let { assertEquals(listOf(3, 0, 0), listOf(it.added, it.same, it.left)) }
            assertArrayEquals(big, v.bigs().single { it != null })
            assertEquals(2, v.bigs().size)
        }
        // manca del tutto
        val other = kit()
        val g = other.create().use { it.put("$WORD.bin", big); it.folder }
        g.items.walkTopDown().filter { it.isFile }.maxBy { it.length() }.delete()
        other.bring(data)
        other.open(g).use { assertEquals(3, it.join(other.place.waiting().single(), code).added) }
    }

    /** La cassaforte si chiude, o si annulla, mentre rilegge: non è cambiato niente, e la volta dopo si finisce. */
    @Test fun closedWhileReadingAgain() {
        val x = kit()
        val f = x.fill()
        val data = x.copy()
        x.open(f).use { v -> v.store.delete(v.store.items().first { it["file/a.txt"] != null }.id) }
        x.bring(data)
        val before = VaultKit.picture(x.vaults)
        val v = x.open(f)
        val closing = assertThrows(VaultException::class.java) { v.joinSame(Progress { done, _, _ -> if (done > 200_000) v.close() }) }
        assertEquals(VaultProblem.CLOSED, closing.problem)
        assertEquals(before, VaultKit.picture(x.vaults))
        x.open(f).use { w ->
            lateinit var p: Progress
            p = Progress { done, _, _ -> if (done > 200_000) p.cancel() }
            assertThrows(CancellationException::class.java) { w.joinSame(p) }
            assertEquals(before, VaultKit.picture(x.vaults))
            w.joinSame().let { assertEquals(listOf(1, 2, 0), listOf(it.added, it.same, it.left)) }
            assertArrayEquals(big, w.bigs().single())
            assertFine(w)
        }
    }

    /** Rileggendo non si ferma nessuno: quello che intanto cambia si rivede, e chi cambia sempre non conta come uguale. */
    @Test fun changedWhileReadingAgain() {
        for (times in listOf(1, 100)) {
            val x = kit()
            val f = x.fill()
            val data = x.copy()
            x.open(f).use { v ->
                v.put("mio.txt")
                v.store.delete(v.store.items().first { it.trashed != null }.id)
            }
            x.bring(data)
            x.open(f).use { v ->
                val id = v.store.items().first { it["file/a.txt"] != null }.id
                var left = times
                val r = v.joinSame(Progress { done, _, _ -> if (done > 0 && left-- > 0) Thread { v.store.restore(id) }.run { start(); join() } })
                assertEquals("$times", if (times == 1) listOf(1, 2) else listOf(2, 1), listOf(r.added, r.same))
                assertEquals(if (times == 1) 4 else 5, v.view().size)
                assertFine(v)
            }
        }
    }

    @Test fun whatCannotBeReadStaysApart() {
        val from = kit()
        val f = from.fill()
        File(f.items, f.items.list()!!.sorted()[0] + "/meta").let { m -> m.writeBytes(m.readBytes().also { it[20]++ }) }
        val data = from.copy()
        val to = kit()
        to.create().use { v ->
            to.bring(data)
            val report = v.join(to.place.waiting().single(), code)
            assertEquals(listOf(2, 0, 1), listOf(report.added, report.same, report.left))
            assertEquals("niente si butta", 1, to.place.waiting().single().items.list()!!.size)
            assertEquals(0, v.join(to.place.waiting().single(), code).added)
        }
    }
}
