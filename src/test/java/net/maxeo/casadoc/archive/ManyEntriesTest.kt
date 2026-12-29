package net.maxeo.casadoc.archive

import net.maxeo.casadoc.cases.HardCases
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.StorageException
import net.maxeo.casadoc.l10n.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CancellationException
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

/** Gli archivi con tante voci: l'elenco leggero, e «Estrai tutto» quando ce ne sono più di quante se ne mostrano. */
class ManyEntriesTest {
    @get:Rule val temp = TemporaryFolder()

    /** Dentro ogni file c'è il numero della voce, «n0», «n1»…; le voci che cominciano per «link» sono collegamenti. */
    private fun zip(vararg names: String) = File(temp.root, "a.zip").also { file ->
        ZipOutputStream(file.outputStream().buffered()).use { out ->
            for ((i, name) in names.withIndex()) {
                val bytes = if (name.endsWith('/')) ByteArray(0) else "n$i".toByteArray()
                out.putNextEntry(ZipEntry(name).apply { method = ZipEntry.STORED; size = bytes.size.toLong(); crc = CRC32().apply { update(bytes) }.value })
                out.write(bytes)
            }
        }
        val b = file.readBytes()
        fun short(at: Int) = (b[at].toInt() and 255) or (b[at + 1].toInt() and 255 shl 8)
        for (at in 0 until b.size - 46) if (b[at] == 'P'.code.toByte() && b[at + 1] == 'K'.code.toByte() && b[at + 2] == 1.toByte() && b[at + 3] == 2.toByte()) {
            val name = String(b, at + 46, short(at + 28))
            // un collegamento, come lo scrive Unix
            if (name.startsWith("link")) {
                b[at + 5] = 3
                b[at + 41] = 0xa1.toByte()
            }
        }
        file.writeBytes(b)
    }

    /** Cambia dei byte nello zip già scritto: Java non farebbe due voci con lo stesso nome, né una rovinata. */
    private fun File.patch(from: String, to: String) = apply { writeBytes(String(readBytes(), Charsets.ISO_8859_1).replace(from, to).toByteArray(Charsets.ISO_8859_1)) }

    private fun open(file: File, max: Int) = ZipArchive.open(file.content(), max)!!

    private fun tree(folder: File) = folder.walkTopDown().filter { it != folder }.map { it.relativeTo(folder).invariantSeparatorsPath + if (it.isDirectory) "/" else "" }.sorted().toList()

    private fun shown(all: List<ArchiveEntry>) = all.map { listOf(it.path, it.folder, it.size, it.count, it.modified) }

    @Test fun sameTreeAsBefore() {
        val random = Random(7)
        val names = listOf("a", "A", "b", "B.txt", "b.txt", "è", "10", "9", "Z")
        repeat(300) {
            val found = List(random.nextInt(60)) { i ->
                Found(i * 2, List(random.nextInt(1, 5)) { names.random(random) }, random.nextInt(4) == 0, random.nextLong(1000), random.nextLong(1000))
            }
            val old = OldTree(found.map { OldItem(it.index, it.path, it.folder, it.size, it.modified) })
            val new = EntryTree().apply { found.forEach(::add) }.close()
            assertEquals(shown(old.files()), shown(new.files()))
            val folders = found.flatMap { f -> f.path.indices.map { f.path.take(it).joinToString("/") } }.distinct() + "manca"
            for (path in folders + "") {
                assertEquals(shown(old.list(path)), shown(new.list(path)))
                assertEquals(old.under(old.split(path)).map { it.index }, new.under(path).map { it.index })
                val some = old.list(path).filter { random.nextBoolean() }
                assertEquals(some.flatMap(old::of).distinct().map { it.index }.sorted(), new.of(some).map { it.index })
            }
            for (f in old.files()) assertEquals(old.file(f)!!.index, new.file(f.path)!!.index)
        }
    }

    private val many get() = HardCases.large.first { it.name == "zip-many.zip" }.file(temp.root)

    @Test fun sixtyThousandFiles() {
        val file = many
        Archives.open(file).use { a ->
            assertFalse(a.truncated)
            assertEquals(60_001, a.files().size)
            assertEquals(61, a.list("").size)
            assertEquals(listOf(1000, 100, 1), listOf(a.list("")[59], a.list("cartella0059")[9], a.list("cartella0059/sotto9")[99]).map { it.count })
            assertEquals("file 59999\n", String(a.read(a.files()[59_999], 100)))
        }
    }

