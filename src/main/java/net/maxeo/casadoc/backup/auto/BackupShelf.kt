package net.maxeo.casadoc.backup.auto

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import net.maxeo.casadoc.backup.BackupHeader
import net.maxeo.casadoc.backup.BackupPlace
import net.maxeo.casadoc.backup.Meter
import net.maxeo.casadoc.backup.fill
import net.maxeo.casadoc.backup.hex
import net.maxeo.casadoc.cloud.RemoteException
import net.maxeo.casadoc.cloud.RemoteProblem
import net.maxeo.casadoc.cloud.RemoteStore
import net.maxeo.casadoc.cloud.all
import net.maxeo.casadoc.cloud.tidy
import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.files.MediaScan
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Se una copia fatta da qui è ancora al suo posto: [OTHER] se lì adesso c'è un file diverso, che non si tocca. */
enum class Presence { OURS, GONE, OTHER }

/** Una copia appena messa al suo posto. */
class Placed(val id: String, val name: String, val size: Long, val head: String)

/** Il posto delle copie automatiche: ci mette una copia verificata, e riconosce e toglie quelle che ha messo. Bloccante; quello che non sa lo lancia. */
interface BackupShelf {
    /** Quante volte ci passano i byte della copia: scrivere, mandare, rileggere. */
    val passes: Int

    /** Toglie quello che è rimasto di una copia interrotta con l'app chiusa. */
    fun clean()

    /** Scrive la copia col nome provvisorio, la rilegge da dove è arrivata e solo allora le dà [name], o uno libero. Se non riesce non resta niente. */
    fun keep(name: String, size: Long, meter: Meter, write: (OutputStream) -> Unit, check: (InputStream) -> Unit): Placed

    fun look(copy: AutoCopyMade): Presence

    /** Da chiamare solo dopo che [look] ha detto che è lei. */
    fun remove(copy: AutoCopyMade)
}

/** L'inizio di una copia, che ne distingue una dall'altra. */
private fun headOf(input: InputStream): String = ByteArray(BackupHeader.SIZE).let { b -> hex(b.copyOf(input.fill(b))) }

/** Una cartella del telefono. */
class FolderShelf(private val folder: File, private val part: String, private val context: Context?) : BackupShelf {
    override val passes = 2

    override fun clean() {
        File(folder, part).delete()
    }

    override fun keep(name: String, size: Long, meter: Meter, write: (OutputStream) -> Unit, check: (InputStream) -> Unit): Placed {
        // la cartella si rifà, se manca, ma non la memoria in cui stava: una scheda tolta non è una cartella vuota
        if (!folder.isDirectory && !folder.mkdirs()) throw AutoException(AutoProblem.PLACE)
        val file = File(folder, BackupPlace.Folder(context, folder, part).keep(name, size, write) { check(meter.watch(it)) })
        return Placed(file.path, file.name, file.length(), file.inputStream().use(::headOf))
    }

    override fun look(copy: AutoCopyMade): Presence {
        val file = File(copy.id)
        return if (!file.isFile) Presence.GONE else if (file.length() == copy.size && file.inputStream().use(::headOf) == copy.head) Presence.OURS else Presence.OTHER
    }

    override fun remove(copy: AutoCopyMade) {
        if (!File(copy.id).delete()) throw IOException("copia vecchia non tolta")
        if (context != null) MediaScan.scan(context, arrayOf(copy.id))
    }
}

/** La cartella [folder] di un collegamento, vuota se è la cima. La misura va detta prima di mandare, quindi la copia si prepara in [stage]. */
class RemoteShelf(private val store: RemoteStore, folder: String, private val part: String, private val stage: File) : BackupShelf {
    override val passes = 3

    // la cima la sa solo il servizio, una volta collegato
    private val folder by lazy { folder.ifEmpty { store.root } }

    private fun entries() = store.all(folder) {}

    override fun clean() {
        stage.deleteRecursively()
        entries().filter { it.name == part && !it.folder }.forEach(store::delete)
    }

    override fun keep(name: String, size: Long, meter: Meter, write: (OutputStream) -> Unit, check: (InputStream) -> Unit): Placed = try {
        // si rilegge quella arrivata di là, non questa
        val made = File(stage, BackupPlace.Folder(null, stage, part).keep(name, size, write) {})
        val head = made.inputStream().use(::headOf)
        val sent = meter.watch(made.inputStream()).use { store.write(folder, part, made.length(), it) }
        try {
            store.read(sent.id).use { check(meter.watch(it)) }
            val taken = entries().map { it.name }
            val placed = store.rename(sent, FileNames.free(name, false) { n -> taken.any { it.equals(n, ignoreCase = true) } })
            Placed(placed.id, placed.name, made.length(), head)
        } catch (e: Exception) {
            tidy { store.delete(sent) }
            throw e
        }
    } finally {
        stage.deleteRecursively()
    }

