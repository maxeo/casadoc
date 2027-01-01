package net.maxeo.casadoc.photo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.media.ThumbnailUtils
import android.os.Build
import android.util.LruCache
import android.util.Size
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.BuildConfig
import net.maxeo.casadoc.CacheTraces
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.descriptor
import net.maxeo.casadoc.content.head
import net.maxeo.casadoc.content.setContent
import net.maxeo.casadoc.files.Unfinished
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.photo.decode.PsdPreview
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Le miniature dei file: foto di ogni formato, video, prima pagina dei PDF, copertine degli audio e icone degli apk. Restano in memoria e su disco. */
object Thumbnails {
    private const val DISK_LIMIT = 100L shl 20
    private val memory = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    /** I file di cui non viene niente: non si riprova a ogni scorrimento. */
    private val none = LruCache<String, Boolean>(2000)
    private val turns = Semaphore(3)

    /** Quanto si aspetta una miniatura: oltre, il file si lascia stare. */
    const val SECONDS = 30

    // accanto alle miniature: con un'altra versione dell'app o di Android si riprova
    private fun unfinished(context: Context) = Unfinished(folder(context), "${BuildConfig.VERSION_CODE} ${Build.VERSION.SDK_INT}")
    private var used = -1L

    /** La miniatura già pronta di quello che si chiama [id], senza farla. */
    suspend fun known(context: Context, id: String, side: Int): Bitmap? {
        val key = key(id, side)
        return memory.get(key) ?: withContext(Dispatchers.IO) {
            read(File(folder(context), key))?.also { memory.put(key, it) } ?: null.also { if (unfinished(context).gaveUp(key)) none.put(key, true) }
        }
    }

    fun failed(id: String, side: Int) = none.get(key(id, side)) != null

    /** La miniatura di [file], al più [side] punti di lato; null se non ne ha una. Chi non la vuole più annulla la coroutine. */
    suspend fun of(context: Context, file: File, side: Int, id: String = idOf(file)): Bitmap? {
        val key = key(id, side)
        memory.get(key)?.let { return it }
        if (none.get(key) != null) return null
        return withContext(Dispatchers.IO) {
            turns.withPermit {
                ensureActive()
                val saved = File(folder(context), key)
                read(saved)?.also { memory.put(key, it) } ?: first(context, file, key, side).also { made ->
                    if (made == null) none.put(key, true) else {
                        val traces = (context.applicationContext as? CasadocApp)?.traces
                        traces?.keep(owner(key))
                        write(made, saved)
                        memory.put(key, made)
                        // eliminato, o chiuso col lucchetto, mentre la si faceva: non ne deve restare niente
                        if (traces?.stays(owner(key)) == false) forget(context, setOf(owner(key)))
                    }
                }
            }
        }
    }

    /** Come si chiama [file] qui. Chi ha le miniature di quello che c'è dentro un archivio aggiunge in fondo la voce. */
    fun idOf(file: File) = "${owner(file)}|${hash(file.path)}|${file.lastModified()}|${file.length()}"

    private fun owner(file: File) = CacheTraces.of(file)
    private fun owner(key: String) = key.substringBefore(BETWEEN)

    /**
     * Toglie quelle di [file], che entra in cassaforte, e di quello che c'è dentro se è un archivio; di un documento tutte, anche quelle fatte
     * quando il file aveva un altro nome. Il file può non esserci già più.
     */
    fun forget(context: Context, file: File) = forget(context, setOf(owner(file)))

    /** Toglie quelle di [owners]. */
    internal fun forget(context: Context, owners: Set<String>) {
        if (owners.isEmpty()) return
        for (key in memory.snapshot().keys) if (owner(key) in owners) memory.remove(key)
        for (key in none.snapshot().keys) if (owner(key) in owners) none.remove(key)
        File(context.cacheDir, "thumbnails").listFiles { f -> BETWEEN in f.name && owner(f.name) in owners }?.forEach { it.delete() }
    }

    /** Di chi sono quelle che ci sono sul disco ([CacheTraces.of]). */
    internal fun owners(context: Context): Set<String> = File(context.cacheDir, "thumbnails").list().orEmpty().filter { BETWEEN in it }.mapTo(HashSet(), ::owner)

    /** Butta quelle di prima della 0.4.14: dal nome non si sa di che documento sono, e non si potrebbero togliere con lui. */
    fun tidy(context: Context) {
        File(context.cacheDir, "thumbnails").listFiles { f -> BETWEEN !in f.name }?.forEach { it.delete() }
    }

    private suspend fun first(context: Context, file: File, key: String, side: Int): Bitmap? {
        val tried = unfinished(context)
        if (!tried.begin(key)) return null
        var failed = false
        try {
            return Unfinished.within(SECONDS * 1000L) { picture(context, file.content(), side) }?.let { Photos.shrink(it, side) }
        } catch (e: IOException) {
            // una memoria tolta mentre si legge non è colpa del file
            failed = file.canRead()
        } catch (e: RuntimeException) {
            // PDF con la password e lettori di sistema che si arrendono ognuno a modo suo
            failed = true
        } catch (e: StackOverflowError) {
            failed = true
        } catch (e: OutOfMemoryError) {
            // un'altra volta la memoria può bastare
        } finally {
            tried.end(key, failed)
        }
        return null
    }

    // il nome cambia se cambia il file: una miniatura vecchia non si vede mai. Comincia col suo documento, per ritrovarle tutte
    private fun key(id: String, side: Int) = id.substringBefore('|') + BETWEEN + hash("$id|$side")

    // fino alla 0.4.13 era uno solo, e prima di lui c'era il percorso
    private const val BETWEEN = "__"

    private fun hash(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).take(16).joinToString("") { "%02x".format(it) }

