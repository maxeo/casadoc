package net.maxeo.casadoc.ui.files

import android.Manifest
import android.app.usage.StorageStatsManager
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.MediaStore
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.vector.ImageVector
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.Category
import net.maxeo.casadoc.files.FileEntry
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.FileTree
import net.maxeo.casadoc.files.Renames
import net.maxeo.casadoc.files.SortBy
import net.maxeo.casadoc.files.SortOrder
import net.maxeo.casadoc.files.SystemTrash
import net.maxeo.casadoc.files.Trash
import net.maxeo.casadoc.files.TrashItem
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.Icons
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Una memoria del telefono: quella interna, una scheda SD, una chiavetta. */
class Volume(val root: File, val name: UiText, val removable: Boolean, val total: Long, val free: Long)

class Shortcut(@StringRes val label: Int, val icon: ImageVector, val folder: File)

/** Le memorie e l'indice dei file di Android (MediaStore). Tutto bloccante. */
class PhoneStorage(private val context: Context) {
    fun granted(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
    else context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    val primary: File get() = Environment.getExternalStorageDirectory()

    /** La memoria interna per prima. Le chiavette ci sono solo se Android le fa vedere alle app. */
    fun volumes(): List<Volume> {
        val manager = context.getSystemService(StorageManager::class.java)
        val roots = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) manager.storageVolumes.mapNotNull { it.directory }
        // la cartella dell'app in ogni memoria è <memoria>/Android/data/…
        else context.getExternalFilesDirs(null).filterNotNull().map { File(it.path.substringBefore("/Android/data/")) }
        return (listOf(primary) + roots).distinct().filter { it.isDirectory && it.canRead() }.map { root ->
            val removable = root != primary
            
            val name = if (!removable) UiText(R.string.files_internal_storage)
            else runCatching { manager.getStorageVolume(root)?.getDescription(context) }.getOrNull()?.let(UiText::plain) ?: UiText(R.string.files_sd_card)
            Volume(root, name, removable, root.totalSpace, root.usableSpace)
        }
    }

    fun system(): SystemSpace {
        // la capienza dichiarata del telefono, per esempio 128 GB: qui dentro ci sono anche le partizioni di Android
        val whole = runCatching { context.getSystemService(StorageStatsManager::class.java).getTotalBytes(StorageManager.UUID_DEFAULT) }.getOrDefault(0)
        return SystemSpace((primary.freeSpace - primary.usableSpace).coerceAtLeast(0), (whole - primary.totalSpace).coerceAtLeast(0))
    }

    fun shortcuts(): List<Shortcut> {
        fun of(@StringRes label: Int, icon: ImageVector, vararg paths: String) = paths.map { File(primary, it) }.firstOrNull { it.isDirectory }?.let { Shortcut(label, icon, it) }
        return listOfNotNull(
            of(R.string.files_downloads, Icons.Save, Environment.DIRECTORY_DOWNLOADS),
            of(R.string.common_photos, Icons.Photo, Environment.DIRECTORY_DCIM),
            of(R.string.files_pictures, Icons.Gallery, Environment.DIRECTORY_PICTURES),
            of(R.string.files_documents_folder, Icons.Document, Environment.DIRECTORY_DOCUMENTS),
            of(R.string.common_videos, Icons.Film, Environment.DIRECTORY_MOVIES),
            of(R.string.files_music, Icons.Music, Environment.DIRECTORY_MUSIC),
            of(R.string.files_whatsapp, Icons.Chat, "Android/media/com.whatsapp/WhatsApp/Media", "WhatsApp/Media"),
        )
    }

    fun recent(count: Int = 30, wanted: (String) -> Boolean = { true }): List<FileEntry> = query(null, count, wanted)

