package net.maxeo.casadoc.backup

import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.library.FolderTree
import net.maxeo.casadoc.vault.Breaker
import net.maxeo.casadoc.vault.Killed
import net.maxeo.casadoc.vault.Trouble
import net.maxeo.casadoc.vault.VaultException
import net.maxeo.casadoc.vault.VaultFolder
import net.maxeo.casadoc.vault.VaultKit
import net.maxeo.casadoc.vault.VaultLevel
import net.maxeo.casadoc.vault.VaultPlaces
import net.maxeo.casadoc.vault.VaultProblem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.AclEntryPermission
import java.nio.file.attribute.AclEntryType
import java.nio.file.attribute.AclFileAttributeView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Il disco che non risponde: una cartella che non si legge, un file che non si sposta. Nel dubbio non si elimina niente. */
class VaultNoLossTest : VaultBackupKit() {
    private val windows = File.separatorChar == '\\'

    /** Durante [block] il contenuto di [folder] non si può elencare, ma chi sa un nome lo apre: com'è davvero un permesso o un disco che sbaglia. */
    private fun <T> unreadable(folder: File, block: () -> T): T {
        assertTrue("$folder", folder.isDirectory)
        val view = if (windows) Files.getFileAttributeView(folder.toPath(), AclFileAttributeView::class.java) else null
        val before = view?.acl
        if (view == null) folder.setReadable(false) else view.acl = listOf(AclEntry.newBuilder().setType(AclEntryType.DENY)
            .setPrincipal(folder.toPath().fileSystem.userPrincipalLookupService.lookupPrincipalByName(System.getProperty("user.name")))
            .setPermissions(AclEntryPermission.LIST_DIRECTORY).build()) + before!!
        try {
            assumeTrue("qui si legge sempre tutto", folder.listFiles() == null)
            return block()
        } finally {
            if (view == null) folder.setReadable(true) else view.acl = before
        }
    }

    /** Durante [block] la cartella di [file], un documento della libreria, non si può rinominare. */
    private fun <T> unmovable(file: File, documents: File, block: () -> T): T {
        val open = if (windows) FileInputStream(file) else null
        if (!windows) documents.setWritable(false)
        try {
            return block()
        } finally {
            open?.close()
            documents.setWritable(true)
        }
    }

    private fun VaultKit.casadoc() = library.create("Visita", null).also {
        library.saveText(it, "Testo")
        library.addAttachment(it, big.inputStream(), "esame.bin", null)
    }

    // ---------------------------------------------------------------- spostare dentro

    @Test fun aFolderThatCannotBeListedStopsTheMove() {
        val x = kit()
        val id = x.casadoc()
        val home = x.library.home(id)
        val before = VaultKit.picture(home)
        x.create().use { v ->
            unreadable(File(home, "content/attachments")) { assertThrows(IOException::class.java) { x.moves(v.folder).moveIn(v.store, id, null) } }
            assertEquals(before, VaultKit.picture(home))
            assertEquals(0, v.store.items().size)
            // passato il guasto, va
            x.moves(v.folder).moveIn(v.store, id, null)
            assertEquals(1, v.store.items().size)
        }
    }

    @Test fun anOriginalThatCannotGoStaysWhole() {
        val x = kit()
        val id = x.casadoc()
        val home = x.library.home(id)
        val before = VaultKit.picture(home)
        x.create().use { v ->
            unmovable(File(home, "content/testo.md"), home.parentFile!!) { assertThrows(IOException::class.java) { x.moves(v.folder).moveIn(v.store, id, null) } }
            assertEquals(before, VaultKit.picture(home))
            assertEquals(0, v.store.items().size)
        }
        // e nemmeno al riavvio, che riprova
        val again = x.again()
        again.moves(again.folder).settle()
        assertEquals(before, VaultKit.picture(home))
    }

