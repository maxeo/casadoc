package net.maxeo.casadoc.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Quale dei due cestini, quanto c'è in ognuno e da quando. */
class TrashBinsTest {
    @get:Rule val temp = TemporaryFolder()
    private val phone by lazy { temp.newFolder("phone") }
    private val card by lazy { temp.newFolder("card") }

    /** Un cestino di Android finto: sa di [known] file e rifiuta quelli di [refuses]. */
    private inner class Fake(val refuses: Set<String> = emptySet(), val unknown: Set<String> = emptySet(), val onPut: () -> Unit = {}) : SystemTrash {
        val asked = ArrayList<List<File>>()
        val taken = ArrayList<File>()

        override fun find(files: List<File>): Map<File, String> {
            asked += files
            return files.filter { it.name !in unknown }.associateWith { it.path }
        }

        override fun put(file: File, uri: String): Boolean {
            onPut()
            if (file.name in refuses) return false
            taken += file
            return file.renameTo(file.resolveSibling(".trashed-1800000000-${file.name}"))
        }

        override fun release(folder: File) = folder.walkTopDown().filter { Trash.isSystem(it) }.toList().map { f -> Trash.systemOrigin(f).also { f.renameTo(it) } }
    }

    private fun file(path: String, root: File = phone) = File(root, path).apply {
        parentFile!!.mkdirs()
        writeText(path)
    }

    private fun trashing(system: SystemTrash?) = Trashing({ if (it.startsWith(card)) card else phone }, phone, system)
    private fun inCasadoc(root: File = phone) = Trash(root).list().map { it.origin.name }.toSet()

    @Test fun singleFilesGoToAndroidAndTheRestToCasadoc() {
        val system = Fake()
        val folder = file("Viaggio/a.jpg").parentFile!!
        file("Muta/.nomedia")
        val all = listOf(file("DCIM/mare.jpg"), file("senza"), file("DCIM/.nascosto.jpg"), file(".chiusa/b.jpg"), file("Muta/dentro/c.jpg"), file("d.jpg", card), file("è".repeat(120) + ".txt"), folder)
        val r = trashing(system).put(all, Progress())
        assertEquals(listOf("mare.jpg", "senza"), system.taken.map { it.name })
        assertEquals(8, r.done)
        assertEquals(all.drop(2), r.moved)
        assertEquals(setOf(".nascosto.jpg", "b.jpg", "c.jpg", all[6].name, "Viaggio"), inCasadoc())
        assertEquals(setOf("d.jpg"), inCasadoc(card))
        assertTrue(all.none { it.exists() })
    }

    /** Svuotando va via tutto: se nel cestino c'era già altro si dice quanto è arrivato adesso. */
    @Test fun theHeapTellsWhatWasAlreadyThere() {
        fun put(name: String): String {
            val before = Trash(phone).list().map { it.id }.toSet()
            Trash(phone).put(file(name))
            return Trash(phone).list().single { it.id !in before }.id
        }
        val old = put("vecchio.txt")
        val fresh = put("nuovo")
        val all = Trash(phone).list()
        assertEquals("vecchio.txtnuovo".length.toLong(), TrashHeap(all, setOf(fresh)).size)
        assertEquals("nuovo".length.toLong(), TrashHeap(all, setOf(fresh)).arrived)
        // tutto di adesso, o niente: non c'è da distinguere
        assertEquals(null, TrashHeap(all, setOf(old, fresh)).arrived)
        assertEquals(null, TrashHeap(all, emptySet()).arrived)
    }

    @Test fun whatAndroidRefusesIsNeverLost() {
        val r = trashing(Fake(refuses = setOf("a.jpg"), unknown = setOf("b.jpg"))).put(listOf(file("a.jpg"), file("b.jpg"), file("c.jpg")), Progress())
        assertEquals(3, r.done)
        assertEquals(setOf("a.jpg", "b.jpg"), inCasadoc())
        assertEquals("a.jpg", Trash(phone).list().first { it.origin.name == "a.jpg" }.file.readText())
        // Android 10
        trashing(null).put(listOf(file("d.jpg")), Progress())
        assertTrue("d.jpg" in inCasadoc())
    }