    @Test(timeout = 600_000) fun sixtyThousandFilesExtracted() {
        // Windows ci mette minuti, a chiedere ogni volta quanto spazio c'è
        assumeTrue(File.separatorChar == '/')
        val out = File(temp.root, "dentro")
        Archives.open(many).use { assertTrue(it.extractAll("", out, Progress())) }
        assertEquals(60_001, out.walk().count { it.isFile })
        assertEquals("file 59999\n", File(out, "cartella0059/sotto9/file0059999.txt").readText())
        assertEquals("ultimo\n", File(out, "zafferano.txt").readText())
    }

    @Test fun everythingComesOutAndNothingLeavesTheFolder() {
        val out = temp.newFolder("dentro")
        val names = arrayOf("a/1.txt", "a/2.txt", "../su.txt", "x/../../../su2.txt", "/etc/radice.txt", "C:\\Windows\\unita.txt", "..\\..\\barre.txt", "link", "linked/finto", "..", "vuota/", "__MACOSX/x", "ultimo.txt")
        open(zip(*names), 2).use { a ->
            assertTrue(a.truncated)
            assertEquals(listOf("a/1.txt", "a/2.txt"), a.files().map { it.path })
            assertTrue(a.extractAll("", out, Progress()))
        }
        assertEquals(listOf("Windows/", "Windows/unita.txt", "a/", "a/1.txt", "a/2.txt", "barre.txt", "etc/", "etc/radice.txt", "su.txt", "ultimo.txt", "vuota/", "x/", "x/su2.txt"), tree(out))
        assertEquals("n6", File(out, "barre.txt").readText())
        assertEquals(listOf("a.zip", "dentro"), temp.root.list()!!.sorted())
    }

    /** Il nome ripulito non basta a ritrovare la voce giusta: qui ce n'è un'altra che si chiama proprio così. */
    @Test fun oddNamesAreNotMixedUp() {
        val file = zip("a//b.txt", "a/c.txt", "d\\e.txt", "a/b.txt/x", "d/e.txt")
        val out = File(temp.root, "x")
        open(file, 1).use { a ->
            a.extract(a.files().single(), out)
            assertEquals("n0", out.readText())
        }
        open(file, 100).use { a ->
            assertFalse(a.truncated)
            assertEquals(mapOf("a/b.txt" to "n0", "a/c.txt" to "n1", "a/b.txt/x" to "n3", "d/e.txt" to "n4"), a.files().associate { it.path to String(a.read(it, 100)) })
            assertTrue(a.extractAll("", File(temp.root, "tutto"), Progress()))
            assertEquals("n0", File(temp.root, "tutto/a/b.txt").readText())
        }
    }

    @Test fun existingFilesStay() {
        val out = temp.newFolder("dentro")
        File(out, "x.txt").writeText("mio")
        File(out, "dir").writeText("un file dove l'archivio ha una cartella")
        File(out, "cart").mkdir()
        File(out, "cart/tuo.txt").writeText("tuo")
        open(zip("1", "x.txt", "dir/y.txt", "cart", "cart/tuo.txt", "nodo", "nodo/z.txt"), 1).use { assertTrue(it.extractAll("", out, Progress())) }
        assertEquals(listOf("1", "cart (2)", "cart/", "cart/tuo (2).txt", "cart/tuo.txt", "dir", "dir (2)/", "dir (2)/y.txt", "nodo", "nodo (2)/", "nodo (2)/z.txt", "x (2).txt", "x.txt"), tree(out))
        assertEquals(listOf("mio", "tuo", "n1"), listOf("x.txt", "cart/tuo.txt", "x (2).txt").map { File(out, it).readText() })
    }

    @Test fun namesDifferingOnlyInCase() {
        val out = temp.newFolder("dentro")
        open(zip("1", "Nota.txt", "nota.txt", "NOTA.TXT", "a?.txt", "a*.txt"), 1).use { assertTrue(it.extractAll("", out, Progress())) }
        assertEquals(listOf("n0", "n1", "n2", "n3", "n4", "n5"), out.listFiles()!!.map { it.readText() }.sorted())
    }

    /** Come nell'elenco: di due voci con lo stesso nome vale l'ultima. Il file che c'era prima dell'estrazione non è una di loro. */
    @Test fun sameNameTwice() {
        val out = temp.newFolder("dentro")
        File(out, "c.txt").writeText("mio")
        open(zip("1", "a/b0.txt", "a//b0.txt", "c.txt", "./c.txt", "a/b1.txt").patch("a/b1.txt", "a/b0.txt"), 1).use { assertTrue(it.extractAll("", out, Progress())) }
        assertEquals(listOf("1", "a/", "a/b0.txt", "c (2).txt", "c.txt"), tree(out))
        assertEquals(listOf("mio", "n4", "n5"), listOf("c.txt", "c (2).txt", "a/b0.txt").map { File(out, it).readText() })
    }

