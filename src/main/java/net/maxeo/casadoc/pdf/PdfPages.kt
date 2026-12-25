package net.maxeo.casadoc.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.Size
import java.io.Closeable
import java.io.File

/** Le pagine di un PDF come immagini. Android ne tiene aperta una sola alla volta: si fa in fila. Tutto bloccante. */
class PdfPages(file: File) : Closeable {
    private val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = try {
        PdfRenderer(descriptor)
    } catch (e: Throwable) {
        descriptor.close()
        throw e
    }
    private var closed = false

    val count = renderer.pageCount

    /** Le misure della pagina [index] come la si vede, in settantaduesimi di pollice; null se è rovinata o il file è stato chiuso. */
    @Synchronized fun size(index: Int): Size? = if (closed) null else try {
        renderer.openPage(index).use { Size(it.width, it.height) }
    } catch (e: Exception) {
        null
    }

    /** La pagina [index] col lato lungo di [side] punti, girata di altri [turn] gradi; null se non si riesce a disegnare o il file è stato chiuso. */
    @Synchronized fun render(index: Int, side: Int, turn: Int = 0): Bitmap? {
        if (closed) return null
        return try {
            renderer.openPage(index).use { page ->
                val scale = side.toFloat() / maxOf(page.width, page.height)
                val bitmap = Bitmap.createBitmap(maxOf(1, (page.width * scale).toInt()), maxOf(1, (page.height * scale).toInt()), Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                if (turn % 360 == 0) bitmap
                else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(turn.toFloat()) }, true)
            }
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        }
    }

    @Synchronized override fun close() {
        if (closed) return
        closed = true
        renderer.close()
    }
}
