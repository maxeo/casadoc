package net.maxeo.casadoc.cloud

import net.maxeo.casadoc.files.Answer
import net.maxeo.casadoc.files.Choice
import net.maxeo.casadoc.files.Conflict
import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Outcome
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.files.Renames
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
import java.io.InputStream
import kotlin.concurrent.thread

/** Copia e spostamento col telefono e fra collegamenti: qualunque cosa vada storta, l'originale o la copia c'è sempre tutto. */
class RemoteTransferTest {
    @get:Rule val temp = TemporaryFolder()
    private val phone by lazy { temp.newFolder("phone") }
    private val work by lazy { File(temp.root, "work") }
    private var free = Long.MAX_VALUE
    private val operations by lazy { FileOperations({ phone }, Renames::rename, { free }) }
    private val asked = ArrayList<Conflict>()
    private var trouble = FolderStore.Trouble()

    private fun folder(name: String) = File(temp.root, name).also { it.mkdirs() }
    private fun store(name: String, vararg features: RemoteFeature = arrayOf(RemoteFeature.RANGE, RemoteFeature.MOVE)) = FolderStore(folder(name), features.toSet()) { trouble }

    private fun file(root: File, path: String, text: String = path) = File(root, path).apply {
        parentFile!!.mkdirs()
        writeText(text)
        setLastModified(1_600_000_000_000)
    }

    private fun tree(root: File) = root.walk().filter { it != root }.map { it.relativeTo(root).invariantSeparatorsPath + if (it.isFile) "=" + it.readText() else "/" }.sorted().toList()

    private fun transfer(progress: Progress = Progress(), choice: Choice? = Choice.KEEP_BOTH, forAll: Boolean = false) = RemoteTransfer(operations, work, progress) { c ->
        asked += c
        choice?.let { Answer(it, forAll) }
    }

    private fun RemoteStore.entries(folder: String = "/") = all(folder) {}
    private fun top(s: RemoteStore) = Arrival.Remote(s, listOf(s.root), "Server")
    private fun Outcome.clean() = also { assertEquals(emptyList<String>(), it.failures.map { f -> f.name }) }

    /** Niente resti: né file a metà sul telefono, né quelli di passaggio. */
    private fun noLeftovers() {
        assertEquals(emptyList<String>(), work.list().orEmpty().toList())
        assertEquals(emptyList<String>(), phone.walk().filter { it.isFile && (it.path.contains("temp") || it.name.endsWith(".part")) }.map { it.path }.toList().filter { ".trash" in it.lowercase() })
    }

    @Test fun treesGoUpAndDown() {
        file(phone, "Viaggio/a.txt")
        file(phone, "Viaggio/dentro/b.txt")
        File(phone, "Viaggio/vuota").mkdirs()
        val s = store("s")
        assertEquals(1, transfer().upload(listOf(File(phone, "Viaggio")), top(s), false).clean().done)
        assertEquals(tree(phone), tree(folder("s")))
        File(phone, "Viaggio").deleteRecursively()
        trouble = FolderStore.Trouble(page = 1)
        assertEquals(1, transfer().fetch(s, s.entries(), Arrival.Phone(phone), false).clean().done)
        assertEquals(tree(folder("s")), tree(phone).filter { !it.startsWith(".") })
        noLeftovers()
    }

    @Test fun moveRemovesOnlyWhatArrived() {
        file(phone, "V/a.txt")
        file(phone, "V/b.txt")
        val s = store("s")
        transfer().upload(listOf(File(phone, "V")), top(s), true).clean()
        assertFalse(File(phone, "V").exists())
        assertEquals(listOf("V/", "V/a.txt=V/a.txt", "V/b.txt=V/b.txt"), tree(folder("s")))
        transfer().fetch(s, s.entries(), Arrival.Phone(phone), true).clean()
        assertEquals(emptyList<String>(), tree(folder("s")))
        assertEquals("V/b.txt", File(phone, "V/b.txt").readText())
        noLeftovers()
    }

