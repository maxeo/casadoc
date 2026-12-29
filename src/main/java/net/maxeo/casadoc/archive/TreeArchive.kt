package net.maxeo.casadoc.archive

import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.StorageException
import net.maxeo.casadoc.l10n.UiText
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.BitSet

/**
 * Tutto quello che non dipende da chi legge l'archivio: l'elenco è già in [tree], il contenuto lo danno [each] e [stream]. Con [beyond]
 * l'archivio ha altre voci oltre a quelle dell'elenco, che si possono ancora estrarre.
 */
internal abstract class TreeArchive(protected val tree: EntryTree, final override val truncated: Boolean, private val beyond: Boolean) : Archive {
    /** Passa a [use] i file [items], che sono nell'ordine dell'archivio, uno alla volta; un contenuto rovinato dà IOException. */
    protected abstract fun each(items: List<Item>, use: (Item, () -> InputStream) -> Unit)

    /** Passa a [use] tutte le voci dell'archivio, anche quelle che l'elenco non ha; falso se ci si è dovuti fermare prima della fine. */
    protected abstract fun stream(use: (Found, () -> InputStream) -> Unit): Boolean

    /** La misura di tutte le voci, anche fuori dall'elenco; 0 se per saperla bisognerebbe leggere l'archivio. */
    protected open fun wholeSize() = 0L

    final override fun list(path: String) = tree.list(path)

    final override fun files() = tree.files()

    final override fun read(entry: ArchiveEntry, limit: Int): ByteArray {
        var bytes: ByteArray? = null
        one(entry) { input ->
            val out = java.io.ByteArrayOutputStream(entry.size.coerceIn(0, limit.toLong()).toInt())
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (out.size() + n > limit) throw CasadocException(UiText(R.string.archive_entry_too_big, entry.name.take(60)))
                out.write(buffer, 0, n)
            }
            bytes = out.toByteArray()
        }
        return bytes!!
    }

    final override fun extract(entry: ArchiveEntry, target: File) = one(entry) { Extraction.write(it, target) }

    private fun one(entry: ArchiveEntry, use: (InputStream) -> Unit) {
        var found = false
        try {
            each(listOf(tree.file(entry.path) ?: throw IOException())) { _, open ->
                open().use(use)
                found = true
            }
            if (!found) throw IOException()
        } catch (e: StorageException) {
            throw e
        } catch (e: IOException) {
            throw CasadocException(UiText(R.string.archive_entry_damaged, entry.name.take(60)))
        }
    }

    final override fun extractAll(path: String, folder: File, progress: Progress): Boolean {
        if (path.isEmpty() && beyond) return runWhole(folder, progress)
        return run(tree.under(path), if (path.isEmpty()) 0 else path.count { it == '/' } + 1, folder, progress) && !truncated
    }

    final override fun extract(entries: List<ArchiveEntry>, folder: File, progress: Progress): Boolean =
        run(tree.of(entries), entries.firstOrNull()?.path?.count { it == '/' } ?: 0, folder, progress) && !(truncated && entries.any { it.folder })

    /** Falso se le cartelle sono troppe: escono i file di quelle che ci sono state, non un albero vuoto. */
    private fun run(items: List<Item>, skip: Int, folder: File, progress: Progress): Boolean {
        val files = items.filterIsInstance<FileItem>()
        val out = Extraction(folder, skip, files.sumOf { it.size }, progress)
        out.undoing {
            fun fits(f: Folder) = try {
                out.folder(f)
                true
            } catch (e: CasadocException) {
                if (!out.crowded) throw e
                false
            }
            for (f in items) if (f is Folder && !fits(f)) break
            val reached = BitSet()
            try {
                each(files) { item, open ->
                    reached.set(item.index)
                    if (fits(item.parent!!)) out.file(item, open)
                }
            } catch (e: StorageException) {
                throw e
            } catch (e: IOException) {
                // da qui in poi l'archivio non si legge: restano i file già usciti
            }
            out.lost(files.filter { !reached[it.index] })
        }
        out.finish()
        return !out.crowded
    }

    /** «Estrai tutto» di un archivio che nell'elenco non ci sta: si scorre voce per voce, e una difesa ferma senza buttare quello che è già uscito. */
    private fun runWhole(folder: File, progress: Progress): Boolean {
        val out = Extraction(folder, 0, wholeSize(), progress)
        var whole = false
        out.undoing {
            val top = Folder(null, "")
            try {
                whole = stream { found, open -> top.place(found).let { if (it is Folder) out.folder(it) else out.file(it, open) } }
            } catch (e: CasadocException) {
                if (!out.crowded) throw e
            }
        }
        out.finish()
        return whole
    }

    private inline fun Extraction.undoing(block: () -> Unit) = try {
        block()
    } catch (e: Throwable) {
        undo()
        throw e
    }

    companion object {
        /** Quante voci stanno nell'elenco: le stesse oltre le quali ZipIndex non apre più uno zip. */
        const val MAX_ENTRIES = 300_000
    }
}