    @Test fun cancelledOrOutOfSpaceLeavesNothing() {
        val out = temp.newFolder("dentro")
        File(out, "mio.txt").writeText("mio")
        File(out, "a").mkdir()
        val file = zip("a/1.txt", "a/1.txt/2.txt", "mio.txt", "b/c/3.txt", "4.txt", "5.txt")
        for (halfway in listOf(false, true)) {
            lateinit var progress: Progress
            // anche a metà di un file: il passo dopo che i suoi byte sono scritti
            var steps = 0
            progress = Progress { _, _, name -> if (name == "4.txt" && (!halfway || ++steps == 2)) progress.cancel() }
            open(file, 1).use { a -> assertThrows(CancellationException::class.java) { a.extractAll("", out, progress) } }
            assertEquals(listOf("a/", "mio.txt"), tree(out))
            steps = 0
            progress = Progress { _, _, name -> if (name == "4.txt" && (!halfway || ++steps == 2)) throw StorageException(UiText.plain("pieno")) }
            open(file, 1).use { a -> assertThrows(StorageException::class.java) { a.extractAll("", out, progress) } }
            assertEquals(listOf("a/", "mio.txt"), tree(out))
        }
        // quello che manca si sa già dalle misure: non si scrive niente
        val full = object : File(File(temp.root, "piena").path) { override fun getUsableSpace() = 0L }
        open(file, 1).use { a -> assertThrows(StorageException::class.java) { a.extractAll("", full, Progress()) } }
        assertEquals(emptyList<String>(), tree(full))
        assertEquals("mio", File(out, "mio.txt").readText())
    }

    @Test fun damagedFileBeyondTheListIsSkipped() {
        val file = zip("primo.txt", "secondo.txt", "terzo.txt")
        file.patch("n1", "n9")
        val out = temp.newFolder("dentro")
        val shown = if (file.content().file == null) listOf("primo.txt", "terzo.txt") else null
        open(file, 1).use { a ->
            // il CRC lo controlla solo chi legge un contenuto senza file
            if (shown != null) assertEquals(listOf("secondo.txt"), assertThrows(DamagedException::class.java) { a.extractAll("", out, Progress()) }.names) else a.extractAll("", out, Progress())
        }
        assertEquals(shown ?: listOf("primo.txt", "secondo.txt", "terzo.txt"), tree(out))
    }

    /** La difesa sul numero di cartelle ferma l'estrazione, ma quello che è già uscito resta e si dice che non è tutto. */
    @Test(timeout = 600_000) fun tooManyFoldersStop() {
        val out = File(temp.root, "dentro")
        open(zip("primo.txt", *Array(50_100) { "c$it/" }, "ultimo.txt"), 10).use { assertFalse(it.extractAll("", out, Progress())) }
        assertEquals(50_001, out.list()!!.size)
        assertTrue(File(out, "primo.txt").exists())
        assertFalse(File(out, "ultimo.txt").exists())
    }

    /** Anche quando l'elenco è intero: escono i file di tutte le cartelle che ci sono state, non un albero vuoto. */
    @Test(timeout = 600_000) fun tooManyFoldersInTheListStillGiveTheirFiles() {
        val out = File(temp.root, "dentro")
        // le ultime cartelle sono solo nominate dai file: si fanno quando tocca a loro
        val names = Array(49_990) { "c$it/" } + Array(50) { "f$it/x.txt" } + arrayOf("c7/x.txt", "ultimo.txt")
        Archives.open(zip(*names)).use { a ->
            assertFalse(a.truncated)
            assertFalse(a.extractAll("", out, Progress()))
        }
        assertEquals(50_001, out.list()!!.size)
        assertEquals(12, out.walk().count { it.isFile })
        assertEquals("n50040", File(out, "c7/x.txt").readText())
        assertTrue(File(out, "f9/x.txt").exists() && File(out, "ultimo.txt").exists())
        assertFalse(File(out, "f10").exists())
    }

    @Test(timeout = 600_000) fun tooManyChosenFoldersStillGiveTheirFiles() {
        val out = temp.newFolder("dentro")
        File(out, "mio.txt").writeText("mio")
        Archives.open(zip(*Array(50_010) { "p/c$it/" }, "p/c7/x.txt", "p/c50009/x.txt", "p/ultimo.txt")).use { a ->
            lateinit var progress: Progress
            progress = Progress { _, _, name -> if (name == "ultimo.txt") progress.cancel() }
            assertThrows(CancellationException::class.java) { a.extract(a.list("p"), out, progress) }
            assertEquals(listOf("mio.txt"), tree(out))
            assertFalse(a.extract(a.list("p"), out, Progress()))
        }
        assertEquals(50_002, out.list()!!.size)
        assertTrue(File(out, "c7/x.txt").exists() && File(out, "ultimo.txt").exists())
        assertFalse(File(out, "c50009").exists())
    }

