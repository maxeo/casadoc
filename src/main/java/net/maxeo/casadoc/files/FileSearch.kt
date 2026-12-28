package net.maxeo.casadoc.files

import net.maxeo.casadoc.library.Search
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.PriorityQueue

/** File uguali fra loro, byte per byte. */
class Duplicates(val sha256: String, val files: List<FileEntry>) {
    /** Quanto si libera tenendone uno solo. */
    val waste: Long get() = files.first().size * (files.size - 1)

    companion object {
        /**
         * Di ogni gruppo di cui, tolti [paths], non resterebbe niente, la copia da tenere: la prima, come in «Scegli le copie». Conta solo
         * quello che c'è ancora ([there]): di un gruppo già in parte eliminato può bastare togliere l'ultimo file.
         */
        fun lastOnes(groups: List<Duplicates>, paths: Set<String>, there: (FileEntry) -> Boolean): List<FileEntry> = groups.mapNotNull { g ->
            val (chosen, others) = g.files.partition { it.path in paths }
            if (chosen.isEmpty() || others.any(there)) null else chosen.firstOrNull(there)
        }
    }
}

/** Quante copie di troppo ci sono, e quanto si libera eliminandole. */
class Waste(val copies: Int, val size: Long)

class Digests(val md5: String, val sha256: String)

/** Ricerche su una cartella e tutto quello che sta sotto; [Progress.step] le ferma. */
object FileSearch {
    /** Dà a [found], man mano, quello che ha nel nome tutte le parole di [query]; le cartelle solo senza [category]. */
    fun find(root: File, query: String, category: Category?, hidden: Boolean, progress: Progress, found: (FileEntry) -> Unit) {
        var seen = 0L
        FileTree.walk(root, hidden, folders = category == null) { f, a ->
            progress.step(++seen, 0, f.name)
            if ((category == null || Category.of(f.name) == category) && Search.matches(f.name, query))
                found(FileEntry(f, a.isDirectory, if (a.isDirectory) 0 else a.size(), a.lastModifiedTime().toMillis()))
        }
    }

    /** Lo stesso in tutte le [roots], ma dà al più [limit] file, fra quelli che vanno bene a [wanted]; vero se ce ne sono altri. */
    fun find(roots: List<File>, query: String, category: Category?, hidden: Boolean, limit: Int, progress: Progress, wanted: (FileEntry) -> Boolean, found: (FileEntry) -> Unit): Boolean {
        var count = 0
        try {
            for (root in roots) find(root, query, category, hidden, progress) {
                if (wanted(it)) {
                    // solo trovandone uno in più si sa che ce ne sono altri
                    if (count == limit) throw Enough()
                    count++
                    found(it)
                }
            }
        } catch (e: Enough) {
            return true
        }
        return false
    }

    private class Enough : RuntimeException()

    /** I [count] file più grandi, dal più grande. */
    fun largest(roots: List<File>, count: Int, progress: Progress): List<FileEntry> {
        val best = PriorityQueue<FileEntry>(compareBy { it.size })
        var seen = 0L
        for (root in roots) FileTree.walk(root, hidden = true) { f, a ->
            progress.step(++seen, 0, f.name)
            if (best.size < count || a.size() > best.peek()!!.size) {
                best += FileEntry(f, false, a.size(), a.lastModifiedTime().toMillis())
                if (best.size > count) best.poll()
            }
        }
        return best.sortedByDescending { it.size }
    }

    /** I file uguali, prima quelli che sprecano di più; in ogni gruppo dal più vecchio (a pari data il nome più corto, senza « (2)»), che di solito è l'originale. */
    fun duplicates(roots: List<File>, progress: Progress, read: MutableMap<String, String>? = null): List<Duplicates> = compared(sameSize(roots, progress), progress) { e, sha -> read?.put(keyOf(e), sha) }

    /**
     * Quanto si libera senza le copie, per dirlo prima che si cerchino: un file già letto non si rilegge ([read], che si riempie). Null se da
     * leggere c'è più di [limit]: ci vorrebbe troppo.
     */
    fun waste(roots: List<File>, read: MutableMap<String, String>, limit: Long, progress: Progress): Waste? {
        val candidates = sameSize(roots, progress)
        if (candidates.sumOf { g -> g.filter { keyOf(it) !in read }.sumOf { it.size } } > limit) return null
        val groups = compared(candidates, progress, { read[keyOf(it)] }) { e, sha -> read[keyOf(e)] = sha }
        return Waste(groups.sumOf { it.files.size - 1 }, groups.sumOf { it.waste })
    }

    // un file cambiato si rilegge
    private fun keyOf(e: FileEntry) = "${e.path}|${e.size}|${e.modified}"

    // solo quelli che pesano uguale possono essere uguali
    private fun sameSize(roots: List<File>, progress: Progress): List<List<FileEntry>> {
        val bySize = HashMap<Long, MutableList<FileEntry>>()
        for (root in roots) FileTree.walk(root, hidden = false) { f, a ->
            progress.step(0, 0, f.name)
            if (a.size() > 0) bySize.getOrPut(a.size()) { ArrayList(1) } += FileEntry(f, false, a.size(), a.lastModifiedTime().toMillis())
        }
        return bySize.values.filter { it.size > 1 }
    }

    private fun compared(candidates: List<List<FileEntry>>, progress: Progress, known: (FileEntry) -> String? = { null }, found: (FileEntry, String) -> Unit): List<Duplicates> {
        val total = candidates.sumOf { g -> g.sumOf { it.size } }
        var done = 0L
        return candidates.flatMap { group ->
            group.groupBy { e ->
                known(e)?.also { done += e.size } ?: try {
                    digest(e.file, listOf("SHA-256")) { n ->
                        done += n
                        progress.step(done, total, e.name)
                    }[0].also { found(e, it) }
                } catch (x: IOException) {
                    // non si legge: non è uguale a nessuno
                    "? ${e.path}"
                }
            }.filter { it.value.size > 1 }.map { (sha, files) -> Duplicates(sha, files.sortedWith(compareBy<FileEntry> { it.modified }.thenBy { it.name.length }.thenBy { it.path })) }
        }.sortedByDescending { it.waste }
    }

    fun digests(file: File, progress: Progress): Digests {
        val total = file.length()
        var done = 0L
        val (md5, sha) = digest(file, listOf("MD5", "SHA-256")) { n ->
            done += n
            progress.step(done, total, file.name)
        }
        return Digests(md5, sha)
    }

    private fun digest(file: File, algorithms: List<String>, step: (Int) -> Unit): List<String> {
        val digests = algorithms.map(MessageDigest::getInstance)
        file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                for (d in digests) d.update(buffer, 0, n)
                step(n)
            }
        }
        return digests.map { d -> d.digest().joinToString("") { "%02x".format(it) } }
    }
}
