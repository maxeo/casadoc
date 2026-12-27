package net.maxeo.casadoc.ui.edit

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.pages.PageLook
import net.maxeo.casadoc.pages.PageRender
import net.maxeo.casadoc.pages.Pixels
import net.maxeo.casadoc.pages.SheetSetup
import net.maxeo.casadoc.pdf.PdfPages
import net.maxeo.casadoc.pdf.PhotoPage
import net.maxeo.casadoc.pdf.PhotoPdf
import net.maxeo.casadoc.ui.Icons
import java.io.File

/** Le pagine come usciranno, sullo schermo: lo stesso motore del PDF, su copie ridotte delle foto tenute in memoria. */
internal object PagePreviews {
    /** Il lato delle copie per l'elenco e per la pagina grande. */
    const val SMALL = 480
    const val LARGE = 1200

    /** Una pagina di PDF vista da vicino. */
    const val EXACT = 2600

    private val sources = object : LruCache<String, Pixels>(64 shl 20) {
        override fun sizeOf(key: String, value: Pixels) = value.width * value.height * 4
    }

    fun source(file: File, side: Int): Pixels? {
        val key = "${file.path}|$side"
        sources.get(key)?.let { return it }
        return try {
            PhotoPdf.source(file, side).also { sources.put(key, it) }
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        }
    }

    /** Le misure vere della foto, già raddrizzate secondo l'EXIF; null se non si sanno senza leggerla tutta. */
    private val sizes = LruCache<String, IntArray>(256)

    fun size(file: File): IntArray? {
        sizes.get(file.path)?.let { return it.takeIf { s -> s[0] > 0 } }
        val found = runCatching {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, o)
            val turned = runCatching { ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) in 5..8 }.getOrDefault(false)
            if (o.outWidth <= 0 || o.outHeight <= 0) intArrayOf(0, 0) else if (turned) intArrayOf(o.outHeight, o.outWidth) else intArrayOf(o.outWidth, o.outHeight)
        }.getOrDefault(intArrayOf(0, 0))
        sizes.put(file.path, found)
        return found.takeIf { it[0] > 0 }
    }

    // le pagine dei PDF: Android ne disegna una alla volta, e chi non serve più lascia il posto prima ancora di cominciare
    private val turn = Mutex()
    private val open = LinkedHashMap<String, PdfPages>()
    private val drawn = object : LruCache<String, Bitmap>(32 shl 20) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    /** La pagina [index] del PDF [file], girata di [turned] gradi; null se non si riesce a disegnare. */
    suspend fun sheet(file: File, index: Int, side: Int, turned: Int): Bitmap? {
        val key = "${file.path}|$index|$side|$turned"
        drawn.get(key)?.let { return it }
        return turn.withLock {
            withContext(Dispatchers.IO) {
                val pages = open.remove(file.path) ?: runCatching { PdfPages(file) }.getOrNull() ?: return@withContext null
                open[file.path] = pages
                if (open.size > 4) open.remove(open.keys.first())?.close()
                pages.render(index, side, turned)?.also { drawn.put(key, it) }
            }
        }
    }

    /** Quante pagine ha il PDF [file]; null se Android non lo apre. */
    suspend fun count(file: File): Int? = turn.withLock { withContext(Dispatchers.IO) { open[file.path]?.count ?: runCatching { PdfPages(file).use { it.count } }.getOrNull() } }

    /** Chiude i PDF e lascia la memoria, quando la schermata se ne va. */
    suspend fun release() = turn.withLock {
        open.values.forEach { it.close() }
        open.clear()
        drawn.evictAll()
    }

    /** Una pagina da disegnare, [width] × [height]; [photo] sono le misure vere della foto, se si sanno, per sapere quanto sarà grande nel PDF. */
    class Shown(val image: ImageBitmap, val width: Int, val height: Int, val photo: IntArray?, val turn: Int, val look: PageLook)

    /** La pagina dalla copia di lato [side], al più [out] punti di lato. */
    suspend fun render(page: PhotoPage, side: Int, look: PageLook = page.look, turn: Int = page.turn, out: Int = side): Shown? {
        if (page.cut != null && !look.plain) return render(page.flat, side, look, turn, out)
        page.index?.let { index -> return sheet(page.file, index, side, turn)?.let { Shown(it.asImageBitmap(), it.width, it.height, null, turn, look) } }
        val source = source(page.file, side) ?: return null
        return try {
            val made = PageRender.render(source, turn, look, out)
            Shown(PhotoPdf.bitmap(made).asImageBitmap(), made.width, made.height, size(page.file), turn, look)
        } catch (e: OutOfMemoryError) {
            null
        }
    }
}

/** La pagina regolata, rifatta a ogni cambiamento: il lavoro di prima si lascia perdere, e intanto resta l'immagine che c'era; null se la foto non si legge. */
@Composable
internal fun rememberPage(page: PhotoPage, side: Int, look: PageLook = page.look, turn: Int = page.turn, out: Int = side): State<PagePreviews.Shown?> =
    produceState<PagePreviews.Shown?>(null, page.file, page.index, page.cut, side, look, turn, out) {
        value = withContext(Dispatchers.Default) { PagePreviews.render(page, side, look, turn, out) }
    }

/** La pagina proprio come sarà nel PDF, compressione compresa: si fa solo quando serve guardarla da vicino, e un attimo dopo l'ultimo cambiamento. */
@Composable
internal fun rememberExactPage(page: PhotoPage, setup: SheetSetup, wanted: Boolean): State<ImageBitmap?> =
    produceState<ImageBitmap?>(null, page, setup, wanted) {
        value = null
        if (!wanted) return@produceState
        delay(400)
        val result = page.result
        if (result.index != null) {
            value = PagePreviews.sheet(result.file, result.index, PagePreviews.EXACT, page.turn)?.asImageBitmap()
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            runCatching { PhotoPdf.jpeg(result, setup.side(result.scan), setup.jpeg(result.scan)).bytes.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() } }.getOrNull()
        }
    }

/** Le icone che servono solo qui. */
internal object PageIcons {
    val Crop: ImageVector = Icons.stroke("Crop", "M7 2v13q0 2 2 2h13M2 7h13q2 0 2 2v13")
    val Look: ImageVector = Icons.stroke("Look", "M12 3l2 6 6 2-6 2-2 6-2-6-6-2 6-2z")
    val Light: ImageVector = Icons.stroke("Light", "M4 7h9M19 7h1M4 17h1M11 17h9M19 7a3 3 0 1 1-6 0 3 3 0 1 1 6 0M11 17a3 3 0 1 1-6 0 3 3 0 1 1 6 0")
    val Grip: ImageVector = Icons.stroke("Grip", "M9 6h.1M15 6h.1M9 12h.1M15 12h.1M9 18h.1M15 18h.1", 2.6f)
    val Whole: ImageVector = Icons.stroke("Whole", "M5 4h14q2 0 2 2v12q0 2-2 2H5q-2 0-2-2V6q0-2 2-2zM3 16l5-5 5 5 3-3 5 5")
}