    fun of(category: Category): List<FileEntry> {
        val type = MediaStore.Files.FileColumns.MEDIA_TYPE
        val where = when (category) {
            Category.PHOTOS -> "$type = ${MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE}"
            Category.VIDEOS -> "$type = ${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO}"
            Category.AUDIO -> "$type = ${MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO}"
            else -> "$type NOT IN (${MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE}, ${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO}, ${MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO})"
        }
        val media = category in setOf(Category.PHOTOS, Category.VIDEOS, Category.AUDIO)
        return query(where, Int.MAX_VALUE) { media || Category.of(it) == category }
    }

    // dal più recente, senza cartelle, file nascosti e cartelle private delle app
    @Suppress("DEPRECATION")
    private fun query(where: String?, count: Int, wanted: (String) -> Boolean): List<FileEntry> {
        val columns = arrayOf(MediaStore.Files.FileColumns.DATA, MediaStore.Files.FileColumns.SIZE, MediaStore.Files.FileColumns.DATE_MODIFIED)
        val options = Bundle().apply {
            if (where != null) putString(ContentResolver.QUERY_ARG_SQL_SELECTION, where)
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC")
        }
        val out = ArrayList<FileEntry>()
        context.contentResolver.query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), columns, options, null)?.use { c ->
            while (out.size < count && c.moveToNext()) {
                val path = c.getString(0) ?: continue
                if ("/." in path || "/Android/data/" in path || "/Android/obb/" in path || !wanted(path.substringAfterLast('/'))) continue
                // l'indice può essere indietro rispetto al disco, e contiene anche le cartelle
                val file = File(path)
                if (file.isFile) out += FileEntry(file, false, c.getLong(1), c.getLong(2) * 1000)
            }
        }
        return out
    }

    /**
     * I primi [count] file di [folder] secondo l'indice di Android, già in ordine, a partire da [from] se c'è: in una cartella
     * enorme arrivano subito, mentre leggerla tutta richiede secondi. Vuoto se l'indice non sa rispondere.
     */
    @Suppress("DEPRECATION")
    fun first(folder: File, order: SortOrder, hidden: Boolean, from: File?, count: Int): List<FileEntry> {
        val column = when (order.by) {
            SortBy.NAME -> MediaStore.Files.FileColumns.DISPLAY_NAME
            SortBy.DATE -> MediaStore.Files.FileColumns.DATE_MODIFIED
            SortBy.SIZE -> MediaStore.Files.FileColumns.SIZE
            SortBy.ADDED -> MediaStore.Files.FileColumns.DATE_ADDED
            SortBy.CREATED -> MediaStore.MediaColumns.DATE_TAKEN
            SortBy.TYPE -> return emptyList()
        }
        val taken = order.by == SortBy.CREATED
        val start = from?.takeIf { order.by != SortBy.ADDED && !taken && it.isFile && it.parentFile == folder }
        val options = Bundle().apply {
            // così l'indice chiama le cartelle
            val bucket = folder.path.lowercase(Locale.ROOT).hashCode().toString()
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "bucket_id = ?" + if (start != null) " AND $column ${if (order.descending) "<=" else ">="} ?" else "")
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, listOfNotNull(bucket, start?.let {
                when (order.by) {
                    SortBy.DATE -> "${it.lastModified() / 1000}"
                    SortBy.SIZE -> "${it.length()}"
                    else -> it.name
                }
            }).toTypedArray())
            // quelli senza scatto in fondo, come poi nell'elenco intero
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, (if (taken) "$column IS NULL, " else "") + "$column ${if (order.descending) "DESC" else "ASC"}")
            putInt(ContentResolver.QUERY_ARG_LIMIT, count)
        }
        val out = ArrayList<FileEntry>()
        try {
            context.contentResolver.query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), arrayOf(MediaStore.Files.FileColumns.DATA, column), options, null)?.use { c ->
                while (out.size < count && c.moveToNext()) {
                    val file = File(c.getString(0) ?: continue)
                    // intanto, quello che non sa l'indice resta senza data: arriva con l'elenco intero
                    if (file.parentFile == folder && (hidden || !file.name.startsWith('.')) && file.exists())
                        out += FileEntry.quick(file).let { if (taken) it.copy(created = c.getLong(1).takeIf { t -> t > 0 } ?: FileEntry.UNKNOWN) else it }
                }
            }
        } catch (e: RuntimeException) {
            return emptyList()
        }
        // quello cercato sta in cima: arrivando gli altri la schermata resta ferma lì
        return if (start == null) out else listOf(FileEntry.quick(start)) + out.filter { it.file != start }
    }

    /** Quando sono arrivati sul telefono i file di [folder], per percorso. */
    @Suppress("DEPRECATION")
    fun added(folder: File): Map<String, Long> {
        val out = HashMap<String, Long>()
        try {
            context.contentResolver.query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), arrayOf(MediaStore.Files.FileColumns.DATA, MediaStore.Files.FileColumns.DATE_ADDED),
                "bucket_id = ?", arrayOf(folder.path.lowercase(Locale.ROOT).hashCode().toString()), null)?.use { c -> while (c.moveToNext()) out[c.getString(0) ?: continue] = c.getLong(1) * 1000 }
        } catch (e: RuntimeException) {
            // senza indice vale la data di modifica
        }
        return out
    }

    /** Lo scatto delle foto e dei video di [folder] secondo l'indice di Android, per percorso: dove manca lo si legge dal file. */
    fun taken(folder: File): Map<String, Long> {
        val out = HashMap<String, Long>()
        try {
            context.contentResolver.query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), arrayOf(MediaStore.Files.FileColumns.DATA, MediaStore.MediaColumns.DATE_TAKEN),
                "bucket_id = ? AND ${MediaStore.MediaColumns.DATE_TAKEN} > 0", arrayOf(folder.path.lowercase(Locale.ROOT).hashCode().toString()), null)?.use { c ->
                while (c.moveToNext()) out[c.getString(0) ?: continue] = c.getLong(1)
            }
        } catch (e: RuntimeException) {
            // senza indice si legge tutto dai file
        }
        return out
    }

    /** I file di [kind], dal più grande. */
    fun old(kind: OldFiles): List<FileEntry> {
        if (kind == OldFiles.INSTALLERS) return of(Category.APPS).sortedByDescending { it.size }
        val folders = if (kind == OldFiles.DOWNLOADS) listOf(Environment.DIRECTORY_DOWNLOADS) else listOf("${Environment.DIRECTORY_PICTURES}/Screenshots", "${Environment.DIRECTORY_DCIM}/Screenshots")
        val before = System.currentTimeMillis() - kind.days * Trash.DAY
        val out = ArrayList<FileEntry>()
        for (f in folders.map { File(primary, it) }) if (f.isDirectory) FileTree.walk(f, hidden = false) { file, a ->
            val modified = a.lastModifiedTime().toMillis()
            if (modified < before) out += FileEntry(file, false, a.size(), modified)
        }
        return out.sortedByDescending { it.size }
    }

    /** Quello che sta nel cestino di Android: ce lo manda questa app, e altre come Google Foto. */
    fun trashed(): List<TrashItem> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        val columns = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.VOLUME_NAME, MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.DATE_EXPIRES)
        val only = Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY) }
        val out = ArrayList<TrashItem>()
        context.contentResolver.query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), columns, only, null)?.use { c ->
            while (c.moveToNext()) {
                val file = File(c.getString(2) ?: continue)
                // quelli dentro una cartella eliminata sono già contati con lei
                if (!file.exists() || Trash.owns(file)) continue
                val uri = MediaStore.Files.getContentUri(c.getString(1) ?: MediaStore.VOLUME_EXTERNAL_PRIMARY, c.getLong(0))
                out += TrashItem(file, file, Trash.systemOrigin(file), Trash.systemDeleted(file, c.getLong(3)), uri.toString())
            }
        }
        return out
    }

    /** Il cestino di Android, null se il telefono non ce l'ha. Con l'accesso a tutti i file non chiede conferme. */
    val systemTrash: SystemTrash? = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) null else object : SystemTrash {
        override fun find(files: List<File>): Map<File, String> {
            val known = indexed(files)
            val missing = files.filter { it !in known }
            if (missing.isEmpty()) return known
            val left = CountDownLatch(missing.size)
            MediaScannerConnection.scanFile(context, missing.map { it.path }.toTypedArray(), null) { _, _ -> left.countDown() }
            left.await(SCAN_SECONDS, TimeUnit.SECONDS)
            return known + indexed(missing)
        }

        override fun put(file: File, uri: String): Boolean {
            val row = Uri.parse(uri)
            val size = file.length()
            try {
                context.contentResolver.update(row, ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, 1) }, null)
            } catch (e: RuntimeException) {
                // che cosa è successo lo dice l'indice, qui sotto
            }
            val now = trashedAt(row) ?: return false
            if (file.exists() || now.length() != size) return false
            if (Trash.systemOrigin(now) == file) return true
            // col nome cambiato non si saprebbe più rimetterlo dov'era
            Renames.rename(now, file)
            return false
        }

        override fun release(folder: File): List<File> = trashed().filter { it.file.startsWith(folder) }.mapNotNull { item ->
            try {
                untrash(item)
            } catch (e: FileProblem) {
                null
            }
        }
    }

    // dove sta adesso quello di [row], solo se è nel cestino
    @Suppress("DEPRECATION")
    private fun trashedAt(row: Uri): File? = try {
        val only = Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY) }
        context.contentResolver.query(row, arrayOf(MediaStore.MediaColumns.DATA), only, null)?.use { c -> if (c.moveToFirst()) c.getString(0)?.let(::File) else null }?.takeIf { it.exists() }
    } catch (e: RuntimeException) {
        null
    }

    @Suppress("DEPRECATION")
    private fun indexed(files: List<File>): Map<File, String> {
        val out = HashMap<File, String>()
        val wanted = files.toSet()
        try {
            context.contentResolver.query(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATA),
                "${MediaStore.MediaColumns.DATA} IN (${files.joinToString { "?" }})", files.map { it.path }.toTypedArray(), null)?.use { c ->
                while (c.moveToNext()) {
                    val file = File(c.getString(1) ?: continue)
                    if (file in wanted) out[file] = ContentUris.withAppendedId(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), c.getLong(0)).toString()
                }
            }
        } catch (e: RuntimeException) {
            // senza indice si va nel cestino di Casadoc
        }
        return out
    }

    /** Fa rimettere ad Android [item] dov'era; dà dove è finito. */
    fun untrash(item: TrashItem): File {
        val uri = Uri.parse(item.uri)
        val done = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            runCatching { context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, 0) }, null) }.getOrDefault(0) > 0
        if (!done) throw FileProblem(UiText(R.string.files_restore_failed, item.origin.name))
        return context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null)?.use { c -> if (c.moveToFirst()) c.getString(0)?.let(::File) else null } ?: item.origin
    }

    fun erase(item: TrashItem) {
        if (runCatching { context.contentResolver.delete(Uri.parse(item.uri), null) }.getOrDefault(0) == 0 || item.file.exists()) throw FileProblem(UiText(R.string.files_delete_failed, item.origin.name))
    }

    /** Fa rileggere [changed] a Foto, Galleria e alle altre app: vale anche per quello che non c'è più. */
    fun scan(changed: Collection<File>) {
        val paths = changed.filter { !Trash.owns(it) }.map { it.path }
        if (paths.isNotEmpty()) MediaScannerConnection.scanFile(context, paths.toTypedArray(), null, null)
    }

    private companion object {
        /** Quanto si aspetta che Android metta nell'indice dei file nuovi. */
        const val SCAN_SECONDS = 5L
    }
}