    @Test fun betweenTwoServers() {
        file(folder("a"), "V/x/a.txt")
        val a = store("a")
        val b = store("b")
        transfer().fetch(a, a.entries(), top(b), false).clean()
        assertEquals(tree(folder("a")), tree(folder("b")))
        transfer(choice = Choice.REPLACE).fetch(a, a.entries(), top(b), true).clean()
        assertEquals(emptyList<String>(), tree(folder("a")))
        assertEquals("V/x/a.txt", File(folder("b"), "V/x/a.txt").readText())
        noLeftovers()
    }

    @Test fun moveInsideOneServerCarriesNoBytes() {
        file(folder("a"), "a.txt")
        folder("a/D")
        val a = store("a")
        val out = transfer().fetch(a, a.entries().filter { !it.folder }, Arrival.Remote(a, listOf("/", "/D"), "D"), true).clean()
        assertEquals(1, out.done)
        assertEquals(listOf("D/", "D/a.txt=a.txt"), tree(folder("a")))
        assertTrue(a.calls.none { it.startsWith("read") || it.startsWith("write") })
    }

    @Test fun duplicateNames() {
        file(phone, "a.txt", "nuovo")
        file(folder("s"), "a.txt", "vecchio")
        val s = store("s")
        assertEquals(1, transfer(choice = Choice.SKIP).upload(listOf(File(phone, "a.txt")), top(s), true).skipped)
        assertEquals(listOf("a.txt=vecchio"), tree(folder("s")))
        assertEquals("Server", asked.single().place)
        transfer(choice = Choice.KEEP_BOTH).upload(listOf(File(phone, "a.txt")), top(s), false).clean()
        assertEquals(2, tree(folder("s")).size)
        transfer(choice = Choice.REPLACE).upload(listOf(File(phone, "a.txt")), top(s), false).clean()
        assertEquals("nuovo", File(folder("s"), "a.txt").readText())
        assertTrue(transfer(choice = null).upload(listOf(File(phone, "a.txt")), top(s), true).cancelled)
        assertTrue(File(phone, "a.txt").exists())
    }

    @Test fun oneAnswerForAll() {
        for (n in 1..5) { file(phone, "V/$n.txt", "nuovo"); file(folder("s"), "V/$n.txt", "vecchio") }
        val s = store("s")
        transfer(choice = Choice.REPLACE, forAll = true).upload(listOf(File(phone, "V")), top(s), false).clean()
        assertEquals(1, asked.size)
        assertTrue(folder("s").walk().filter { it.isFile }.all { it.readText() == "nuovo" })
    }

    /** Un file non prende mai il posto di una cartella, né il contrario. */
    @Test fun fileNeverReplacesFolder() {
        file(phone, "x", "file")
        file(folder("s"), "x/dentro.txt")
        val s = store("s")
        transfer(choice = Choice.REPLACE).upload(listOf(File(phone, "x")), top(s), false).clean()
        assertTrue(File(folder("s"), "x/dentro.txt").exists())
        assertEquals(3, tree(folder("s")).size)
        File(phone, "x").delete()
        file(phone, "x/mio.txt")
        file(folder("t"), "x", "file")
        transfer(choice = Choice.REPLACE).fetch(store("t"), store("t").entries(), Arrival.Phone(phone), true).clean()
        assertTrue(File(phone, "x/mio.txt").exists())
    }

    @Test fun lineFallsWhileMoving() {
        file(phone, "V/a.txt", "x".repeat(300_000))
        file(phone, "V/b.txt")
        val s = store("s")
        trouble = FolderStore.Trouble(drop = 100_000)
        var out = transfer().upload(listOf(File(phone, "V")), top(s), true)
        assertEquals(0, out.done)
        assertEquals(1, out.failures.size)
        assertEquals(300_000L, File(phone, "V/a.txt").length())
        assertTrue(File(phone, "V/b.txt").exists())
        assertEquals(listOf("V/"), tree(folder("s")))

        file(folder("s"), "big.txt", "y".repeat(300_000))
        out = transfer().fetch(s, s.entries().filter { it.name == "big.txt" }, Arrival.Phone(phone), true)
        assertEquals(1, out.failures.size)
        assertTrue(File(folder("s"), "big.txt").exists())
        assertFalse(File(phone, "big.txt").exists())
        noLeftovers()
    }