    @Test fun aFileDeletedBeforeItsFolderStaysOnItsOwn() {
        val a = file("Viaggio/a.jpg")
        file("Viaggio/b.jpg")
        val trashing = trashing(Fake())
        trashing.put(listOf(a), Progress())
        trashing.put(listOf(a.parentFile!!), Progress())
        val items = Trash(phone).list()
        assertEquals(setOf(a, a.parentFile), items.map { it.origin }.toSet())
        items.first { it.origin == a.parentFile }.let { folder ->
            assertEquals(listOf("b.jpg"), folder.file.list()!!.toList())
            Trash(phone).delete(folder)
        }
        assertEquals("Viaggio/a.jpg", Trash(phone).restore(Trash(phone).list().single()).readText())
    }

    @Test fun oneThatFailsDoesNotStopTheOthers() {
        val r = trashing(Fake()).put(listOf(File(phone, "manca.txt"), file("a.txt")), Progress())
        assertNotNull(r.refused)
        assertEquals(1, r.done)
    }

    @Test fun manyGoInGroupsAndCanBeCancelled() {
        val progress = Progress()
        var count = 0
        val system = Fake { if (++count == 60) progress.cancel() }
        val all = (1..120).map { file("f$it.txt") }
        val r = trashing(system).put(all, progress)
        assertTrue(r.cancelled)
        assertEquals(60, r.done)
        assertEquals(listOf(50, 50), system.asked.map { it.size })
        assertEquals(60, all.count { it.exists() })
    }

    private fun item(size: Long, uri: String? = null, document: String? = null) = File("x$size").let { TrashItem(it, it, it, 0, uri, document, FileEntry(it, false, size, 0)) }

    @Test fun totalsAreSplitByTrash() {
        val all = listOf(item(1, uri = "content://1"), item(10, document = "d"), item(100), item(200))
        val t = TrashTotals(all)
        fun of(p: TrashPart) = t[p].count to t[p].size
        assertEquals(4 to 311L, t.whole.count to t.whole.size)
        assertEquals(1 to 1L, of(TrashPart.ANDROID))
        assertEquals(3 to 310L, of(TrashPart.CASADOC))
        assertEquals(1 to 10L, of(TrashPart.DOCUMENTS))
        assertEquals(2 to 300L, of(TrashPart.FILES))
        assertTrue(t.split)
        assertFalse(TrashTotals(all.take(2)).split)
    }

    @Test fun whatIsInTheAndroidTrashIsNotAmongTheFiles() {
        file("DCIM/a.jpg")
        file("DCIM/.trashed-1800000000-b.jpg")
        file(".trash-storage/DCIM/.trashed-1800000000-c.jpg")
        fun names(folder: File) = FileList.list(folder, SortOrder(), hidden = true)!!.map { it.name }
        assertEquals(listOf("DCIM"), names(phone))
        assertEquals(listOf("a.jpg"), names(File(phone, "DCIM")))
        val walked = ArrayList<String>()
        FileTree.walk(phone, hidden = true) { f, _ -> walked += f.name }
        assertEquals(listOf("a.jpg"), walked)
    }

    @Test fun theDateOfAndroidComesFromTheExpiry() {
        val day = 86_400L
        val end = 1_800_000_000L
        val deleted = (end - 30 * day) * 1000
        assertEquals(deleted, Trash.systemDeleted(File("a.jpg"), end))
        assertEquals(deleted, Trash.systemDeleted(File("DCIM/.trashed-$end-a.jpg"), 0))
        val plain = file("a.jpg").apply { setLastModified(5_000_000) }
        assertEquals(5_000_000, Trash.systemDeleted(plain, 0))
    }
}
