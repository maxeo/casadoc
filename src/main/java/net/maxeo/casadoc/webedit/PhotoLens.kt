package net.maxeo.casadoc.webedit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.Paint
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.photoedit.PhotoFiles
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.gl.Compositor
import net.maxeo.casadoc.photoedit.gl.Egl
import net.maxeo.casadoc.photoedit.gl.View
import net.maxeo.casadoc.retouch.Box
import net.maxeo.casadoc.retouch.RetouchPhoto
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.IntBuffer
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Le immagini a livelli come le vede il browser: disegnate senza schermo e compresse. Un thread solo per tutte le sessioni, e la memoria della scheda grafica
 * di una per volta: con foto da 50 milioni di punti due insieme non ci starebbero. Chi chiede più in fretta di così vede l'ultima cosa chiesta.
 */
class PhotoLens {
    /** Che cosa si guarda: la zona [box] dell'immagine (null tutta), col lato lungo al più di [side]. */
    class Look(val project: PhotoProject, val store: PixelStore, val box: Box?, val side: Int, val quality: Int)

    class Shot(val bytes: ByteArray, val width: Int, val height: Int, val box: Box)

    private val hand = Executors.newSingleThreadExecutor { Thread(it, "browser-photo").apply { isDaemon = true } }
    private val wishes = HashMap<Any, () -> Unit>()
    private var egl: Egl? = null
    private var compositor: Compositor? = null
    private var drawing: PixelStore? = null
    private var pixels = ByteBuffer.allocateDirect(0)

    /** Appena può disegna [look] e lo passa a [done], sul suo thread; quello che [owner] aveva chiesto e non è cominciato si salta. */
    fun ask(owner: Any, look: Look, done: (Shot) -> Unit) {
        val first = synchronized(wishes) { wishes.put(owner) { draw(look, done) } == null }
        if (first) hand.execute { synchronized(wishes) { wishes.remove(owner) }?.invoke() }
    }

    /** Disegna [look] e lo dà a [use], aspettando il proprio turno: con la grafica già pronta è molto più svelto che da capo. Null se [alive] dice di no. Bloccante. */
    fun <T> now(look: Look, alive: () -> Boolean, use: (Bitmap) -> T): T? = try {
        hand.submit(Callable {
            fun once() = if (alive()) use(drawn(look).first) else null
            try {
                once()
            } catch (e: Exception) {
                failed(e)
                once()
            } catch (e: OutOfMemoryError) {
                failed(IOException(e.toString()))
                once()
            }
        }).get()
    } catch (e: ExecutionException) {
        throw IOException(e.cause)
    }

    /** [store] non si usa più: si lascia la memoria che occupava. Torna quando è fatto. */
    fun leave(owner: Any, store: PixelStore) {
        synchronized(wishes) { if (owner in wishes) wishes[owner] = {} }
        hand.submit { if (drawing === store) drop() }.get()
    }

    private fun drop() {
        runCatching { compositor?.close() }
        runCatching { egl?.close() }
        compositor = null
        egl = null
        drawing = null
        pixels = ByteBuffer.allocateDirect(0)
    }

    private fun draw(l: Look, done: (Shot) -> Unit) {
        // un intoppo può passare: se manca la memoria per un momento si rifà da capo, una volta
        for (attempt in 0..1) try {
            return done(shoot(l))
        } catch (e: Exception) {
            failed(e)
        } catch (e: OutOfMemoryError) {
            failed(IOException(e.toString()))
        }
    }

    private fun failed(e: Exception) {
        AppLog.error("CasadocPhoto", LogEvent.FILE_IO, e)
        drop()
    }

    private fun shoot(l: Look): Shot {
        val (b, box) = drawn(l)
        return Shot(packed(b, l.quality), b.width, b.height, box)
    }