    private fun folder(context: Context) = File(context.cacheDir, "thumbnails").also { it.mkdirs() }

    /** La miniatura di [file] fatta adesso, senza conservarla: per chi ha una cache sua. */
    fun make(context: Context, file: File, side: Int): Bitmap? = make(context, file.content(), side)

    fun make(context: Context, file: Content, side: Int): Bitmap? = try {
        picture(context, file, side)?.let { Photos.shrink(it, side) }
    } catch (e: IOException) {
        null
    } catch (e: RuntimeException) {
        // PDF con la password e lettori di sistema che si arrendono ognuno a modo suo
        null
    } catch (e: OutOfMemoryError) {
        null
    }

    private fun picture(context: Context, file: Content, side: Int): Bitmap? {
        if (FileTypes.extensionOf(file.name) == "apk") return file.file?.let { appIcon(context, it) }
        val head = file.head(FileTypes.HEAD)
        return when (FileTypes.kindOf(head, file.name)) {
            // un psd può pesare giga: la miniatura che ha in testa arriva subito
            FileKind.PHOTO -> embedded(file, side) ?: Photos.small(file, context, side)
            FileKind.VIDEO -> file.file.let { if (it != null) ThumbnailUtils.createVideoThumbnail(it, Size(side, side), null) else frame(file, side) }
            FileKind.AUDIO -> cover(file, side)
            FileKind.PDF -> firstPage(context, file, side)
            else -> null
        }
    }

    private fun embedded(file: Content, side: Int): Bitmap? {
        if (FileTypes.extensionOf(file.name) !in setOf("psd", "psb")) return null
        return file.stream().buffered().use { PsdPreview.find(it) }?.let { image(it.jpeg, side, it.swapped) }
    }

    /** Un'immagine già piccola (la miniatura di un psd, l'anteprima di un servizio); con [swapped] rosso e blu sono scambiati. */
    fun image(bytes: ByteArray, side: Int, swapped: Boolean = false): Bitmap? {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) }
        if (size.outWidth <= 0 || size.outHeight <= 0) return null
        val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = maxOf(1, maxOf(size.outWidth, size.outHeight) / side) }) ?: return null
        val fit = Photos.shrink(b, side)
        if (!swapped) return fit
        val out = Bitmap.createBitmap(fit.width, fit.height, Bitmap.Config.ARGB_8888)
        val swap = ColorMatrix(floatArrayOf(0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 1f, 0f))
        Canvas(out).drawBitmap(fit, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(swap) })
        return out
    }

    /** Come si conserva una miniatura su disco. */
    @Suppress("DEPRECATION")   // WEBP_LOSSY c'è solo da Android 11
    fun encode(bitmap: Bitmap): ByteArray = java.io.ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.WEBP, 82, it) }.toByteArray()

    private fun appIcon(context: Context, file: File): Bitmap? = context.packageManager.getPackageArchiveInfo(file.path, 0)?.applicationInfo?.let { info ->
        // senza il percorso Android cercherebbe l'icona in un'app installata
        info.sourceDir = file.path
        info.publicSourceDir = file.path
        info.loadIcon(context.packageManager).toBitmap(144, 144)
    }

    private fun cover(file: Content, side: Int): Bitmap? = retrieve(file) { retriever ->
        val bytes = retriever.embeddedPicture ?: return null
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = maxOf(1, maxOf(size.outWidth, size.outHeight) / side) })
    }

    /** Il fotogramma a metà di un video senza percorso, come lo sceglie Android per i file. */
    private fun frame(file: Content, side: Int): Bitmap? = retrieve(file) { retriever ->
        retriever.embeddedPicture?.let { image(it, side) }?.let { return it }
        val length = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
        retriever.getScaledFrameAtTime(length / 2 * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, side, side)
    }

    private inline fun <T> retrieve(file: Content, use: (MediaMetadataRetriever) -> T): T {
        val retriever = MediaMetadataRetriever()
        var source: Closeable? = null
        try {
            source = retriever.setContent(file)
            return use(retriever)
        } finally {
            retriever.release()
            source?.close()
        }
    }

    private fun firstPage(context: Context, file: Content, side: Int): Bitmap = PdfRenderer(file.descriptor(context)).use { pdf ->
        pdf.openPage(0).use { page ->
            val scale = side.toFloat() / maxOf(page.width, page.height)
            Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1), (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888).also {
                it.eraseColor(Color.WHITE)
                page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
        }
    }

    // ---------------------------------------------------------------- disco

    private fun read(saved: File): Bitmap? {
        if (!saved.isFile) return null
        saved.setLastModified(System.currentTimeMillis())
        return BitmapFactory.decodeFile(saved.path)
    }

    @Suppress("DEPRECATION")   // WEBP_LOSSY c'è solo da Android 11
    private fun write(bitmap: Bitmap, saved: File) {
        val part = File(saved.path + "-" + Thread.currentThread().id)
        try {
            part.outputStream().use { bitmap.compress(Bitmap.CompressFormat.WEBP, 82, it) }
            part.renameTo(saved)
            trim(saved)
        } catch (e: IOException) {
            // disco pieno: la miniatura si vede lo stesso, solo non resta
            part.delete()
        }
    }

    /** Passati i 100 MB se ne vanno quelle che non si guardano da più tempo, fino a tre quarti. */
    @Synchronized private fun trim(added: File) {
        val folder = added.parentFile ?: return
        used = if (used < 0) folder.listFiles().orEmpty().sumOf { it.length() } else used + added.length()
        if (used <= DISK_LIMIT) return
        val files = folder.listFiles().orEmpty().sortedBy { it.lastModified() }
        used = files.sumOf { it.length() }
        for (f in files) {
            if (used <= DISK_LIMIT * 3 / 4) break
            used -= f.length()
            f.delete()
        }
    }
}