    /** Sostituendo, quello di prima resta finché il nuovo non è intero. */
    @Test fun failedReplaceKeepsTheOldFile() {
        file(folder("s"), "a.txt", "y".repeat(300_000))
        file(phone, "a.txt", "mio")
        trouble = FolderStore.Trouble(drop = 100_000)
        val s = store("s")
        assertEquals(1, transfer(choice = Choice.REPLACE).fetch(s, s.entries(), Arrival.Phone(phone), true).failures.size)
        assertEquals("mio", File(phone, "a.txt").readText())
        noLeftovers()
    }

    /** Il server dà di meno di quello che aveva detto, e chiude come se niente fosse. */
    @Test fun shortFileIsNotAGoodCopy() {
        file(folder("s"), "a.txt", "tutto intero")
        val s = object : RemoteStore by store("s") {
            override fun read(id: String, from: Long): InputStream = "tutto".byteInputStream()
        }
        assertEquals(1, transfer().fetch(s, s.entries(), Arrival.Phone(phone), true).failures.size)
        assertFalse(File(phone, "a.txt").exists())
        assertTrue(File(folder("s"), "a.txt").exists())
    }

    @Test fun originalChangedMeanwhileIsKept() {
        val there = file(folder("s"), "a.txt", "prima")
        val base = store("s")
        val s = object : RemoteStore by base {
            override fun read(id: String, from: Long) = base.read(id, from).also { there.writeText("dopo!") }
        }
        assertEquals(1, transfer().fetch(s, s.entries(), Arrival.Phone(phone), true).failures.size)
        assertEquals("dopo!", there.readText())

        val here = file(phone, "b.txt", "prima")
        val t = object : RemoteStore by base {
            override fun write(folder: String, name: String, size: Long, source: InputStream, replacing: RemoteEntry?) = base.write(folder, name, size, source, replacing).also { here.writeText("dopo") }
        }
        assertEquals(1, transfer().upload(listOf(here), top(t), true).failures.size)
        assertEquals("dopo", here.readText())
    }

    /** Se non si sa quanto è grande, la copia non è verificata: l'originale resta. */
    @Test fun unknownSizeNeverDeletes() {
        file(folder("s"), "a.txt")
        val base = store("s")
        val s = object : RemoteStore by base {
            override fun list(folder: String, next: String?) = RemotePage(base.list(folder, next).entries.map { it.copy(size = null) })
            override fun entry(id: String) = base.entry(id).copy(size = null)
        }
        assertEquals(1, transfer().fetch(s, s.entries(), Arrival.Phone(phone), true).failures.size)
        assertTrue(File(folder("s"), "a.txt").exists())
        val b = object : RemoteStore by store("b") {
            override fun entry(id: String) = RemoteEntry(id, "x", false)
        }
        val here = file(phone, "b.txt")
        assertEquals(1, transfer().upload(listOf(here), top(b), true).failures.size)
        assertTrue(here.exists())
    }

    /** Due collegamenti alla stessa cartella: spostare di qua e di là, sostituendo, non deve far sparire il file. */
    @Test fun sameFileThroughTwoConnections() {
        file(folder("s"), "a.txt", "unico")
        val a = store("s")
        val b = store("s")
        transfer(choice = Choice.REPLACE).fetch(a, a.entries(), top(b), true)
        assertEquals(listOf("a.txt=unico"), tree(folder("s")))
    }

