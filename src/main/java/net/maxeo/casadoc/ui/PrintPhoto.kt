package net.maxeo.casadoc.ui

import android.content.Context
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import net.maxeo.casadoc.R
import net.maxeo.casadoc.convert.PhotoConverter
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.pdf.PhotoPage
import net.maxeo.casadoc.pdf.PhotoPdf
import net.maxeo.casadoc.pdf.PhotoPlace
import net.maxeo.casadoc.photo.decode.Job
import net.maxeo.casadoc.photo.decode.PhotoException
import java.io.File
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.Executors

/** Le misure di una foto aperta, già raddrizzata, e quante pagine ha il suo file. */
data class PhotoShape(val width: Int, val height: Int, val pages: Int)

/** Apre la stampa di Android per una foto, proponendo il foglio nel suo verso; falso se il telefono non ce l'ha. */
fun printPhoto(context: Context, file: File, title: String, shape: PhotoShape): Boolean {
    val manager = context.getSystemService(PrintManager::class.java) ?: return false
    manager.print(title, PhotoPrintAdapter(context.applicationContext, file, title, shape.pages), PrintAttributes.Builder().setMediaSize(paperTurn(shape.width > shape.height)).build())
    return true
}

/** Il foglio da proporre per un'immagine: solo il verso, la carta la sceglie Android secondo il paese e la stampante. */
fun paperTurn(wide: Boolean): PrintAttributes.MediaSize = if (wide) PrintAttributes.MediaSize.UNKNOWN_LANDSCAPE else PrintAttributes.MediaSize.UNKNOWN_PORTRAIT

/** Un foglio di [width] × [height] millesimi di pollice, coi margini che la stampante non sa coprire. */
class PrintSheet(private val width: Int, private val height: Int, left: Int = 0, top: Int = 0, right: Int = 0, bottom: Int = 0) {
    // mezzo pollice, o meno sulla carta piccola; uguali dalle due parti, così l'immagine resta al centro
    private val usual = minOf(500, minOf(width, height) / 12)
    private val across = width - 2 * maxOf(usual, left, right)
    private val down = height - 2 * maxOf(usual, top, bottom)

    /** Quanti punti servono al lato lungo dell'immagine per stamparla a 300 per pollice. */
    val longest = (maxOf(across, down) * 3 / 10).coerceAtLeast(1)

    /** Dove va un'immagine: intera e al centro; una piccola non si ingrandisce oltre un punto per pixel. */
    fun place(imageWidth: Int, imageHeight: Int): PhotoPlace {
        fun points(mils: Int) = mils * 72f / 1000
        val scale = minOf(points(across) / imageWidth, points(down) / imageHeight, 1f)
        val (w, h) = imageWidth * scale to imageHeight * scale
        return PhotoPlace(points(width), points(height), (points(width) - w) / 2, (points(height) - h) / 2, w, h)
    }

    companion object {
        fun of(look: PrintAttributes): PrintSheet {
            val asked = look.mediaSize
            // quelle senza misura dicono solo il verso
            val size = when {
                asked == null || asked == PrintAttributes.MediaSize.UNKNOWN_PORTRAIT -> PrintAttributes.MediaSize.ISO_A4
                asked == PrintAttributes.MediaSize.UNKNOWN_LANDSCAPE -> PrintAttributes.MediaSize.ISO_A4.asLandscape()
                else -> asked
            }
            val edge = look.minMargins ?: PrintAttributes.Margins.NO_MARGINS
            return PrintSheet(size.widthMils, size.heightMils, edge.leftMils, edge.topMils, edge.rightMils, edge.bottomMils)
        }
    }
}

/** Fa il PDF di una foto sul foglio scelto nella finestra di stampa, una pagina per ogni pagina del file: solo quelle chieste, una alla volta in memoria. */
class PhotoPrintAdapter(private val context: Context, private val file: File, private val title: String, private val pages: Int) : PrintDocumentAdapter() {
    // uno solo: cambiando carta il foglio nuovo aspetta che quello vecchio si sia fermato, invece di tenere in memoria due foto
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var finished = false
    private var sheet: PrintSheet? = null

    override fun onLayout(old: PrintAttributes?, new: PrintAttributes, cancel: CancellationSignal, callback: LayoutResultCallback, extras: Bundle?) {
        if (cancel.isCanceled) return callback.onLayoutCancelled()
        sheet = PrintSheet.of(new)
        callback.onLayoutFinished(PrintDocumentInfo.Builder("$title.pdf").setContentType(PrintDocumentInfo.CONTENT_TYPE_PHOTO).setPageCount(pages).build(), old != new)
    }

    override fun onWrite(ranges: Array<out PageRange>, target: ParcelFileDescriptor, cancel: CancellationSignal, callback: WriteResultCallback) {
        val sheet = sheet ?: return callback.onWriteFailed(null)
        worker.execute {
            fun stopped() = finished || cancel.isCanceled
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(target).use { out ->
                    write((0 until pages).filter { p -> ranges.any { p in it.start..it.end } }, sheet, { if (stopped()) throw CancellationException() }, out)
                }
                callback.onWriteFinished(ranges)
            } catch (e: CancellationException) {
                callback.onWriteCancelled()
            } catch (e: OutOfMemoryError) {
                callback.onWriteFailed(tr(R.string.photo_too_large_memory))
            } catch (e: Exception) {
                if (stopped()) callback.onWriteCancelled() else callback.onWriteFailed((e as? PhotoException)?.message ?: tr(R.string.edit_pdf_failed))
            }
        }
    }

    private fun write(wanted: List<Int>, sheet: PrintSheet, check: () -> Unit, out: OutputStream) {
        val folder = File(context.cacheDir, "print/${UUID.randomUUID()}")
        var problem: PhotoException? = null
        try {
            check()
            folder.mkdirs()
            val pdf = File(folder, "photo.pdf")
            var next = 0
            PhotoPdf.write(wanted.map { PhotoPage(file) }, pdf, folder, {
                val jpeg = try {
                    PhotoConverter.jpeg(file, wanted[next++], sheet.longest, QUALITY, minOf(PhotoConverter.points(context), Job.MAX_PIXELS.toLong()))
                } catch (e: PhotoException) {
                    problem = e
                    throw e
                }
                PhotoPdf.Sheet(jpeg, at = sheet.place(jpeg.width, jpeg.height))
            }) { check() }
            pdf.inputStream().use { it.copyTo(out) }
            check()
        } catch (e: Exception) {
            throw problem ?: e
        } finally {
            folder.deleteRecursively()
        }
    }

    override fun onFinish() {
        finished = true
        worker.shutdown()
    }

    private companion object {
        const val QUALITY = 92
    }
}
