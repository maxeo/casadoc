package net.maxeo.casadoc.photo.similar

import net.maxeo.casadoc.files.FileEntry
import net.maxeo.casadoc.files.FileTree
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.FileTypes
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Il giro delle foto simili. [quick] dà un'impronta provvisoria dalla miniatura dentro il file, o null; [full] quella vera, o null se la
 * foto non si legge. Le provvisorie dicono solo quali leggere per prime: una miniatura può essere rimasta quella di prima di un ritaglio.
 */
class SimilarSearch(cache: File, private val threads: Int, private val quick: (File) -> PhotoPrint?, private val full: (File) -> PhotoPrint?) {
    private val cache = PrintCache(cache)

    /** Dà a [found] i gruppi man mano che sono sicuri, e alla fine li restituisce tutti. [Progress.step] lo ferma: quello che si è già letto resta. */
    fun run(roots: List<File>, progress: Progress, found: (SimilarPhotos) -> Unit): SimilarPhotos = synchronized(LOCK) {
        val photos = ArrayList<FileEntry>()
        // raggruppando si resta dov'era la barra: serve solo per sapere se fermarsi
        var last = { progress.step(0, 0, "") }
        fun step(done: Long, total: Long, name: String) {
            last = { progress.step(done, total, name) }
            last()
        }
        for (root in roots) FileTree.walk(root, hidden = false) { f, a ->
            step(0, 0, f.name)
            if (FileTypes.extensionOf(f.name) in EXTENSIONS && a.size() > 0) photos += FileEntry(f, false, a.size(), a.lastModifiedTime().toMillis())
        }
        val (saved, clean) = cache.read()
        val known = HashMap<String, Known>()
        for (e in photos) saved[e.path]?.takeIf { it.matches(e) }?.let { known[e.path] = it }
        // una scheda SD tolta non fa buttare le sue: si butta solo quello che manca da una memoria che c'è
        val kept = saved.values.filter { k -> k.path in known || roots.none { File(k.path).startsWith(it) } }
        val adding = try {
            if (!clean || kept.size < saved.size) cache.rewrite(kept)
            cache.append()
        } catch (e: IOException) {
            // disco pieno: si va avanti, solo che la prossima volta si rifà
            null
        }

        fun group(prints: Map<String, PhotoPrint?>) = SimilarPhotos.of(photos.mapNotNull { e -> prints[e.path]?.let { SimilarPhoto(e, it) } }) { last() }
        fun ready() = group(known.mapValues { it.value.print }).keeping { it.file.exists() }

        val missing = photos.filter { it.path !in known }.sortedByDescending { it.modified }
        val total = missing.size * (READ + 1L)
        try {
            if (missing.isNotEmpty()) {
                if (known.isNotEmpty()) found(ready())
                val drafts = HashMap<String, PhotoPrint?>(known.mapValues { it.value.print })
                each(missing, quick, { done, e -> step(done.toLong(), total, e.name) }) { e, p -> if (p != null) drafts[e.path] = p }
                val likely = group(drafts).let { it.entries(SimilarKind.SHOTS) + it.entries(SimilarKind.COPIES) }.map { it.path }.toSet()
                drafts.clear()
                var next = System.nanoTime() + EVERY
                var fresh = false
                each(missing.sortedByDescending { it.path in likely }, full, { done, e ->
                    step(missing.size + done * READ, total, e.name)
                    if (fresh && System.nanoTime() > next) {
                        val start = System.nanoTime()
                        found(ready())
                        fresh = false
                        // con tante foto raggruppare costa: al più un decimo del tempo
                        next = System.nanoTime().let { it + maxOf(EVERY, (it - start) * 10) }
                    }
                }) { e, p ->
                    val k = Known(e.path, e.size, e.modified, p)
                    known[e.path] = k
                    fresh = true
                    try {
                        adding?.add(k)
                    } catch (x: IOException) {
                        // come sopra
                    }
                }
            }
        } finally {
            try {
                adding?.close()
            } catch (e: IOException) {
                // come sopra
            }
        }
        ready()
    }

    /** Fa [work] su ogni foto con più thread; [step] e [done] si chiamano da qui, e se [step] lancia si smette. */
    private fun each(all: List<FileEntry>, work: (File) -> PhotoPrint?, step: (Int, FileEntry) -> Unit, done: (FileEntry, PhotoPrint?) -> Unit) {
        val results = ConcurrentLinkedQueue<Pair<FileEntry, PhotoPrint?>>()
        val next = AtomicInteger()
        val pool = Executors.newFixedThreadPool(threads)
        var count = 0
        fun drain() {
            while (true) {
                val (e, p) = results.poll() ?: break
                count++
                done(e, p)
            }
        }
        try {
            repeat(threads) {
                pool.execute {
                    while (!Thread.currentThread().isInterrupted) {
                        val e = all.getOrNull(next.getAndIncrement()) ?: break
                        results += e to work(e.file)
                    }
                }
            }
            pool.shutdown()
            while (true) {
                val finished = pool.awaitTermination(100, TimeUnit.MILLISECONDS)
                drain()
                step(count, all[minOf(count, all.size - 1)])
                if (finished) break
            }
        } finally {
            // chi sta leggendo una foto la finisce, e quella non si butta
            pool.shutdownNow()
            pool.awaitTermination(10, TimeUnit.SECONDS)
            drain()
        }
    }

    private companion object {
        /** Le foto che Android legge da solo. I raw no: col loro jpeg si tengono apposta. */
        val EXTENSIONS = setOf("jpg", "jpeg", "jpe", "jfif", "png", "webp", "heic", "heif", "hif", "avif", "bmp")

        /** Quanto pesa leggere una foto rispetto alla sua miniatura, per la barra. */
        const val READ = 10L
        const val EVERY = 2_000_000_000L

        // uscendo e rientrando subito il giro di prima sta ancora finendo l'ultima foto
        val LOCK = Any()
    }
}
