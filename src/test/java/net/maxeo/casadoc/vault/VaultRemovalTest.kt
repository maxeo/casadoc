package net.maxeo.casadoc.vault

import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.library.FolderTree
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.library.LibraryFolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.util.Random
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicInteger

/** Togliendo la cassaforte ogni documento torna fuori, e dovunque ci si fermi c'è sempre, intero, una volta sola. */
class VaultRemovalTest {
    @get:Rule val temp = TemporaryFolder()
    private val count = AtomicInteger()
    private val big = ByteArray(200_000).also { Random(7).nextBytes(it) }

    /** Tre cose dentro: un documento in una sottocartella, un file fuori da tutte e uno nel cestino. */
    private val first by lazy {
        val kit = VaultKit(temp.newFolder("first"))
        val expected: List<String>
        kit.create().use { vault ->
            val top = LibraryFolder(UUID.randomUUID().toString(), "Salute", null)
            val visits = LibraryFolder(UUID.randomUUID().toString(), "Visite", top.id)
            vault.store.writeFolders(FolderTree(listOf(top, visits, LibraryFolder(UUID.randomUUID().toString(), "Vuota", null))))
            // una con lo stesso nome, di qua, c'è già
            kit.library.createFolder("salute", null)
            val document = kit.library.create("Visita", null).also { kit.library.saveText(it, "Testo") }
            val file = kit.library.createFile(big.inputStream(), "analisi.bin", null)
            val old = kit.library.createFile("vecchio".byteInputStream(), "vecchio.txt", null)
            expected = listOf(document, file, old).map { picture(kit.library.home(it)) }
            val moves = kit.moves(vault.folder)
            moves.moveIn(vault.store, document, visits.id)
            moves.moveIn(vault.store, file, null)
            vault.store.trash(moves.moveIn(vault.store, old, null), 1_000L)
        }
        kit to expected
    }

    /** Una copia di quella: rifarla ogni volta durerebbe minuti. */
    private inner class Made(breaker: Breaker = Breaker()) {
        val expected = first.second
        val kit = VaultKit(temp.newFolder("r${count.incrementAndGet()}").also { first.first.root.copyRecursively(it, overwrite = true) }, first.first.phone, breaker)
        val vault = kit.open()
    }

    private fun picture(home: File) = VaultKit.picture(home).filterKeys { it != Library.INFO && it != Library.DELETED }.toSortedMap().toString()
    private fun picture(s: SealedStore, x: SealedItem) = x.entries.filter { it.path != Library.INFO }.associate { e ->
        s.stream(x.id, e.path).use { it.readBytes() }.let { e.path to it.contentHashCode().toString() + "/" + it.size }
    }.toSortedMap().toString()

    private fun outside(l: Library) = (l.list().map { l.home(it.id) } + l.trashed().map { File(l.trash, it.id) }).map(::picture)
    private fun remove(k: VaultKit, x: OpenVault, progress: Progress = Progress()) = VaultRemoval(x, k.library, k.moves(x.folder)).run(progress)

    private fun assertAllBack(case: String, k: VaultKit, expected: Collection<String>) {
        val l = k.library
        assertEquals(case, expected.sorted(), outside(l).sorted())
        assertEquals(case, listOf("analisi.bin"), l.list().filter { l.folderOf(it.id) == null }.map { l.file(it.id)?.name })
        val place = l.list().firstNotNullOf { l.folderOf(it.id) }
        assertEquals(case, listOf("salute", "Visite"), l.folders().way(place).map { it.name })
        assertEquals("$case: le cartelle non si ripetono", listOf("Visite", "Vuota", "salute"), l.folders().all.map { it.name }.sorted())
        assertEquals(case, 1, l.trashed().size)
        // nel cestino i giorni ripartono da adesso
        assertTrue(case, l.trashed().single().deleted > 1_000_000L)
        assertEquals("$case: la cassaforte non c'è più", emptyList<VaultFolder>(), VaultFolder.all(k.vaults, k.disk))
        assertEquals(case, emptyList<String>(), k.vaults.list()!!.toList())
    }

