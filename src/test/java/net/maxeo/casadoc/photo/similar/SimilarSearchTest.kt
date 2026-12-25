package net.maxeo.casadoc.photo.similar

import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.photo.PcImages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicInteger

/** Il giro intero su file veri: cache, foto rovinate, annullamento. */
class SimilarSearchTest {
    @get:Rule val temporary = TemporaryFolder()
    private lateinit var root: File
    private lateinit var cache: File
    private val read = AtomicInteger()

    @Before fun photos() {
        root = temporary.newFolder("foto")
        cache = File(temporary.root, "cache/prints")
        for (i in 1..5) {
            val p = Scenes.place(i, w = 480, h = 360)
            save("$i.png", PcImages.write(p, "png"))
            save("chat/$i.jpg", PcImages.write(Scenes.resized(p, 420, 315), "jpg"))
        }
        save("rovinata.jpg", ByteArray(5000) { it.toByte() })
        save("testo.txt", ByteArray(10))
        save(".nascosta/1.jpg", File(root, "chat/1.jpg").readBytes())
    }

    private fun save(name: String, bytes: ByteArray) = File(root, name).also { it.parentFile!!.mkdirs() }.writeBytes(bytes)

    private fun reader(f: File): PhotoPrint? {
        read.incrementAndGet()
        return try {
            PcImages.read(f.readBytes())?.let { PhotoPrint.of(it, 0, f.extension == "png") }
        } catch (e: Exception) {
            null
        }
    }

    private fun run(progress: Progress = Progress(), roots: List<File> = listOf(root), quick: (File) -> PhotoPrint? = { null }, found: (SimilarPhotos) -> Unit = {}): SimilarPhotos {
        read.set(0)
        return SimilarSearch(cache, 3, quick, ::reader).run(roots, progress, found)
    }

    private fun SimilarPhotos.names() = groups(SimilarKind.COPIES).map { g -> g.photos.map { it.entry.file.relativeTo(root).invariantSeparatorsPath } }.toSet()

    @Test fun secondTimeReadsNothing() {
        val expected = (1..5).map { listOf("$it.png", "chat/$it.jpg") }.toSet()
        assertEquals(expected, run().names())
        assertEquals(11, read.get())
        assertEquals(expected, run().names())
        assertEquals("nemmeno quella rovinata", 0, read.get())
    }

    @Test fun onlyWhatChanged() {
        run()
        val before = cache.length()
        File(root, "2.png").delete()
        File(root, "chat/3.jpg").let {
            it.writeBytes(PcImages.write(Scenes.place(9, w = 480, h = 360), "jpg"))
            it.setLastModified(1_000_000_000_000)
        }
        assertEquals((listOf(1, 4, 5)).map { listOf("$it.png", "chat/$it.jpg") }.toSet(), run().names())
        assertEquals(1, read.get())
        assertTrue("quella eliminata non resta scritta", cache.length() < before)
        // di una memoria che ora non c'è si tiene tutto
        run(roots = listOf(temporary.newFolder("scheda")))
        run()
        assertEquals(0, read.get())
    }

    @Test fun stoppingKeepsWhatWasRead() {
        lateinit var progress: Progress
        progress = Progress { done, _, _ -> if (done > 11) progress.cancel() }
        try {
            run(progress)
            fail("doveva fermarsi")
        } catch (e: CancellationException) {
            // giusto
        }
        val first = read.get()
        assertEquals(5, run().names().size)
        assertEquals(11, first + read.get())
    }

    @Test fun damagedCacheIsRepaired() {
        run()
        cache.writeBytes(cache.readBytes().let { it.copyOf(it.size - 300) })
        assertEquals(5, run().names().size)
        assertEquals(1, read.get())
        run()
        assertEquals(0, read.get())
        cache.writeBytes(ByteArray(50))
        assertEquals(5, run().names().size)
    }

    @Test fun likelyOnesComeFirst() {
        // la miniatura dice che 4.png e la sua copia si assomigliano: si leggono prima di tutte
        val order = ArrayList<String>()
        SimilarSearch(cache, 1, { f -> if (f.name.startsWith("4")) reader(f) else null }, { f -> synchronized(order) { order += f.name }; reader(f) }).run(listOf(root), Progress()) { }
        assertEquals(setOf("4.png", "4.jpg"), order.take(2).toSet())
        // e una miniatura rimasta vecchia non basta a fare un gruppo
        cache.delete()
        val same = PhotoPrint.of(Scenes.place(1), 0, false)
        assertEquals(5, run(quick = { same }).names().size)
    }
}
