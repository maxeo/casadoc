package net.maxeo.casadoc.files

import androidx.annotation.StringRes
import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.Formats
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.text.Collator

/** I gruppi in cui si cercano i file del telefono. */
enum class Category(@StringRes val label: Int) {
    PHOTOS(R.string.common_photos), VIDEOS(R.string.common_videos), AUDIO(R.string.common_audio), DOCUMENTS(R.string.common_documents), ARCHIVES(R.string.common_archives), APPS(R.string.common_app);

    companion object {
        private val APP_EXTENSIONS = setOf("apk", "apks", "xapk", "apkm")

        /** Il gruppo di un file dal nome; null se non è di nessuno. */
        fun of(name: String): Category? {
            if (FileTypes.extensionOf(name) in APP_EXTENSIONS) return APPS
            if (FileTypes.extensionOf(name) == "casadoc") return DOCUMENTS
            return when (FileTypes.of(name)?.kind) {
                FileKind.PHOTO -> PHOTOS
                FileKind.VIDEO -> VIDEOS
                FileKind.AUDIO -> AUDIO
                FileKind.PDF, FileKind.PAGE -> DOCUMENTS
                FileKind.ARCHIVE -> ARCHIVES
                FileKind.OTHER, null -> null
            }
        }
    }
}

/** Un file o una cartella di un elenco, letti una volta sola: chiederli al disco a ogni riga rallenterebbe lo scorrimento. */
data class FileEntry(
    val file: File, val folder: Boolean, val size: Long, val modified: Long,
    /** Quando è arrivato sul telefono, se si è chiesto; 0 se non si sa. */
    val added: Long = 0,
    /** Quando è nato (lo scatto di foto e video), se si è chiesto: 0 se non si è chiesto, [UNKNOWN] se non si sa. */
    val created: Long = 0,
) {
    val path: String get() = file.path
    val name: String get() = file.name
    val hidden: Boolean get() = name.startsWith('.')
    val category: Category? by lazy { if (folder) null else Category.of(name) }

    companion object {
        const val UNKNOWN = -1L

        /** Come [of], con una domanda sola al disco: in una cartella di migliaia di file si sente. */
        fun quick(file: File): FileEntry = try {
            val a = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
            FileEntry(file, a.isDirectory, if (a.isDirectory) 0 else a.size(), a.lastModifiedTime().toMillis())
        } catch (e: IOException) {
            of(file)
        }

        fun of(file: File): FileEntry {
            val folder = file.isDirectory
            return FileEntry(file, folder, if (folder) 0 else file.length(), file.lastModified())
        }
    }
}

/** L'ordine dei file; [up] e [down] dicono come viene nei due versi. */
enum class SortBy(@StringRes val label: Int, @StringRes val up: Int, @StringRes val down: Int) {
    NAME(R.string.common_name, R.string.common_sort_a_to_z, R.string.common_sort_z_to_a), DATE(R.string.common_last_modified, R.string.common_sort_oldest, R.string.common_sort_newest),
    CREATED(R.string.common_creation, R.string.common_sort_oldest, R.string.common_sort_newest),
    ADDED(R.string.files_sort_added, R.string.common_sort_oldest, R.string.common_sort_newest), SIZE(R.string.common_size, R.string.common_sort_smallest, R.string.common_sort_largest),
    TYPE(R.string.common_type, R.string.common_sort_a_to_z, R.string.common_sort_z_to_a)
}

data class SortOrder(val by: SortBy = SortBy.NAME, val descending: Boolean = false, val foldersFirst: Boolean = true)

object FileList {
    /** Quello che sta in [folder], in ordine; null se non si può leggere. */
    fun list(folder: File, order: SortOrder, hidden: Boolean): List<FileEntry>? =
        folder.listFiles()?.filter { (hidden || !it.name.startsWith('.')) && it.name != Trash.FOLDER && !Trash.isSystem(it) }?.map(FileEntry::quick)?.let { sort(it, order) }

    /** In ordine, di solito con le cartelle prima; a parità decide il nome. */
    fun sort(entries: List<FileEntry>, order: SortOrder): List<FileEntry> {
        val names = NameOrder()
        val byName = compareBy(names) { e: FileEntry -> e.name }
        val by: Comparator<FileEntry> = when (order.by) {
            SortBy.NAME -> byName
            SortBy.DATE -> compareBy { it.modified }
            // quelli senza data in fondo, in tutti e due i versi
            SortBy.CREATED -> return entries.sortedWith(compareBy<FileEntry> { order.foldersFirst && !it.folder }.then(byDate(order.descending, { it.created.takeIf { c -> c > 0 } }, byName)))
            SortBy.ADDED -> compareBy { if (it.added > 0) it.added else it.modified }
            // le cartelle non ancora misurate restano in ordine di nome; quelli di cui non si sa la misura vanno in fondo, in tutti e due i versi
            SortBy.SIZE -> return entries.sortedWith(compareBy<FileEntry> { order.foldersFirst && !it.folder }.thenBy { it.size < 0 }
                .then(compareBy<FileEntry> { it.size }.let { if (order.descending) it.reversed() else it }).then(byName))
            SortBy.TYPE -> compareBy { if (it.folder) "" else FileTypes.extensionOf(it.name) }
        }
        return entries.sortedWith(compareBy<FileEntry> { order.foldersFirst && !it.folder }.then(if (order.descending) by.reversed() else by).then(byName))
    }

    /** Come li ordina una persona: «Foto 2» prima di «Foto 10», accenti e maiuscole non contano. */
    internal class NameOrder(locale: java.util.Locale = Formats.locale) : Comparator<String> {
        private val collator = Collator.getInstance(locale).apply { strength = Collator.SECONDARY }
        private val parts = HashMap<String, List<String>>()

        private fun partsOf(s: String) = parts.getOrPut(s) { PART.findAll(s).map { it.value }.toList() }

        override fun compare(a: String, b: String): Int {
            val (x, y) = partsOf(a) to partsOf(b)
            for (i in 0 until minOf(x.size, y.size)) {
                val (p, q) = x[i] to y[i]
                if (p == q) continue
                val c = if (p[0] in '0'..'9' && q[0] in '0'..'9') {
                    val (n, m) = p.trimStart('0') to q.trimStart('0')
                    if (n.length != m.length) n.length - m.length else n.compareTo(m)
                } else collator.compare(p, q)
                if (c != 0) return c
            }
            return if (x.size != y.size) x.size - y.size else a.compareTo(b)
        }

        private companion object {
            val PART = Regex("[0-9]+|[^0-9]+")
        }
    }
}
