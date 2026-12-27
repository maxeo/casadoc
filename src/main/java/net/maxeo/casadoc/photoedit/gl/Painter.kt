package net.maxeo.casadoc.photoedit.gl

import android.graphics.Bitmap
import android.graphics.ColorSpace
import net.maxeo.casadoc.photoedit.Edits
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.PixelRef
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.retouch.RetouchPhoto
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.IntBuffer
import kotlin.math.roundToInt

/** Chi sa disegnare un'immagine a livelli: nell'app [Painter], nelle prove sul computer una finta. */
interface Drawing {
    /** Tutta l'immagine a strisce dall'alto, o solo quelle con le righe [only]: [rows] riceve i punti, quante righe sono e da quale. */
    fun strips(p: PhotoProject, ground: Int? = null, only: IntRange? = null, rows: (IntArray, Int, Int) -> Unit)
}

/** Disegna immagini intere in memoria, a riquadri: si crea, si usa e si chiude sullo stesso thread. */
class Painter(private val store: PixelStore) : Drawing, Closeable {
    private val egl = Egl()
    private val compositor = Compositor(store)
    private var pixels: ByteBuffer = ByteBuffer.allocateDirect(0)

    /**
     * Tutta l'immagine a strisce dall'alto: [rows] riceve i punti e quante righe sono (a multipli di otto, tranne l'ultima volta), e se dice di no ci si
     * ferma. I riquadri sono più larghi di quello che si tiene quanto basta a chi guarda i vicini: le giunte non si vedono.
     */
    override fun strips(p: PhotoProject, ground: Int?, only: IntRange?, rows: (IntArray, Int, Int) -> Unit) {
        val margin = (Compositor.reach(p) + 63) / 64 * 64
        val most = minOf(compositor.largest, 4096)
        val side = ((most - 2 * margin) / 64 * 64).coerceIn(64, if (margin > 300) 2048 else 1024)
        val high = (STRIP / p.width / 64 * 64).coerceIn(64, side)
        val strip = IntArray(p.width * minOf(high, p.height))
        if (pixels.capacity() < side * high * 4) pixels = ByteBuffer.allocateDirect(side * high * 4).order(ByteOrder.nativeOrder())
        for (top in 0 until p.height step high) {
            val h = minOf(high, p.height - top)
            if (only != null && (top > only.last || top + h <= only.first)) continue
            for (left in 0 until p.width step side) {
                val w = minOf(side, p.width - left)
                val (x, y) = maxOf(0, left - margin) to maxOf(0, top - margin)
                val view = View(minOf(p.width, left + w + margin) - x, minOf(p.height, top + h + margin) - y, 1.0, x.toDouble(), y.toDouble())
                val drawn = compositor.render(p, view)
                pixels.clear()
                compositor.read(drawn, left - x, top - y, w, h, x, y, pixels, ground)
                compositor.release(drawn)
                val ints = pixels.asIntBuffer()
                for (r in 0 until h) {
                    ints.position(r * w)
                    ints.get(strip, r * p.width + left, w)
                }
            }
            rows(strip, h, top)
        }
    }

    /** L'immagine com'è adesso, in un livello solo. */
    fun flat(p: PhotoProject): PixelRef = store.create(p.width, p.height).use { w ->
        strips(p) { pixels, count, _ -> w.rows(pixels, count) }
        w.finish()
    }

    /** L'immagine col lato più lungo di [side] punti. */
    fun small(p: PhotoProject, side: Int, ground: Int? = null): Bitmap {
        val s = minOf(1.0, side.toDouble() / maxOf(p.width, p.height))
        val (w, h) = (p.width * s).roundToInt().coerceAtLeast(1) to (p.height * s).roundToInt().coerceAtLeast(1)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888, true, ColorSpace.get(if (p.wide) ColorSpace.Named.DISPLAY_P3 else ColorSpace.Named.SRGB))
        // così come sono: setPixels convertirebbe i colori
        val all = IntArray(w * h)
        strips(Edits.resize(p, w, h), ground) { pixels, count, top -> System.arraycopy(pixels, 0, all, top * w, w * count) }
        RetouchPhoto.multiply(all)
        b.copyPixelsFromBuffer(IntBuffer.wrap(all))
        return b
    }

    override fun close() {
        compositor.close()
        egl.close()
    }

    private companion object {
        const val STRIP = 4_000_000
    }
}