    /** Di una cartella l'elenco tagliato può non avere tutti i file; un file scelto invece c'è o non c'è. */
    @Test fun chosenFoldersOfATruncatedListMayMissFiles() {
        val file = zip("a/1.txt", "b.txt", "a/2.txt")
        for ((max, whole) in listOf(2 to false, 3 to true)) open(file, max).use { a ->
            val (folder, single) = a.list("")
            assertEquals(!whole, a.truncated)
            assertEquals(whole, a.extract(listOf(folder), File(temp.root, "cartella$max"), Progress()))
            assertEquals(whole, a.extract(listOf(folder, single), File(temp.root, "insieme$max"), Progress()))
            assertTrue(a.extract(listOf(single), File(temp.root, "file$max"), Progress()))
            assertTrue(a.extract(a.list("a").take(1), File(temp.root, "dentro$max"), Progress()))
        }
    }

    @Test fun packedNamesAreASet() {
        val random = Random(3)
        val names = PackedNames()
        val expected = HashSet<String>()
        repeat(20_000) {
            val name = "è${random.nextInt(3000)}" + "x".repeat(random.nextInt(3))
            if (random.nextInt(3) == 0) {
                names -= name
                expected -= name
            } else {
                names += name
                expected += name
            }
            val other = "è${random.nextInt(3000)}"
            assertEquals(other in expected, other in names)
        }
        val found = ArrayList<String>().also { names.forEach(it::add) }
        assertEquals(expected.sorted(), found.sorted())
    }

    @Test fun cleanedNames() {
        val names = listOf("a/b", "C:\\x", "c:", ":a", "1:a", "è:b", "a:b:c", "x\u0000y/\u0007", "a/C:/b", "\t", "./a/.", "a\u0085b", " /b")
        assertEquals(listOf(listOf("a", "b"), listOf("x"), null, listOf(":a"), listOf("1:a"), listOf("è:b"), listOf("b:c"), listOf("xy"), listOf("a", "C:", "b"), null, listOf("a"), listOf("ab"), listOf("b")), names.map(Names::split))
        assertEquals(listOf(true, true, true, false, false), listOf("abc".toByteArray(), "è😀".toByteArray(), ByteArray(0), byteArrayOf(97, -118), byteArrayOf(-61)).map(Names::isUtf8))
    }

    @Test fun tooManyFoldersInTheListAreNotKept() {
        val tree = EntryTree()
        var i = 0
        while (!tree.full) tree.add(Found(i, List(100) { d -> "$i-$d" }, false, 1, 0)).also { i++ }
        assertTrue(i in 3000..3100)
        assertEquals(i, tree.close().files().size)
    }
}

/** L'elenco com'era fino alla 0.4.13, che teneva ogni percorso per intero: quello nuovo deve dare le stesse cose. */
private class OldItem(val index: Int, val path: List<String>, val folder: Boolean, val size: Long, val modified: Long) {
    fun entry() = ArchiveEntry(path.joinToString("/"), folder, size, if (folder) 0 else 1, modified)
}

private class OldTree(all: List<OldItem>) {
    val items: List<OldItem> = all.associateBy { it.folder to it.path }.values.sortedBy { it.index }
    private val files = items.filter { !it.folder }.associateBy { it.path.joinToString("/") }

    fun list(path: String): List<ArchiveEntry> {
        val parts = split(path)
        return under(parts).filter { it.path.size > parts.size }.groupBy { it.path[parts.size] to (it.folder || it.path.size > parts.size + 1) }.map { (key, inside) ->
            val inner = inside.filter { !it.folder }
            val own = inside.firstOrNull { it.path.size == parts.size + 1 }
            ArchiveEntry((parts + key.first).joinToString("/"), key.second, inner.sumOf { it.size }, inner.size, own?.modified ?: 0)
        }.sortedWith(compareBy<ArchiveEntry> { !it.folder }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    fun files() = files.values.map { it.entry() }

    fun file(e: ArchiveEntry): OldItem? = files[e.path]

    fun under(parts: List<String>) = if (parts.isEmpty()) items else items.filter { it.path.size >= parts.size && it.path.subList(0, parts.size) == parts }

    fun of(e: ArchiveEntry) = if (e.folder) under(split(e.path)).filter { it.folder || it.path.size > split(e.path).size } else listOfNotNull(file(e))

    fun split(path: String) = if (path.isEmpty()) emptyList() else path.split('/')
}
