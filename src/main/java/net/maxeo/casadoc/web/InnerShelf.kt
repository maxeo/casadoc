package net.maxeo.casadoc.web

import net.maxeo.casadoc.R
import net.maxeo.casadoc.backup.BackupHeader
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.files.WorkFiles
import net.maxeo.casadoc.l10n.UiText
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Quello che sta dentro un altro file, estratto per guardarlo: la voce di un archivio, l'allegato di un'email. È `in:<codice>`, si legge e basta, e
 * sul telefono è una copia di lavoro che dura quanto chi la guarda. È dello stesso posto da cui viene: se quello entra in cassaforte, se ne va.
 */
class InnerShelf(private val clock: () -> Long) : Shelf {
    private class Copy(val guest: Guest, val name: String, val file: File, val origins: List<File>) {
        @Volatile var used = 0L
    }

    private val copies = ConcurrentHashMap<String, Copy>()
    override val top get() = TOP

    /** Una copia di [name], che scrive [write]. */
    fun add(guest: Guest, name: String, origins: List<File>, passage: Passage, write: (File) -> Unit): Item {
        val file = WorkFiles.file("web", "inside")
        try {
            write(file)
            if (namedBackup(name) || file.inputStream().use { s -> ByteArray(16).let { b -> BackupHeader.isBackup(b.copyOf(maxOf(0, s.read(b)))) } }) throw FileProblem(UiText(R.string.web_backup_inside, name.take(60)))
            val id = UUID.randomUUID().toString()
            val c = Copy(guest, name, file, origins)
            c.used = clock()
            copies[id] = c
            tidy()
            copies.entries.filter { it.value.guest === guest }.sortedByDescending { it.value.used }.drop(MOST).forEach { drop(it.key) }
            passage.check()
            return Item("$TOP:$id", name, false, file.length(), file.lastModified(), file)
        } catch (e: Throwable) {
            file.delete()
            throw e
        }
    }

    private fun copy(at: String) = copies[at.removePrefix("$TOP:")]?.takeIf { it.guest.inside && it.file.isFile && it.origins.first().exists() }?.also { it.used = clock() } ?: throw Missing()

    private fun drop(id: String) {
        copies.remove(id)?.file?.delete()
    }

    fun forget(files: Collection<File>) {
        for ((id, c) in copies) if (c.origins.any { o -> files.any { it.startsWith(o) || o.startsWith(it) } }) drop(id)
    }

    fun tidy() {
        for ((id, c) in copies) if (!c.guest.inside || clock() - c.used > KEEP) drop(id)
    }

    fun clear() = copies.keys.toList().forEach(::drop)

    override fun serve(at: String) = copy(at).let { Served(it.name, it.file.length(), it.file.lastModified(), it.file, it.origins + it.file) }
    override fun picture(at: String) = copy(at).file
    override fun origins(at: String) = copy(at).let { it.origins + it.file }
    override fun note(at: String): Note? = null

    // il resto chiede una cartella, e qui non ce ne sono
    override fun open(at: String) = throw Missing()
    override fun search(query: String, progress: Progress) = throw Missing()
    override fun pack(ats: List<String>) = throw Missing()
    override fun folder(at: String, name: String, free: Boolean) = throw Missing()
    override fun rename(at: String, name: String) = throw Missing()
    override fun transfer(ats: List<String>, to: String, move: Boolean, progress: Progress, passage: Passage) = throw Missing()
    override fun trash(ats: List<String>, progress: Progress) = throw Missing()
    override fun bin() = throw Missing()
    override fun restore(ats: List<String>, progress: Progress) = throw Missing()
    override fun room(at: String, size: Long) = throw Missing()
    override fun child(at: String, name: String, folder: Boolean) = throw Missing()
    override fun part(at: String, name: String, size: Long) = throw Missing()
    override fun land(at: String, name: String, part: File, modified: Long?, replace: Boolean) = throw Missing()
    override fun drop(part: File) = throw Missing()
    override fun read(at: String, limit: Int) = throw Missing()
    override fun write(at: String, bytes: ByteArray, expected: String) = throw Missing()
    override fun keep(at: String, bytes: ByteArray) = throw Missing()
    override fun beside(at: String, bytes: ByteArray) = throw Missing()

    companion object {
        const val TOP = "in"
        private const val MOST = 12
        private const val KEEP = 2 * 3_600_000L
    }
}
