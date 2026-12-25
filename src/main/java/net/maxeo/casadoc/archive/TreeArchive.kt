package net.maxeo.casadoc.archive

import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.StorageException
import net.maxeo.casadoc.l10n.UiText
import java.io.File
import java.io.IOException
import java.io.InputStream

/** Tutto quello che non dipende da chi legge l'archivio: l'elenco è già in [tree], il contenuto lo dà [each]. */
internal abstract class TreeArchive(protected val tree: EntryTree, final override val truncated: Boolean) : Archive {
    /** Passa a [use] le voci [items] che sono file, una alla volta e nell'ordine dell'archivio; un contenuto rovinato dà IOException. */
    protected abstract fun each(items: List<Item>, use: (Item, () -> InputStream) -> Unit)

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
            each(listOf(tree.file(entry) ?: throw IOException())) { _, open ->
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

    final override fun extractAll(path: String, folder: File, progress: Progress) = tree.split(path).let { run(tree.under(it), it.size, folder, progress) }

    final override fun extract(entries: List<ArchiveEntry>, folder: File, progress: Progress) =
        run(entries.flatMap(tree::of).distinct().sortedBy { it.index }, entries.firstOrNull()?.let { tree.split(it.path).size - 1 } ?: 0, folder, progress)

    private fun run(items: List<Item>, skip: Int, folder: File, progress: Progress) {
        val (folders, files) = items.partition { it.folder }
        val out = Extraction(folder, skip, files.sumOf { it.size }, progress)
        try {
            folders.forEach { out.folder(it.path) }
            val left = files.associateByTo(LinkedHashMap()) { it.index }
            try {
                each(files) { item, open ->
                    left.remove(item.index)
                    out.file(item, open)
                }
            } catch (e: StorageException) {
                throw e
            } catch (e: IOException) {
                // da qui in poi l'archivio non si legge: restano i file già usciti
            }
            out.lost(left.values.toList())
        } catch (e: Throwable) {
            out.undo()
            throw e
        }
        out.finish()
    }

    companion object {
        const val MAX_ENTRIES = 50_000
    }
}
