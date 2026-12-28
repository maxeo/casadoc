package net.maxeo.casadoc.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CancellationException

/** Cestino, elenchi e ricerche. */
class FilesTest {
    @get:Rule val temp = TemporaryFolder()
    private val volume by lazy { temp.newFolder("volume") }
    private var time = 1_800_000_000_000
    private val trash by lazy { Trash(volume) { time } }
    private val day = 86_400_000L

    private fun file(path: String, text: String = path) = File(volume, path).apply {
        parentFile!!.mkdirs()
        writeText(text)
    }

    @Test fun trashKeepsWhereAndWhen() {
        val a = file("Foto/mare.jpg")
        val b = file("Musica/disco/uno.mp3").parentFile!!
        trash.put(a)
        time += 1000
        trash.put(b)
        assertFalse(a.exists() || b.exists())
        val items = trash.list()
        assertEquals(listOf(b, a), items.map { it.origin })
        assertEquals(time, items[0].deleted)
        assertEquals(a, trash.restore(items[1]))
        assertEquals("Foto/mare.jpg", a.readText())
        trash.delete(items[0])
        assertEquals(0, trash.list().size)
        assertEquals(0, File(volume, "${Trash.FOLDER}/cestino").list()!!.size)
    }

    @Test fun knowsWhereAndroidTrashComesFrom() {
        fun of(path: String) = Trash.systemOrigin(File(path)).invariantSeparatorsPath
        assertEquals("/m/0/DCIM/Camera/a-1.mp4", of("/m/0/.trash-storage/DCIM/Camera/.trashed-1800697086-a-1.mp4"))
        assertEquals("/m/0/DCIM/a.jpg", of("/m/0/DCIM/.trashed-1800697086-a.jpg"))
    }

    @Test fun spaceIsCountedByKindAndFolder() {
        file("DCIM/a.jpg", "x".repeat(50))
        file("DCIM/b.mp4", "x".repeat(70))
        file("DCIM/dentro/c.jpg", "x".repeat(10))
        file("DCIM/.trashed-1800697086-d.jpg", "x".repeat(900))
        file("vario.bin", "x".repeat(5))
        val s = SpaceScan.of(listOf(volume), 2, Progress())
        assertEquals(mapOf(Category.PHOTOS to 60L, Category.VIDEOS to 70L, null to 5L), s.kinds)
        assertEquals(listOf(70L, 50L, 10L), s.largest)
        // delle altre memorie contano solo i più grandi
        val both = SpaceScan.of(listOf(File(volume, "DCIM/dentro")), 2, Progress(), listOf(volume))
        assertEquals(mapOf(Category.PHOTOS to 10L), both.kinds)
        assertEquals(listOf(70L, 50L, 10L), both.largest)
        assertEquals(listOf(File(volume, "DCIM") to 120L, File(volume, "DCIM/dentro") to 10L), s.folders)
    }

    @Test fun restoringNeverOverwritesAndRemakesTheFolder() {
        val a = file("Foto/mare.jpg", "vecchio")
        trash.put(a)
        file("Foto/mare.jpg", "nuovo")
        assertEquals("mare (2).jpg", trash.restore(trash.list().single()).name)
        assertEquals("nuovo", a.readText())
        trash.put(a)
        FileTree.delete(a.parentFile!!)
        assertEquals("nuovo", trash.restore(trash.list().single()).readText())
    }

    @Test fun oldItemsGoAwayAloneAndNewOnesStay() {
        trash.put(file("vecchio.txt"))
        time += 20 * day
        trash.put(file("recente.txt"))
        time += 11 * day
        trash.tidy()
        assertEquals(listOf("recente.txt"), trash.list().map { it.origin.name })
    }

    @Test fun theTrashAndTheVolumeAreNeverTrashed() {
        trash.put(file("a.txt"))
        for (f in listOf(volume, File(volume, Trash.FOLDER), trash.list().single().file, File(volume, "Android/data").apply { mkdirs() }, File(volume, "manca")))
            assertThrows(f.path, FileProblem::class.java) { trash.put(f) }
        assertEquals(1, trash.list().size)
    }

    @Test fun aRuinedInfoNeverWritesOutsideTheVolume() {
        trash.put(file("Foto/a.txt"))
        val home = File(volume, "${Trash.FOLDER}/cestino").listFiles()!!.single()
        for (bad in listOf("rotto", "{\"path\": \"../../fuori.txt\", \"deleted\": 5}", "{\"path\": \"\"}")) {
            File(home, "info.json").writeText(bad)
            assertEquals(File(volume, "a.txt"), trash.list().single().origin)
        }
    }

