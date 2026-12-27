package net.maxeo.casadoc.cloud

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Quello che ogni [RemoteStore] deve saper fare, provato contro un server. Per un servizio nuovo basta estenderla e dire come ci si collega
 * con [connect]; senza server le prove si saltano. Tutto succede in una cartella nuova, tolta alla fine.
 */
abstract class RemoteStoreContract {
    /** Il posto da provare, o null se il server non c'è. Due chiamate danno due collegamenti separati allo stesso posto. */
    protected abstract fun connect(): RemoteStore?

    /** Lo stesso posto con una credenziale sbagliata, null se non si può provare. */
    protected open fun wrongCredentials(): RemoteStore? = null

    /** Un indirizzo dove non risponde nessuno. */
    protected open fun unreachable(): RemoteStore? = null

    /** Un posto con meno di [OVERFLOW] byte liberi. */
    protected open fun almostFull(): RemoteStore? = null

    /** Quanti file mettere nell'elenco lungo: più di una pagina del servizio. */
    protected open val many = 1050

    /** Quanti byte ha il file grande: più di quelli che il servizio manda in un colpo solo. */
    protected open val large = 105L * 1024 * 1024

    /** Quanto aspettare fra due scritture dello stesso file perché il servizio dia due versioni diverse, in millisecondi. */
    protected open val tick = 0L

    /** I nomi da provare; chi non ammette alcuni caratteri li toglie. */
    protected open val names = listOf(
        "due parole.txt", "perché così è più.txt", "a+b=c & d.txt", "100% vero %20.txt", "nota #1.txt", "it's [x] {y} (z).txt", "日本語 😀.txt",
        "chi? \"io\" *.txt", "a;b,c@d\$e!f~g.txt", "due  spazi.txt", ".nascosto", "è".repeat(100) + ".txt",
    )

    protected lateinit var store: RemoteStore
    protected lateinit var folder: RemoteEntry

    @Before fun start() {
        val s = connect()
        assumeTrue("server non acceso", s != null)
        store = s!!
        folder = store.createFolder(store.root, "prova-${UUID.randomUUID()}")
    }

    @After fun clean() {
        if (!::store.isInitialized) return
        Thread.interrupted()
        store.use { if (::folder.isInitialized) it.delete(folder) }
    }

    protected fun write(name: String, text: String, replacing: RemoteEntry? = null, into: RemoteEntry = folder, by: RemoteStore = store) =
        text.toByteArray().let { by.write(into.id, name, it.size.toLong(), it.inputStream(), replacing) }

    protected fun text(e: RemoteEntry, from: Long = 0) = store.read(e.id, from).use { String(it.readBytes()) }

    protected fun list(id: String = folder.id): List<RemoteEntry> {
        val all = ArrayList<RemoteEntry>()
        var next: String? = null
        do {
            val page = store.list(id, next)
            all += page.entries
            next = page.next
        } while (next != null)
        return all
    }

    protected fun problem(block: () -> Unit): RemoteProblem? = try {
        block()
        null
    } catch (e: RemoteException) {
        e.problem
    }

    @Test fun checksAndReadsTheRoot() {
        store.check()
        assertTrue(list(store.root).any { it.name == folder.name && it.folder })
        assertTrue(store.entry(store.root).folder)
    }

    @Test fun writesReadsAndDescribes() {
        val before = System.currentTimeMillis()
        val e = write("a.txt", "ciao a tutti")
        assertEquals("a.txt", e.name)
        assertFalse(e.folder)
        assertEquals(12L, e.size)
        assertEquals("ciao a tutti", text(e))
        val listed = list().single()
        // chi scrive, chi elenca e chi chiede devono dire la stessa cosa: se no un file intatto sembrerebbe cambiato
        for (same in listOf(listed, store.entry(e.id))) assertEquals(listOf(e.id, e.name, e.size, e.version), listOf(same.id, same.name, same.size, same.version))
        listed.modified?.let { assertTrue("$it", it in before - 120_000..before + 120_000) }
    }

    @Test fun readsFromTheMiddle() {
        assumeTrue(RemoteFeature.RANGE in store.features)
        val e = write("a.txt", "0123456789")
        assertEquals("456789", text(e, 4))
        assertEquals("", text(e, 10))
    }