    /** Un nome nuovo mentre si copia: misure e date sono le stesse. */
    @Test fun renamedWhileMoving() {
        val x = kit()
        val id = x.library.createFile(big.inputStream(), "prima.bin", null)
        x.create().use { v ->
            var once = true
            x.moves(v.folder).moveIn(v.store, id, null, Progress { _, _, _ ->
                if (once) {
                    once = false
                    // Windows non rinomina quello che si sta leggendo: allora si riprova al pezzo dopo
                    runCatching { x.library.rename(id, "dopo") }.onFailure { once = true }
                }
            })
            assertFalse("mai rinominato", once)
            assertEquals(listOf("dopo.bin"), v.names())
        }
    }

    // ---------------------------------------------------------------- unire e ripristinare

    /** Un'unione fermata prima dell'ultimo nome, e il disco che non lo dà nemmeno riaprendo: la scheda è ancora l'unica. */
    @Test fun theOnlyCardIsNotSweptAway() {
        val x = kit()
        val f = x.fill()
        val item = File(f.items, f.items.list()!!.first())
        assertTrue(File(item, "meta").renameTo(File(item, "meta.new")))
        val b = Breaker(0, Trouble.FAILED)
        val broken = x.again(b)
        b.armed = true
        broken.open().close()
        assertTrue(b.hit || b.steps > 0)
        assertTrue(File(item, "meta.new").isFile || File(item, "meta").isFile)
        x.again().let { again ->
            again.open().use {
                assertFine(it)
                assertEquals(listOf("a.txt", "buttato.txt", "$WORD.bin"), it.names())
            }
        }
        assertTrue(File(item, "meta").isFile)
    }

    @Test fun aRestoreThatCannotBeListedWaits() {
        val from = kit()
        from.fill()
        from.library.create("Altro", null)
        val gone = from.library.create("Buttato", null)
        from.library.trash(gone)
        val data = from.copy()
        for (part in listOf("vaults", "documents", "trash")) {
            val to = kit()
            assertThrows(Killed::class.java) { to.bring(data) { throw Killed() } }
            val left = File(to.root, "library/restored")
            unreadable(File(left, part)) { to.again().library.list() }
            val again = to.again()
            assertEquals(part, 2, again.library.list().size)
            assertEquals(part, 1, again.library.trashed().size)
            again.folder.open(code).use { assertEquals(part, 3, it.store.items().size) }
            assertFalse(part, left.exists())
        }
    }

    /** I giorni di un cestino tornato da una vecchia copia ripartono quando la si apre, anche se intanto è la cassaforte di casa. */
    @Test fun anOldTrashComesBackAndStays() {
        val day = 24L * 60 * 60 * 1000
        val now = System.currentTimeMillis()
        val from = kit()
        val f = from.fill()
        from.open(f).use { v -> v.store.trash(v.store.items().first { it.trashed != null }.id, now - 40 * day) }
        val data = from.copy()
        val to = kit()
        to.bring(data)
        repeat(2) {
            to.folder.open(code).use { v ->
                v.store.tidyTrash(now - 30 * day)
                assertEquals("giro $it", 3, v.store.items().size)
            }
        }
        to.folder.open(code).use { v ->
            v.store.tidyTrash(System.currentTimeMillis() + day)
            assertEquals("poi si svuota come sempre", 2, v.store.items().size)
        }
    }

    @Test fun theFoldersOfTheCopyAreNotLost() {
        val x = kit()
        val f = x.fill()
        val data = x.copy()
        x.open(f).use { it.store.writeFolders(FolderTree()) }
        assertEquals(VaultBack.LATER, x.bring(data).vaults.single().back)
        x.open(f).use { v ->
            v.joinSame()
            assertEquals(1, v.view().count { it.startsWith("CasaDoc/Salute $WORD/") })
            assertEquals(3, v.store.items().size)
        }
    }

    // ---------------------------------------------------------------- copiare