    @Test fun deletingALinkLeavesWhatItPointsTo() {
        val outside = File(temp.newFolder("outside"), "prezioso.txt").apply { writeText("x") }
        val link = File(volume, "A/link").apply { parentFile!!.mkdirs() }
        try {
            Files.createSymbolicLink(link.toPath(), outside.parentFile!!.toPath())
        } catch (e: IOException) {
            assumeTrue("Windows qui non lascia fare collegamenti simbolici", false)
        }
        trash.put(link.parentFile!!)
        trash.delete(trash.list().single())
        assertTrue(outside.exists())
        // e girando la memoria non ci si entra
        Files.createSymbolicLink(File(volume, "ancora").toPath(), outside.parentFile!!.toPath())
        assertEquals(0, FileSearch.largest(listOf(volume), 10, Progress()).size)
    }

    @Test fun listsInOrder() {
        for (n in listOf("foto 10.jpg", "Foto 2.jpg", "àlbero.txt", "Zeta.pdf", ".nascosto")) file(n, "x".repeat(n.length))
        File(volume, "zz").mkdirs()
        File(volume, Trash.FOLDER).mkdirs()
        fun names(order: SortOrder, hidden: Boolean = false) = FileList.list(volume, order, hidden)!!.map { it.name }
        assertEquals(listOf("zz", "àlbero.txt", "Foto 2.jpg", "foto 10.jpg", "Zeta.pdf"), names(SortOrder()))
        assertEquals(listOf("zz", "Zeta.pdf", "foto 10.jpg", "Foto 2.jpg", "àlbero.txt"), names(SortOrder(descending = true)))
        assertEquals("foto 10.jpg", names(SortOrder(SortBy.SIZE, true))[1])
        assertEquals(listOf("zz", "Foto 2.jpg", "foto 10.jpg", "Zeta.pdf", "àlbero.txt"), names(SortOrder(SortBy.TYPE)))
        assertTrue(".nascosto" in names(SortOrder(), hidden = true))
        assertEquals("zz", names(SortOrder(foldersFirst = false)).last())
        assertFalse(Trash.FOLDER in names(SortOrder(), hidden = true))
        file("nuovo.txt").setLastModified(4_000_000_000_000)
        assertEquals("nuovo.txt", names(SortOrder(SortBy.DATE, true))[1])
        assertNull(FileList.list(File(volume, "manca"), SortOrder(), false))
    }

    @Test fun findsByNameAndType() {
        file("Documenti/Perché no.pdf")
        file("Foto/perche/mare.jpg")
        file(".nascosta/perche.txt")
        file("Android/data/app/perche.txt")
        fun find(q: String, c: Category? = null, hidden: Boolean = false) = ArrayList<String>().also { out -> FileSearch.find(volume, q, c, hidden, Progress()) { out += it.name } }.sorted()
        assertEquals(listOf("Perché no.pdf", "perche"), find("PERCHE"))
        assertEquals(listOf("Perché no.pdf"), find("perche", Category.DOCUMENTS))
        assertEquals(listOf("mare.jpg"), find("", Category.PHOTOS))
        assertEquals(listOf("Perché no.pdf", "perche", "perche.txt"), find("perche", hidden = true))
        val stopped = Progress().apply { cancel() }
        assertThrows(CancellationException::class.java) { FileSearch.find(volume, "x", null, false, stopped) {} }
    }

    @Test fun findsUpToALimit() {
        for (i in 1..3) file("prima/nota $i.txt")
        for (i in 4..5) file("seconda/nota $i.txt")
        file("seconda/altro.txt")
        val roots = listOf(File(volume, "prima"), File(volume, "seconda"))
        val out = ArrayList<String>()
        fun more(limit: Int, wanted: (FileEntry) -> Boolean = { true }): Boolean {
            out.clear()
            return FileSearch.find(roots, "nota", null, false, limit, Progress(), wanted) { out += it.name }
        }
        assertTrue(more(4))
        assertEquals(4, out.size)
        assertTrue(more(3))
        assertEquals(3, out.size)
        // arrivare giusto al limite non vuol dire che ce ne siano altri
        assertFalse(more(5))
        assertEquals(5, out.size)
        assertFalse(more(6))
        // quelli che non si mostrerebbero non contano
        assertFalse(more(4) { it.name != "nota 5.txt" })
        assertEquals(4, out.size)
        // chi annulla non riceve un elenco a metà come se fosse finito
        assertThrows(CancellationException::class.java) { FileSearch.find(roots, "nota", null, false, 1, Progress().apply { cancel() }, { true }) {} }
    }