    @Test fun emptyFile() {
        val e = write("vuoto", "")
        assertEquals(0L, e.size)
        assertEquals("", text(e))
        assertEquals(0L, list().single().size)
        // e uno pieno può diventare vuoto
        assertEquals(0L, write("vuoto", "", write("vuoto", "pieno", e)).size)
        assertEquals("", text(list().single()))
    }

    @Test fun largeFile() {
        val sum = MessageDigest.getInstance("SHA-256")
        val e = store.write(folder.id, "grande.bin", large, Noise(large, sum))
        assertEquals(large, e.size)
        assertArrayEquals(sum.digest(), store.read(e.id).use { digest(it) })
        if (RemoteFeature.RANGE in store.features) assertArrayEquals(Noise(large).use { it.skip(large - 1000); it.readBytes() }, store.read(e.id, large - 1000).use { it.readBytes() })
        // si può smettere di leggere a metà senza scaricare il resto
        val start = System.nanoTime()
        store.read(e.id).use { it.read(ByteArray(10)) }
        assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start) < 20)
        // e si sostituisce
        val again = store.write(folder.id, "grande.bin", large, Noise(large), e)
        assertEquals(listOf(large), list().map { it.size })
        assertEquals(large, again.size)
    }

    @Test fun difficultNames() {
        val inside = store.createFolder(folder.id, "cartella con + e è %41 #")
        for (n in names) {
            val e = write(n, n, into = inside)
            assertEquals(n, e.name)
            assertEquals(n, text(store.entry(e.id)))
        }
        assertEquals(names.toSet(), list(inside.id).map { it.name }.toSet())
        // rinominati, spostati e cancellati uno per uno: un nome non deve toccare gli altri
        for ((i, n) in names.withIndex()) {
            val e = store.rename(list(inside.id).single { it.name == n }, "$i-$n".take(100))
            assertEquals("$i-$n".take(100), e.name)
            if (RemoteFeature.MOVE in store.features) store.delete(store.move(e, folder.id).also { assertEquals(n, text(it)) }) else store.delete(e)
            assertEquals(names.size - i - 1, list(inside.id).size)
        }
        assertEquals(listOf(inside.name), list().map { it.name })
    }

    @Test fun namesCannotEscape() {
        write("a.txt", "a")
        for (n in listOf("", ".", "..", "../fuori", "a/b", "/a", "a\u0000b")) {
            assertNotNull(n, problem { write(n, "x") })
            assertNotNull(n, problem { store.createFolder(folder.id, n) })
            assertNotNull(n, problem { store.rename(list().single(), n) })
        }
        assertEquals(listOf("a.txt"), list().map { it.name })
    }

    @Test fun longList() {
        val pool = Executors.newFixedThreadPool(8)
        try {
            pool.invokeAll((1..many).map { n -> Callable { write("f$n", "$n") } }).forEach { it.get() }
        } finally {
            pool.shutdown()
        }
        val all = list()
        assertEquals(many, all.size)
        assertEquals((1..many).map { "f$it" }.toSet(), all.map { it.name }.toSet())
        // una cartella lunga va anche spostata e tolta tutta
        val renamed = store.rename(folder, folder.name + "-bis")
        assertEquals(RemoteProblem.NOT_FOUND, problem { store.entry(folder.id) }.takeIf { renamed.id != folder.id } ?: RemoteProblem.NOT_FOUND)
        folder = renamed
        assertEquals(many, list().size)
    }

    @Test fun neverOverwritesUnasked() {
        val e = write("a.txt", "prima")
        assertEquals(RemoteProblem.EXISTS, problem { write("a.txt", "seconda") })
        assertEquals(RemoteProblem.EXISTS, problem { store.createFolder(folder.id, "a.txt") })
        assertEquals("prima", text(e))
        val d = store.createFolder(folder.id, "d")
        assertEquals(RemoteProblem.EXISTS, problem { store.createFolder(folder.id, "d") })
        assertEquals(RemoteProblem.EXISTS, problem { write("d", "x") })
        val other = write("b.txt", "altra")
        assertEquals(RemoteProblem.EXISTS, problem { store.rename(other, "a.txt") })
        if (RemoteFeature.MOVE in store.features) {
            write("a.txt", "dentro", into = d)
            assertEquals(RemoteProblem.EXISTS, problem { store.move(e, d.id) })
        }
        assertEquals("prima", text(e))
        assertEquals("altra", text(other))
        assertEquals(3, list().size)
    }

    @Test fun replacesOnlyWhatWasSeen() {
        val first = write("a.txt", "prima")
        Thread.sleep(tick)
        val second = write("a.txt", "seconda", first)
        assertEquals("seconda", text(second))
        assertNotEquals(first.version ?: "", second.version)
        // un altro collegamento lo ha cambiato: la versione vista è vecchia
        assertEquals(RemoteProblem.CONFLICT, problem { write("a.txt", "terza", first) })
        assertEquals("seconda", text(list().single()))
        Thread.sleep(tick)
        connect()!!.use { other -> write("a.txt", "di un altro", second, by = other) }
        assertEquals(RemoteProblem.CONFLICT, problem { write("a.txt", "terza", second) })
        assertEquals("di un altro", text(list().single()))
        // tolto nel frattempo: anche questo è un cambiamento
        val last = list().single()
        store.delete(last)
        assertTrue(problem { write("a.txt", "terza", last) } in setOf(RemoteProblem.CONFLICT, RemoteProblem.NOT_FOUND))
        assertEquals(0, list().size)
    }

    @Test fun brokenUploadChangesNothing() {
        val e = write("a.txt", "intero")
        for (size in listOf(3_000_000L, 40_000_000L)) {
            // la fonte si rompe a metà, o finisce prima di quello che ha detto
            assertNotNull(problem { store.write(folder.id, "a.txt", size, Noise(size, failAt = size / 2), e) })
            assertNotNull(problem { store.write(folder.id, "a.txt", size, Noise(size / 2), e) })
            assertNotNull(problem { store.write(folder.id, "nuovo.bin", size, Noise(size, failAt = size / 2)) })
        }
        assertEquals(listOf("a.txt" to "intero"), list().map { it.name to text(it).take(50) })
        assertEquals(e.version, list().single().version)
    }

    @Test fun interruptedUploadStopsSoon() {
        val e = write("a.txt", "intero")
        var result: Throwable? = null
        var interrupted = false
        val started = java.util.concurrent.CountDownLatch(1)
        val t = Thread {
            try {
                // una fonte lenta: senza interruzione durerebbe minuti
                store.write(folder.id, "a.txt", 50_000_000, object : InputStream() {
                    private var sent = 0
                    override fun read() = 1
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        if (sent > 500_000) started.countDown()
                        try { Thread.sleep(20) } catch (x: InterruptedException) { Thread.currentThread().interrupt() }
                        return minOf(len, 8192).also { sent += it }
                    }
                }, e)
            } catch (x: Throwable) {
                result = x
                interrupted = Thread.currentThread().isInterrupted
            }
        }
        t.start()
        assertTrue(started.await(60, TimeUnit.SECONDS))
        t.interrupt()
        t.join(15_000)
        assertFalse("ancora in corso", t.isAlive)
        assertTrue("$result", result is RemoteException)
        assertTrue("l'interruzione deve restare segnata", interrupted)
        assertEquals("intero", text(list().single { it.name == "a.txt" }))
        assertEquals(1, list().size)
    }

    @Test fun foldersMoveWithWhatTheyHold() {
        val a = store.createFolder(folder.id, "a")
        assertTrue(a.folder)
        assertEquals(emptyList<RemoteEntry>(), list(a.id))
        val deep = store.createFolder(store.createFolder(a.id, "b").id, "c")
        write("f.txt", "in fondo", into = deep)
        val renamed = store.rename(a, "nuova")
        assertEquals(listOf("nuova"), list().map { it.name })
        var at = renamed
        if (RemoteFeature.MOVE in store.features) {
            val box = store.createFolder(folder.id, "scatola")
            at = store.move(renamed, box.id)
            assertEquals(listOf("scatola"), list().map { it.name })
            assertEquals(listOf("nuova"), list(box.id).map { it.name })
            assertNotNull("dentro se stessa", problem { store.move(box, at.id) })
            assertEquals(listOf("scatola"), list().map { it.name })
        }
        val b = list(at.id).single()
        val c = list(b.id).single()
        assertEquals("in fondo", text(list(c.id).single()))
        store.delete(at)
        assertFalse(list().any { it.name == "nuova" })
    }

    @Test fun saysWhatIsMissing() {
        val e = write("a.txt", "a")
        val d = store.createFolder(folder.id, "d")
        store.delete(e)
        store.delete(d)
        assertEquals(RemoteProblem.NOT_FOUND, problem { store.entry(e.id) })
        assertEquals(RemoteProblem.NOT_FOUND, problem { store.read(e.id).use { it.read() } })
        assertEquals(RemoteProblem.NOT_FOUND, problem { store.list(d.id) })
        assertEquals(RemoteProblem.NOT_FOUND, problem { store.rename(e, "b.txt") })
    }

    @Test fun twoThreadsAtOnce() {
        val pool = Executors.newFixedThreadPool(2)
        try {
            pool.invokeAll((1..2).map { n ->
                Callable {
                    val size = 3_000_000L + n
                    repeat(4) { k ->
                        val sum = MessageDigest.getInstance("SHA-256")
                        val e = store.write(folder.id, "t$n-$k", size, Noise(size, sum, seed = n * 10 + k))
                        assertArrayEquals(sum.digest(), store.read(e.id).use { digest(it) })
                        list()
                    }
                }
            }).forEach { it.get() }
        } finally {
            pool.shutdown()
        }
        assertEquals(8, list().size)
    }

    @Test fun space() {
        val s = store.space()
        // chi sa dirlo può non saperlo di questo server
        if (RemoteFeature.SPACE !in store.features) assertNull(s)
        if (s != null) assertTrue("${s.used} ${s.total}", s.used >= 0 && (s.total == null || s.total!! >= s.used))
    }

    @Test fun wrongCredentialsAreSaid() {
        val s = wrongCredentials()
        assumeTrue(s != null)
        s!!.use { assertEquals(RemoteProblem.AUTH, problem { it.check() }) }
    }

    @Test fun offlineIsSaidSoon() {
        val s = unreachable()
        assumeTrue(s != null)
        val start = System.nanoTime()
        s!!.use { assertEquals(RemoteProblem.OFFLINE, problem { it.check() }) }
        assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start) < 60)
    }

    @Test fun fullDiskIsSaidAndLeavesNothing() {
        val s = almostFull()
        assumeTrue(s != null)
        s!!.use {
            val name = "pieno-${UUID.randomUUID()}"
            assertEquals(RemoteProblem.FULL, problem { it.write(it.root, name, OVERFLOW, Noise(OVERFLOW)) })
            assertNull(it.list(it.root).entries.firstOrNull { e -> e.name == name || e.size == OVERFLOW }?.name)
        }
    }

    protected companion object {
        const val OVERFLOW = 30L * 1024 * 1024

        fun digest(s: InputStream): ByteArray {
            val sum = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(65536)
            while (true) sum.update(buffer, 0, s.read(buffer).also { if (it < 0) return sum.digest() })
        }
    }

    /** [size] byte che non si ripetono, senza tenerli in memoria; a [failAt] si rompe come una rete caduta. */
    protected class Noise(private val size: Long, private val sum: MessageDigest? = null, private val failAt: Long = -1, private val seed: Int = 0) : InputStream() {
        private var at = 0L

        override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 255 }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (at >= size) return -1
            if (failAt in 0..at) throw IOException("fonte interrotta")
            val n = minOf(len.toLong(), (if (failAt >= 0) failAt else size) - at).toInt()
            for (i in 0 until n) b[off + i] = (at + i).let { (it * 31 + (it shr 8) * 17 + (it shr 16) * 7 + seed).toByte() }
            at += n
            sum?.update(b, off, n)
            return n
        }

        override fun skip(n: Long) = minOf(n, size - at).also { at += it }
    }
}
