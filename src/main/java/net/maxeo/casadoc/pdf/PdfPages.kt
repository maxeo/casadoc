package net.maxeo.casadoc.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.util.Size
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.descriptor
import net.maxeo.casadoc.content.joinedPdf
import java.io.Closeable
import java.io.File

/** Il lettore di Android, da chiudere. */
internal fun Content.renderer(context: Context?): PdfRenderer {
    // un contenuto in memoria senza [context] non si può dare ad Android
    val descriptor = (if (context == null) this else joinedPdf()).descriptor(context)
    return try {
        PdfRenderer(descriptor)
    } catch (e: Throwable) {
        descriptor.close()
        throw e
    }
}

/** Le pagine di un PDF come immagini. Android ne tiene aperta una sola alla volta: si fa in fila. Tutto bloccante. */
class PdfPages(content: Content, context: Context?) : Closeable {
    constructor(file: File) : this(file.content(), null)

    private val renderer = content.renderer(context)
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

    /** La parte di pagina fra [left], [top], [right] e [bottom], da 0 a 1, disegnata come se il lato lungo della pagina intera fosse di [side] punti; con [screen] per guardarla, se no per stamparla. */
    @Synchronized fun cut(index: Int, left: Float, top: Float, right: Float, bottom: Float, side: Int, screen: Boolean = false): Bitmap? {
        if (closed) return null
        return try {
            renderer.openPage(index).use { page ->
                val scale = side.toFloat() / maxOf(page.width, page.height)
                val bitmap = Bitmap.createBitmap(maxOf(1, ((right - left) * page.width * scale).toInt()), maxOf(1, ((bottom - top) * page.height * scale).toInt()), Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, Matrix().apply { setScale(scale, scale); postTranslate(-left * page.width * scale, -top * page.height * scale) }, if (screen) PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY else PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                bitmap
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