    @Test fun aCopyWithoutEverythingIsNotMade() {
        val x = kit()
        val f = x.fill()
        val id = x.casadoc()
        unreadable(File(f.items, f.items.list()!!.first())) { assertEquals(BackupProblem.VAULT, problem { x.copy() }) }
        for (part in listOf(x.library.home(id).parentFile!!, File(x.library.home(id), "content/attachments"))) unreadable(part) {
            assertThrows(IOException::class.java) { x.copy() }
            assertThrows(IOException::class.java) { LibraryBackup(x.library, BackupContents(true), "prova").print() }
        }
        // una scheda sparita: la copia di prima è migliore
        File(File(f.items, f.items.list()!!.first()), "meta").delete()
        assertEquals(BackupProblem.VAULT, problem { x.copy() })
    }

    // ---------------------------------------------------------------- creare, aprire, chiudere

    @Test fun whatAppearsIsComplete() {
        var at = 0
        while (true) {
            val b = Breaker(at++)
            val x = kit(breaker = b)
            b.armed = true
            runCatching { x.create(code = code).close() }
            for (f in x.again().run { VaultFolder.all(vaults, disk) }) assertTrue("passo $at", f.catalog.isFile)
            if (!b.hit) return
        }
    }

    /** Due di casa, da un errore di prima: resta quella coi documenti, e l'altra si può ancora unire. */
    @Test fun twoVaultsAtHome() {
        val x = kit()
        val made = List(2) { x.create(code = code).also { v -> v.close() }.folder }
        val full = made.maxBy { it.root.name }
        x.open(full).use { it.put("a.txt") }
        assertEquals(full.root, x.place.ready(x.library)!!.root)
        assertEquals(1, x.place.waiting().size)
        x.open(full).use { v ->
            v.join(x.place.waiting().single(), code)
            assertEquals(listOf("a.txt"), v.names())
        }
        assertEquals(0, x.place.waiting().size)
    }

    /** Si esce dall'app mentre si apre: con la chiave già azzerata non si apre niente, nemmeno una cassaforte che sembra rovinata. */
    @Test fun aForgottenKeyOpensNothing() {
        val x = kit()
        val f = x.fill()
        val keys = f.keys()
        val opening = f.unwrap(keys, x.phone.cipher(keys.phone!!))
        opening.forget()
        assertEquals(VaultProblem.CLOSED, assertThrows(VaultException::class.java) { f.open(opening).close() }.problem)
        x.open(f).use(::assertFine)
    }

    /** Il file delle chiavi non si rilegge mentre si cambia livello: la busta nuova deve sembrare più nuova di tutte. */
    @Test fun revisionsNeverGoBack() {
        val x = kit()
        val f = x.fill()
        x.open(f).use { v ->
            repeat(3) { v.reseal(x.phone.seal(VaultLevel.EASY)) }
            val before = v.keys.revision
            for (name in listOf("keys", "keys.copy")) File(f.root, name).writeText("rovinato")
            v.reseal(x.phone.seal(VaultLevel.RECOMMENDED))
            assertTrue(f.keys().revision > before)
        }
    }

    /** Un lavoro lungo tiene occupata la cassaforte: chiedere se c'è un punto da scrivere non deve aspettarlo, perché lo chiede chi chiude. */
    @Test fun closingDoesNotWaitForThePlaces() {
        val x = kit()
        x.create().use { v ->
            val item = v.put("a.txt").id
            val places = VaultPlaces(v.store)
            places.put(item, "file/a.txt", "seconds", "3")
            val busy = CountDownLatch(1)
            val end = CountDownLatch(1)
            val worker = thread { v.folder.working { busy.countDown(); end.await() } }
            busy.await()
            val writer = thread { places.flush() }
            Thread.sleep(300)
            val answered = CountDownLatch(1)
            val asking = thread { places.dirty; answered.countDown() }
            val quick = answered.await(3, TimeUnit.SECONDS)
            // cambiato mentre si scrive: non si perde
            if (quick) places.put(item, "file/a.txt", "seconds", "4")
            end.countDown()
            listOf(worker, writer, asking).forEach { it.join() }
            assertTrue(quick)
            assertTrue(places.dirty)
            places.flush()
            assertFalse(places.dirty)
            assertEquals("4", VaultPlaces(v.store).get(item, "file/a.txt", "seconds"))
        }
    }
}