    override fun look(copy: AutoCopyMade): Presence {
        val entry = try {
            store.entry(copy.id)
        } catch (e: RemoteException) {
            if (e.problem == RemoteProblem.NOT_FOUND) return Presence.GONE
            throw e
        }
        if (entry.folder || entry.name != copy.name || entry.size != copy.size) return Presence.OTHER
        return if (store.read(copy.id).use(::headOf) == copy.head) Presence.OURS else Presence.OTHER
    }

    override fun remove(copy: AutoCopyMade) = store.delete(store.entry(copy.id))
}

/** Download, per chi non ha dato l'accesso ai file: ci si scrive con MediaStore, che lascia rileggere e togliere solo i file propri. */
class DownloadsShelf(context: Context, private val part: String) : BackupShelf {
    override val passes = 2
    private val resolver = context.contentResolver
    private val all = MediaStore.Downloads.EXTERNAL_CONTENT_URI

    override fun clean() {
        val where = "${MediaStore.Downloads.DISPLAY_NAME} = ?"
        val cursor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) resolver.query(all, arrayOf(MediaStore.Downloads._ID), Bundle().apply {
            putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, where)
            putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(part))
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
        }, null) else @Suppress("DEPRECATION") resolver.query(MediaStore.setIncludePending(all), arrayOf(MediaStore.Downloads._ID), where, arrayOf(part), null)
        val left = cursor?.use { c -> generateSequence { if (c.moveToNext()) c.getLong(0) else null }.toList() }.orEmpty()
        for (id in left) resolver.delete(ContentUris.withAppendedId(all, id), null, null)
    }

    override fun keep(name: String, size: Long, meter: Meter, write: (OutputStream) -> Unit, check: (InputStream) -> Unit): Placed {
        if (Environment.getExternalStorageDirectory().usableSpace < size + RESERVE) throw AutoException(AutoProblem.FULL)
        val uri = resolver.insert(all, ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, part)
            // con un tipo generico il nome resta com'è
            put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }) ?: throw AutoException(AutoProblem.PLACE)
        try {
            (resolver.openFileDescriptor(uri, "w") ?: throw IOException("non scritto")).use { d ->
                val out = java.io.FileOutputStream(d.fileDescriptor)
                write(out)
                out.fd.sync()
            }
            open(uri).use { check(meter.watch(it)) }
            val head = open(uri).use(::headOf)
            resolver.update(uri, ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.IS_PENDING, 0)
            }, null, null)
            // Android 10 a un nome che c'era già dà un numero solo al file, e nell'elenco le due copie parrebbero la stessa
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) named(uri)?.let { real ->
                resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, real) }, null, null)
            }
            // se il nome c'era già Android ne ha dato un altro
            val (shown, length) = row(uri) ?: throw IOException("sparita")
            return Placed(uri.toString(), shown, length, head)
        } catch (e: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    }

    private fun open(uri: Uri) = resolver.openInputStream(uri) ?: throw IOException("non riletto")

    /** Il nome che il file ha davvero sul disco. */
    @Suppress("DEPRECATION")
    private fun named(uri: Uri) = resolver.query(uri, arrayOf(MediaStore.Downloads.DATA), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }?.let { File(it).name }

    private fun row(uri: Uri): Pair<String, Long>? = resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        ?.let { name -> resolver.openFileDescriptor(uri, "r")?.use { name to it.statSize } }

    override fun look(copy: AutoCopyMade): Presence {
        val uri = Uri.parse(copy.id)
        val (_, size) = try {
            row(uri)
        } catch (e: java.io.FileNotFoundException) {
            null
        } ?: return Presence.GONE
        return if (size == copy.size && open(uri).use(::headOf) == copy.head) Presence.OURS else Presence.OTHER
    }

    override fun remove(copy: AutoCopyMade) {
        if (resolver.delete(Uri.parse(copy.id), null, null) == 0) throw IOException("copia vecchia non tolta")
    }

    private companion object {
        const val RESERVE = 16L * 1024 * 1024
    }
}