    @Test fun insideItself() {
        file(folder("s"), "V/D/a.txt")
        val s = store("s")
        val inside = Arrival.Remote(s, listOf("/", "/V", "/V/D"), "D")
        for (move in listOf(true, false)) assertThrows(FileProblem::class.java) { transfer().fetch(s, s.entries(), inside, move) }
        assertThrows(FileProblem::class.java) { transfer().fetch(s, s.entries(), top(s), true) }
        assertEquals(listOf("V/", "V/D/", "V/D/a.txt=V/D/a.txt"), tree(folder("s")))
        // copiare dov'è già ne fa un altro
        transfer().fetch(s, s.entries(), top(s), false).clean()
        assertEquals(6, tree(folder("s")).size)
    }

    @Test fun cancelInterruptsASlowServer() {
        file(folder("s"), "a.txt")
        val s = store("s")
        val entries = s.entries()
        trouble = FolderStore.Trouble(slow = 60_000)
        val progress = Progress()
        val started = System.currentTimeMillis()
        thread { Thread.sleep(300); progress.cancel() }
        assertTrue(transfer(progress).fetch(s, entries, Arrival.Phone(phone), true).cancelled)
        assertTrue(System.currentTimeMillis() - started < 10_000)
        assertFalse(Thread.currentThread().isInterrupted)
        assertTrue(File(folder("s"), "a.txt").exists())
        noLeftovers()
    }

    @Test fun refusedStopsAtOnce() {
        for (n in 1..20) file(phone, "$n.txt")
        val s = store("s")
        trouble = FolderStore.Trouble(problem = RemoteProblem.AUTH)
        val out = transfer().upload(phone.listFiles()!!.filter { it.isFile }, top(s), true)
        assertEquals(0, out.done)
        assertEquals(1, out.failures.size)
        assertEquals(20, phone.listFiles()!!.count { it.isFile })
    }

    @Test fun phoneIsFull() {
        file(folder("s"), "a.txt")
        val s = store("s")
        free = 1000
        assertThrows(FileProblem::class.java) { transfer().fetch(s, s.entries(), Arrival.Phone(phone), false) }
    }

    /** Un nome scelto da un server non esce dalla cartella. */
    @Test fun hostileNames() {
        val s = object : RemoteStore by store("s") {
            override fun list(folder: String, next: String?) = RemotePage(listOf("../fuori.txt", "/etc/x", "..", "a\u0000b", "").mapIndexed { n, name -> RemoteEntry("$n", name, false, 1) })
            override fun entry(id: String) = list("/").entries[id.toInt()]
            override fun read(id: String, from: Long): InputStream = "x".byteInputStream()
        }
        val out = transfer().fetch(s, s.entries(), Arrival.Phone(phone), false)
        assertEquals(5, out.done + out.failures.size)
        assertFalse(File(temp.root, "fuori.txt").exists())
        assertTrue(out.changed.all { it.canonicalFile.parentFile == phone.canonicalFile })
        for (n in listOf("..", ".", "", "a/b", "\u0000", " ")) FileNames.clean(n).let { assertTrue(it, it.isNotBlank() && '/' !in it && '\u0000' !in it && it != ".." && it != ".") }
    }

    @Test fun editedFileGoesBackOnlyIfUnchanged() {
        val there = file(folder("s"), "a.txt", "prima")
        val s = store("s")
        val opened = s.entry("/a.txt")
        val saved = s.replace("/", opened, "mio".toByteArray(), false)
        assertNotNull(saved)
        assertEquals("mio", there.readText())
        there.writeText("di un altro")
        assertNull(s.replace("/", saved!!, "ancora mio".toByteArray(), false))
        assertEquals("di un altro", there.readText())
        there.delete()
        assertNull(s.replace("/", saved, "ancora mio".toByteArray(), false))
        assertFalse(there.exists())
        assertNotNull(s.replace("/", saved, "ancora mio".toByteArray(), true))
        assertEquals("ancora mio", there.readText())
    }

    @Test fun editedFileWithoutVersions() {
        trouble = FolderStore.Trouble(versions = false)
        val there = file(folder("s"), "a.txt", "prima")
        val s = store("s")
        val opened = s.entry("/a.txt")
        there.writeText("dopo!")
        assertNull(s.replace("/", opened, "mio".toByteArray(), false))
        assertEquals("dopo!", there.readText())
    }
}