    @Test fun largestAndDuplicates() {
        file("a.bin", "x".repeat(100))
        file("sotto/a copia.bin", "x".repeat(100))
        file("diverso.bin", "y".repeat(100))
        file("grande.bin", "z".repeat(500))
        file("vuoto1"); File(volume, "vuoto1").writeText("")
        file("vuoto2"); File(volume, "vuoto2").writeText("")
        File(volume, "a.bin").setLastModified(1_000_000_000_000)
        assertEquals(listOf(500L, 100L), FileSearch.largest(listOf(volume), 2, Progress()).map { it.size })
        val d = FileSearch.duplicates(listOf(volume), Progress()).single()
        assertEquals(listOf("a.bin", "a copia.bin"), d.files.map { it.name })
        assertEquals(100, d.waste)
        // a pari data resta quello senza « (2)»
        for (f in d.files) f.file.setLastModified(1_000_000_000_000)
        assertEquals("a.bin", FileSearch.duplicates(listOf(volume), Progress()).single().files[0].name)
    }

    /** Quanto pesano le copie si dice prima di cercarle, se non c'è troppo da leggere; quello già letto non conta. */
    @Test fun wasteOfTheCopies() {
        for (n in listOf("a", "b", "c")) file("$n.bin", "x".repeat(100))
        file("d.bin", "y".repeat(100))
        file("e.bin", "z".repeat(30))
        val read = HashMap<String, String>()
        assertNull(FileSearch.waste(listOf(volume), read, 399, Progress()))
        assertTrue(read.isEmpty())
        FileSearch.waste(listOf(volume), read, 400, Progress())!!.let { assertEquals(2 to 200L, it.copies to it.size) }
        assertEquals(4, read.size)
        FileSearch.waste(listOf(volume), read, 0, Progress())!!.let { assertEquals(2 to 200L, it.copies to it.size) }
        // un file cambiato si rilegge
        File(volume, "a.bin").apply { writeText("w".repeat(100)); setLastModified(1_000_000_000_000) }
        assertNull(FileSearch.waste(listOf(volume), read, 99, Progress()))
        assertEquals(1, FileSearch.waste(listOf(volume), read, 100, Progress())!!.copies)
        // la ricerca vera rilegge tutto, e lascia le impronte per la volta dopo
        val after = HashMap<String, String>()
        assertEquals(1, FileSearch.duplicates(listOf(volume), Progress(), after).size)
        assertEquals(1, FileSearch.waste(listOf(volume), after, 0, Progress())!!.copies)
    }

    @Test fun lastCopies() {
        for (n in listOf("a", "b", "c")) file("$n.bin", "x".repeat(100)).setLastModified(1_000_000_000_000)
        for (n in listOf("d", "e")) file("$n.bin", "y".repeat(50)).setLastModified(1_000_000_000_000)
        val groups = FileSearch.duplicates(listOf(volume), Progress())
        fun last(vararg names: String) = Duplicates.lastOnes(groups, names.map { File(volume, "$it.bin").path }.toSet()) { it.file.exists() }.map { it.name }
        // se di ogni gruppo resta una copia non c'è niente da dire
        assertEquals(emptyList<String>(), last("b", "c", "e"))
        assertEquals(emptyList<String>(), last("a", "c", "d"))
        assertEquals(emptyList<String>(), last())
        // la copia da tenere è quella che lascia «Scegli le copie»
        assertEquals(listOf("a.bin", "d.bin"), last("a", "b", "c", "d", "e"))
        assertEquals(listOf("d.bin"), last("a", "b", "d", "e"))
        // di un gruppo già in parte eliminato conta quello che c'è ancora
        File(volume, "a.bin").delete()
        assertEquals(listOf("b.bin"), last("b", "c"))
        assertEquals(listOf("b.bin"), last("a", "b", "c"))
        assertEquals(emptyList<String>(), last("b"))
        File(volume, "c.bin").delete()
        assertEquals(listOf("b.bin"), last("b"))
        assertEquals(emptyList<String>(), last("a", "c"))
    }

    @Test fun digestsAreTheKnownOnes() {
        val d = FileSearch.digests(file("abc", "abc"), Progress())
        assertEquals("900150983cd24fb0d6963f7d28e17f72", d.md5)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", d.sha256)
    }
}
