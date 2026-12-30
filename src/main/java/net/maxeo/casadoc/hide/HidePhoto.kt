package net.maxeo.casadoc.hide

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.Rect
import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.head
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.photo.PhotoRegion
import net.maxeo.casadoc.photo.Photos
import net.maxeo.casadoc.photo.decode.RawPreview
import net.maxeo.casadoc.retouch.JpegWriter
import net.maxeo.casadoc.retouch.PngWriter
import net.maxeo.casadoc.retouch.RetouchPhoto
import java.io.Closeable
import java.io.OutputStream
import java.nio.IntBuffer
import kotlin.math.max
import kotlin.math.min

/**
 * Una foto di cui nascondere dei dati, anche della Cassaforte: si legge dal suo contenuto e non scrive niente sul disco. [width] × [height] sono i
 * punti veri, già raddrizzati, [preview] la stessa più piccola.
 */
class HidePhoto private constructor(val width: Int, val height: Int, val preview: Bitmap, private val space: ColorSpace, lossy: Boolean,
                                    private val region: PhotoRegion?, private val whole: Bitmap?) : Closeable {
    private val alpha = preview.hasAlpha()
    private val jpeg = lossy && !alpha && max(width, height) <= 0xffff
    val extension get() = if (jpeg) "jpg" else "png"
    val mime get() = if (jpeg) "image/jpeg" else "image/png"

    /** Quanto può pesare al massimo la copia. */
    val weight get() = width.toLong() * height * (if (jpeg) 1 else 3) + 200_000

    private val small = IntArray(preview.width * preview.height).also { preview.copyPixelsToBuffer(IntBuffer.wrap(it)) }

    /** Le zone [zones] coperte alla maniera [style]. */
    fun covering(zones: List<Zone>, style: CoverStyle) = Covering(zones, style, width, height, preview.width, preview.height) { x, y -> small[y * preview.width + x] }

    /** L'anteprima come sarà la copia. */
    fun shown(covering: Covering): Bitmap {
        val pixels = small.copyOf()
        covering.rows(pixels, 0, preview.height, preview.width, preview.height)
        return Bitmap.createBitmap(preview.width, preview.height, Bitmap.Config.ARGB_8888, alpha, space).also { it.copyPixelsFromBuffer(IntBuffer.wrap(pixels)) }
    }

    /** Il pezzo [area] a grandezza piena. Chi lo riceve lo butta quando ha finito. */
    fun read(area: Rect): Bitmap {
        val b = if (whole != null) Bitmap.createBitmap(whole, area.left, area.top, area.width(), area.height()).let { if (it === whole) whole.copy(Bitmap.Config.ARGB_8888, false) else it }
        else region!!.read(area, 1, space) ?: throw FileProblem(RetouchPhoto.UNREADABLE)
        // se i punti non fossero quelli chiesti, le zone coprirebbero il posto sbagliato
        if (b.width != area.width() || b.height != area.height()) throw FileProblem(RetouchPhoto.UNREADABLE)
        return if (b.config == Bitmap.Config.ARGB_8888) b else b.copy(Bitmap.Config.ARGB_8888, false)
    }

    /** Il pezzo [area] ridotto di [sample] volte, una potenza di due, per guardarlo e basta. */
    fun look(area: Rect, sample: Int): Bitmap = if (whole != null) read(area).let { if (sample == 1) it else Bitmap.createScaledBitmap(it, max(1, it.width / sample), max(1, it.height / sample), true) }
        else region!!.read(area, sample, space) ?: throw FileProblem(RetouchPhoto.UNREADABLE)

    /**
     * Scrive in [out] la copia a grandezza piena, una striscia per volta. Ci vanno solo i punti, con le zone già coperte, e il profilo dei colori:
     * niente EXIF, posizione, miniatura, luci HDR, video o altro che stava nel file.
     */
    fun write(out: OutputStream, covering: Covering, progress: Progress) {
        val writer = covering.writer(if (jpeg) JpegWriter(out, width, height, null, RetouchPhoto.profile(space)) else PngWriter(out, width, height, alpha, null, RetouchPhoto.profile(space)))
        val high = (STRIP / width / 8 * 8).coerceIn(8, 1024)
        val pixels = IntArray(width * high)
        try {
            for (y in 0 until height step high) {
                progress.step(y.toLong(), height.toLong(), "")
                val count = min(high, height - y)
                val strip = read(Rect(0, y, width, y + count))
                strip.copyPixelsToBuffer(IntBuffer.wrap(pixels))
                strip.recycle()
                if (alpha) RetouchPhoto.divide(pixels, width * count)
                writer.rows(pixels, count)
            }
            writer.finish()
            progress.step(height.toLong(), height.toLong(), "")
        } catch (e: OutOfMemoryError) {
            throw FileProblem(RetouchPhoto.TOO_LARGE)
        }
    }

    override fun close() {
        region?.close()
    }

    companion object {
        /** Quanto è grande l'anteprima: di più che nel ritocco, perché ingrandendola si deve vedere se è rimasto scoperto qualcosa. */
        private const val PREVIEW = 2400
        private const val STRIP = 4_000_000
        private const val POINTS = 100_000_000L

        /** Apre [file], o dice perché non si può. */
        fun open(context: Context, file: Content): HidePhoto {
            if (FileTypes.extensionOf(file.name) in RawPreview.EXTENSIONS) throw FileProblem(UiText(R.string.retouch_raw))
            val photo = Photos.open(file, context)
            var done = false
            try {
                if (photo.drawable != null) throw FileProblem(UiText(R.string.retouch_animated))
                if (photo.pages > 1) throw FileProblem(UiText(R.string.retouch_many_pages))
                val space = RetouchPhoto.kept(photo.bitmap.colorSpace ?: ColorSpace.get(ColorSpace.Named.SRGB))
                val full = photo.bitmap.width == photo.width && photo.bitmap.height == photo.height
                val soft = if (photo.bitmap.config == Bitmap.Config.HARDWARE) photo.bitmap.copy(Bitmap.Config.ARGB_8888, false) else photo.bitmap
                val whole = if (photo.region != null) null else if (full) drawn(soft, photo.width, photo.height, space) else {
                    if (!RetouchPhoto.fits(context, photo.width, photo.height)) throw FileProblem(RetouchPhoto.TOO_LARGE)
                    val w = Photos.whole(file, context, 0, 0, POINTS)
                    if (w.reduced || w.bitmap.width != photo.width || w.bitmap.height != photo.height) throw FileProblem(RetouchPhoto.TOO_LARGE)
                    drawn(w.bitmap, photo.width, photo.height, space)
                }
                val scale = min(1f, PREVIEW.toFloat() / max(photo.width, photo.height))
                val preview = RetouchPhoto.drawn(soft, (photo.width * scale).toInt().coerceAtLeast(1), (photo.height * scale).toInt().coerceAtLeast(1), space)
                return HidePhoto(photo.width, photo.height, preview, space, lossy(file), photo.region, whole).also { done = true }
            } catch (e: OutOfMemoryError) {
                throw FileProblem(RetouchPhoto.TOO_LARGE)
            } finally {
                if (!done) photo.close()
            }
        }

        private fun drawn(b: Bitmap, width: Int, height: Int, space: ColorSpace) = if (b.config == Bitmap.Config.ARGB_8888 && b.colorSpace == space) b else RetouchPhoto.drawn(b, width, height, space)

        /** Un formato che perde già qualcosa: la copia può essere un JPEG. */
        private fun lossy(file: Content): Boolean {
            val head = file.head(16)
            fun has(at: Int, text: String) = head.size >= at + text.length && text.indices.all { head[at + it] == text[it].code.toByte() }
            return head.size > 2 && head[0] == 0xff.toByte() && head[1] == 0xd8.toByte() || has(4, "ftyp") || has(8, "WEBPVP8 ") || has(8, "WEBPVP8X")
        }
    }
}