    @Test fun everythingGoesBack() {
        val x = Made()
        var last = 0L to 0L
        remove(x.kit, x.vault, Progress { done, total, _ ->
            assertTrue(done >= last.first && done <= total)
            last = done to total
        })
        assertEquals(last.second, last.first)
        assertAllBack("tutto", x.kit, x.expected)
        // chi aspettava il suo turno non la rifà senza chiavi
        val e = assertThrows(VaultException::class.java) { x.vault.store.writeFolders(x.kit.library.folders()) }
        assertEquals(VaultProblem.CLOSED, e.problem)
        assertEquals(emptyList<String>(), x.kit.vaults.list()!!.toList())
    }

    @Test fun anEmptyOneJustGoes() {
        val kit = VaultKit(temp.newFolder())
        remove(kit, kit.create())
        assertEquals(emptyList<String>(), kit.vaults.list()!!.toList())
    }

    /** L'app muore, un passo non riesce o il disco è pieno, prima di ogni passo: poi si riprende e si finisce. */
    @Test fun brokenAtEveryStep() {
        // insieme: quasi tutto il tempo è aspettare il disco
        Trouble.entries.parallelStream().forEach { trouble ->
            var at = 0
            while (true) {
                val b = Breaker(at, trouble)
                val x = Made(b)
                b.armed = true
                val result = runCatching { remove(x.kit, x.vault) }
                b.armed = false
                val case = "$trouble $at"
                x.vault.close()

                val again = x.kit.again()
                val f = VaultFolder.all(again.vaults, again.disk).singleOrNull()
                if (result.isSuccess) assertEquals(case, null, f)
                if (f != null) {
                    again.moves(f).settle()
                    again.open(f).use { w ->
                        val inside = w.store.items().map { picture(w.store, it) }
                        assertEquals("$case: ognuno una volta sola, intero", x.expected.sorted(), (outside(again.library) + inside).sorted())
                        val r = w.store.report
                        assertTrue(case, r.damaged.isEmpty() && r.older.isEmpty() && r.missing.isEmpty() && !r.foldersLost)
                        remove(again, w)
                    }
                }
                assertAllBack(case, again, x.expected)
                if (!b.hit) break
                at++
            }
            assertTrue("$trouble: $at passi", at >= 20)
        }
    }

    /** Fermata a metà: quello che è uscito è fuori, il resto è ancora dentro, e la seconda volta finisce. */
    @Test fun stopped() {
        val x = Made()
        lateinit var p: Progress
        p = Progress { _, _, _ -> if (x.vault.store.items().size == 2) p.cancel() }
        assertThrows(CancellationException::class.java) { remove(x.kit, x.vault, p) }
        assertEquals(2, x.vault.store.items().size)
        assertEquals(1, outside(x.kit.library).size)
        remove(x.kit, x.vault)
        assertAllBack("ripresa", x.kit, x.expected)
    }

    /** Uno rovinato non ferma gli altri, ma la cassaforte resta: dentro c'è ancora lui. */
    @Test fun damagedOneStays() {
        val x = Made()
        val bad = x.vault.store.items().first { it.size >= big.size }
        File(x.vault.folder.items, bad.id).walkTopDown().filter { it.isFile }.maxBy { it.length() }.let { f ->
            RandomAccessFile(f, "rw").use {
                it.seek(f.length() / 2)
                val b = it.read()
                it.seek(f.length() / 2)
                it.write(b xor 1)
            }
        }
        repeat(2) {
            val e = runCatching { remove(x.kit, x.vault) }.exceptionOrNull()
            assertTrue("$e", e is java.io.IOException)
            assertEquals(listOf(bad.id), x.vault.store.items().map { it.id })
            assertEquals(2, outside(x.kit.library).size)
        }
        x.vault.close()
        assertFalse(VaultFolder.all(x.kit.vaults, x.kit.disk).isEmpty())
        assertTrue(File(x.vault.folder.items, bad.id).isDirectory)
    }
}
