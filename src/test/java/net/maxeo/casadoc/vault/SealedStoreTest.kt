package net.maxeo.casadoc.vault

import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.library.FolderTree
import net.maxeo.casadoc.library.LibraryFolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.Random

class SealedStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private var count = 0
    private fun kit(breaker: Breaker = Breaker()) = VaultKit(temp.newFolder("p${count++}"), breaker = breaker)
    private val big = ByteArray(600_000).also { Random(3).nextBytes(it) }
    private fun SealedStore.bytes(id: String, path: String) = stream(id, path).use { it.readBytes() }
    private fun source(path: String, bytes: ByteArray) = SealedSource(path, bytes, 5_000)
    private val two = listOf(source("content/testo.md", "ciao".toByteArray()), source("content/attachments/foto.jpg", big))

    @Test fun addEditTrashDelete() {
        val k = kit()
        val v = k.create()
        val s = v.store
        s.writeFolders(FolderTree(listOf(LibraryFolder("a", "Casa", null))))
        val x = s.add(two, JsonObject("position" to JsonText("3")))
        assertEquals(big.size + 4L, x.size)
        assertTrue(big.contentEquals(s.bytes(x.id, "content/attachments/foto.jpg")))
        val y = s.edit(x.id, x.revision, put = listOf(source("content/testo.md", big), source("content/nuovo.txt", "n".toByteArray())), remove = setOf("content/attachments/foto.jpg"))
        assertEquals(setOf("content/testo.md", "content/nuovo.txt"), y.entries.map { it.path }.toSet())
        assertTrue(big.contentEquals(s.bytes(x.id, "content/testo.md")))
        assertEquals("i file di prima non restano", 2, File(k.folder.items, x.id).list()!!.size)
        // chi partiva dalla versione di prima non la schiaccia
        assertEquals(VaultProblem.CHANGING, assertThrows(VaultException::class.java) { s.edit(x.id, x.revision, put = two) }.problem)
        s.trash(x.id, 1_000)
        v.close()
        k.open().use { w ->
            assertEquals(1_000L, w.store.item(x.id).trashed)
            assertEquals("Casa", w.store.folders()["a"]!!.name)
            assertEquals("3", w.store.item(x.id).extra["position"].text)
            w.store.tidyTrash(500)
            w.store.restore(x.id)
            assertNull(w.store.item(x.id).trashed)
            w.store.tidyTrash(5_000)
            assertEquals(1, w.store.items().size)
            w.store.delete(x.id)
            assertEquals(0, w.store.items().size)
        }
        assertEquals(emptyList<String>(), k.folder.items.list()!!.toList() + k.folder.incoming.list()!!)
        k.open().use { assertTrue(it.store.report.missing.isEmpty()) }
    }

    /** Fermandosi a ogni passo resta la versione di prima o quella nuova, intera, e niente che nessuno cita. */
    @Test fun brokenAtEveryStep() {
        val small = "nuovo".toByteArray()
        val changes = listOf<Pair<String, (SealedStore, SealedItem) -> Unit>>(
            "modifica" to { s, x -> s.edit(x.id, x.revision, put = listOf(source("content/testo.md", big), source("content/attachments/foto.jpg", small))) },
            "elimina" to { s, x -> s.delete(x.id) },
            "aggiunge" to { s, _ -> s.add(listOf(source("a.bin", big))) },
            "cestina" to { s, x -> s.trash(x.id, 9) },
            "cartelle" to { s, _ -> s.writeFolders(FolderTree(listOf(LibraryFolder("b", "Nuova", null)))) })
        for ((name, change) in changes) for (trouble in Trouble.entries) {
            var at = 0
            while (true) {
                val b = Breaker(at, trouble)
                val k = kit(b)
                val v = k.create()
                val x = v.store.add(two)
                b.armed = true
                runCatching { change(v.store, x) }
                b.armed = false
                val case = "$name $trouble $at"
                fun check(s: SealedStore) {
                    val old = s.items().firstOrNull { it.id == x.id }
                    if (old != null) {
                        val text = s.bytes(x.id, "content/testo.md")
                        val photo = s.bytes(x.id, "content/attachments/foto.jpg")
                        assertTrue(case, "ciao" == String(text) && big.contentEquals(photo) || name == "modifica" && big.contentEquals(text) && small.contentEquals(photo))
                    } else assertEquals(case, "elimina", name)
                    s.items().filter { it.id != x.id }.forEach { assertTrue(case, big.contentEquals(s.bytes(it.id, "a.bin"))) }
                }
                if (trouble != Trouble.KILLED) check(v.store)
                v.close()
                val again = k.again()
                val f = again.folder
                again.moves(f).settle()
                again.open(f).use { w ->
                    check(w.store)
                    val r = w.store.report
                    assertTrue(case, r.damaged.isEmpty() && r.older.isEmpty() && r.missing.isEmpty() && !r.foldersLost)
                    for (i in w.store.items()) assertEquals(case, i.entries.mapNotNull { it.place }.toSet() + "meta", File(f.items, i.id).list()!!.toSet())
                    assertEquals(case, w.store.items().map { it.id }.toSet(), f.items.list()!!.toSet())
                }
                assertEquals(case, 0, f.incoming.list()!!.size)
                if (!b.hit) break
                at++
            }
            assertTrue("$name $trouble: $at", at >= 2)
        }
    }

    @Test fun whatDoesNotAddUp() {
        val k = kit()
        val v = k.create()
        val x = v.store.add(two)
        val y = v.store.add(two)
        val z = v.store.add(two)
        val w = v.store.add(two)
        val f = k.folder
        val old = File(f.items, "${x.id}/meta").readBytes()
        v.store.edit(x.id, 1, put = listOf(source("content/testo.md", "due".toByteArray())))
        v.close()
        // uno riportato indietro, uno tolto, uno rovinato, e la scheda di uno al posto di quella di un altro
        File(f.items, "${x.id}/meta").writeBytes(old)
        File(f.items, y.id).deleteRecursively()
        File(f.items, "${z.id}/meta").let { it.writeBytes(it.readBytes().also { b -> b[40]++ }) }
        val before = VaultKit.picture(f.items)
        k.open().use {
            val r = it.store.report
            assertEquals(setOf(x.id), r.older)
            assertEquals(setOf(y.id), r.missing)
            assertEquals(setOf(z.id), r.damaged)
            assertFalse(r.foldersLost)
            // si legge, e l'avviso resta anche dopo aver scritto altro
            assertEquals("ciao", String(it.store.bytes(x.id, "content/testo.md")))
            it.store.trash(w.id, 1)
        }
        assertEquals(before.filterKeys { w.id !in it }, VaultKit.picture(f.items).filterKeys { w.id !in it })
        k.open().use { assertEquals(setOf(x.id), it.store.report.older) }
        File(f.items, "${x.id}/meta").copyTo(File(f.items, "${w.id}/meta"), true)
        k.open().use { assertTrue(w.id in it.store.report.damaged) }
    }

    @Test fun lostCatalog() {
        val k = kit()
        val v = k.create()
        v.store.writeFolders(FolderTree(listOf(LibraryFolder("a", "Casa", null))))
        val x = v.store.add(two)
        v.close()
        val f = k.folder
        f.catalog.writeBytes(ByteArray(50))
        k.open().use {
            assertTrue(it.store.report.foldersLost)
            assertEquals("ciao", String(it.store.bytes(x.id, "content/testo.md")))
            it.store.writeFolders(FolderTree())
        }
        assertEquals("quello che non si leggeva resta da parte", 50L, File(f.root, "catalog.damaged").length())
        k.open().use { assertFalse(it.store.report.foldersLost) }
    }

    @Test fun closingStopsReaders() {
        val k = kit()
        val v = k.create()
        val x = v.store.add(two)
        val channels = x.entries.map { v.store.channel(x.id, it.path) }
        channels.forEach { it.read(ByteBuffer.allocate(2)) }
        v.close()
        channels.forEach { assertThrows(IOException::class.java) { it.read(ByteBuffer.allocate(2)) } }
        assertEquals(VaultProblem.CLOSED, assertThrows(VaultException::class.java) { v.store.items() }.problem)
        assertTrue(x.entries.all { e -> e.key?.all { it == 0.toByte() } != false && e.data?.all { it == 0.toByte() } != false })
        v.close()
    }

    /** Chiusa mentre si aggiunge un documento: non si finisce con una chiave azzerata. */
    @Test fun closedWhileWriting() {
        val k = kit()
        val v = k.create()
        val e = assertThrows(VaultException::class.java) {
            v.store.add(listOf(SealedSource("a.bin", big.size.toLong(), 0) { v.close(); big.inputStream() }))
        }
        assertEquals(VaultProblem.CLOSED, e.problem)
        k.open().use { assertTrue(it.store.items().isEmpty() && it.store.report.damaged.isEmpty()) }
    }

    @Test fun strangePaths() {
        for (p in listOf("", "/a", "a/", "../a", "a/../b", "a//b", "a\\b", ".", "a\u0000")) assertFalse(p, SealedEntry.validPath(p))
        for (p in listOf("a", "content/a b.txt", ".gitignore", "file/..a")) assertTrue(p, SealedEntry.validPath(p))
        kit().create().use { assertThrows(IllegalArgumentException::class.java) { it.store.add(listOf(source("../fuori", big))) } }
    }

    @Test fun datesTellNothing() {
        val k = kit()
        k.create().use { it.store.add(two) }
        val f = k.folder.root
        assertEquals(1, f.walkTopDown().filter { it.isFile }.map { it.lastModified() }.toSet().size)
    }
}