    /** L'immagine [b] in JPEG; dov'è trasparente si vedono gli scacchi. */
    fun packed(b: Bitmap, quality: Int): ByteArray = ByteArrayOutputStream(1 shl 18).also { (if (b.hasAlpha()) checked(b) else b).compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()

    private fun drawn(l: Look): Pair<Bitmap, Box> {
        if (drawing !== l.store) {
            drop()
            egl = Egl()
            compositor = Compositor(l.store)
            drawing = l.store
        }
        val c = checkNotNull(compositor)
        val p = l.project
        val box = within(p, l.box)
        val (wide, high) = maxOf(1.0, box.right - box.left) to maxOf(1.0, box.bottom - box.top)
        // mai più grande del vero: a ingrandire ci pensa il browser
        val zoom = minOf(1.0, l.side / maxOf(wide, high))
        val (whole, tall) = (p.width * zoom).roundToInt().coerceAtLeast(1) to (p.height * zoom).roundToInt().coerceAtLeast(1)
        val x = floor(box.left * zoom).toInt().coerceIn(0, whole - 1)
        val y = floor(box.top * zoom).toInt().coerceIn(0, tall - 1)
        val w = (ceil(box.right * zoom - 1e-6).toInt().coerceIn(x + 1, whole) - x).coerceAtMost(l.side)
        val h = (ceil(box.bottom * zoom - 1e-6).toInt().coerceIn(y + 1, tall) - y).coerceAtMost(l.side)
        // intorno serve un po' di più, per gli effetti che guardano i vicini
        val margin = ceil(Compositor.reach(p) * zoom).toInt().coerceAtMost(600)
        val (left, top) = maxOf(0, x - margin) to maxOf(0, y - margin)
        val drawn = c.render(p, View(minOf(whole, x + w + margin) - left, minOf(tall, y + h + margin) - top, zoom, left.toDouble(), top.toDouble()))
        if (pixels.capacity() < w * h * 4) pixels = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        pixels.clear().limit(w * h * 4)
        val clear = PhotoFiles.holed(p)
        try {
            c.read(drawn, x - left, y - top, w, h, left, top, pixels, if (clear) null else 0xffffff)
        } finally {
            c.release(drawn)
        }
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888, clear, ColorSpace.get(if (p.wide) ColorSpace.Named.DISPLAY_P3 else ColorSpace.Named.SRGB))
        pixels.rewind()
        if (!clear) b.copyPixelsFromBuffer(pixels) else {
            val all = IntArray(w * h)
            pixels.asIntBuffer().get(all)
            RetouchPhoto.multiply(all)
            b.copyPixelsFromBuffer(IntBuffer.wrap(all))
        }
        return b to Box(x / zoom, y / zoom, (x + w) / zoom, (y + h) / zoom)
    }

    /** Un JPEG non ha trasparenza: sotto si vedono gli stessi scacchi dell'app. */
    private fun checked(b: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888, false, b.colorSpace!!)
        val canvas = Canvas(out)
        canvas.drawColor(0xff8f8f8f.toInt())
        val paint = Paint().apply { color = 0xffb8b8b8.toInt() }
        for (y in 0..b.height / CHECK) for (x in 0..b.width / CHECK) if ((x + y) % 2 == 0) canvas.drawRect((x * CHECK).toFloat(), (y * CHECK).toFloat(), ((x + 1) * CHECK).toFloat(), ((y + 1) * CHECK).toFloat(), paint)
        canvas.drawBitmap(b, 0f, 0f, null)
        return out
    }

    companion object {
        private const val CHECK = 16

        /** La parte di [asked] che sta nell'immagine; null è tutta. */
        internal fun within(p: PhotoProject, asked: Box?): Box = (asked ?: p.box).let { b ->
            val (left, top) = b.left.coerceIn(0.0, p.width - 1.0) to b.top.coerceIn(0.0, p.height - 1.0)
            Box(left, top, b.right.coerceIn(left + 1, p.width.toDouble()), b.bottom.coerceIn(top + 1, p.height.toDouble()))
        }
    }
}
