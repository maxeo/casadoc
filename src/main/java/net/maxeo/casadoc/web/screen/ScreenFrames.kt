package net.maxeo.casadoc.web.screen

import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import java.io.ByteArrayOutputStream
import java.nio.IntBuffer
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Un pezzo di schermo già compresso: le righe da [y] in poi. */
internal class Frame(val y: Int, val jpeg: ByteArray)

/**
 * Le immagini dello schermo virtuale. Si comprimono solo le righe cambiate, e solo quando chi guarda ha finito quelle di prima: se la rete è lenta si
 * saltano fotogrammi, non si accumula ritardo. Fermo da un po', quello che si è mosso si rimanda più nitido.
 */
internal class ScreenFrames(val width: Int, val height: Int) : AutoCloseable {
    // per primi: se la memoria non basta non resta niente da chiudere
    private var now = IntArray(width * height)
    private var before = IntArray(width * height)
    private val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
    private val thread = try {
        HandlerThread("screen-frames").also { it.start() }
    } catch (e: Throwable) {
        reader.close()
        throw e
    }
    val surface = reader.surface!!
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private var drawn = 0L
    private var taken = 0L
    private var hurried = false
    @Volatile var closed = false
        private set

    /** Chi chiude aspetta chi sta copiando: chiudere libera la memoria dell'immagine, e leggerla ancora fa morire l'app. */
    private val reading = Any()

    private var first = true
    // le righe mandate in fretta e non ancora rimandate bene
    private var rough: IntRange? = null
    private val out = ByteArrayOutputStream(1 shl 19)

    init {
        reader.setOnImageAvailableListener({ lock.withLock { drawn++; changed.signalAll() } }, Handler(thread.looper))
    }

    fun wake() = lock.withLock { changed.signalAll() }

    /** C'è altro da dire a chi guarda: [next] risponde subito, anche senza un'immagine. */
    fun hurry() = lock.withLock { hurried = true; changed.signalAll() }

    /** Tutto da capo, per chi si collega adesso. */
    fun again() = lock.withLock { first = true; taken = -1; changed.signalAll() }

    /** La prossima immagine da mandare; null se in [wait] millisecondi non è cambiato niente, se [ready] dice di aspettare o dopo [hurry]. */
    fun next(wait: Long, ready: () -> Boolean): Frame? {
        val still = lock.withLock {
            var left = TimeUnit.MILLISECONDS.toNanos(wait)
            while (!closed && !hurried && left > 0 && (drawn == taken || !ready())) left = changed.awaitNanos(left)
            if (closed || hurried) {
                hurried = false
                return null
            }
            if (!ready()) return null
            (drawn == taken).also { taken = drawn }
        }
        // chiudendo o girando lo schermo l'immagine sparisce: non è uno sbaglio, non ce n'è più bisogno
        return synchronized(reading) { if (closed) null else if (still) refine() else fresh() }
    }

    private fun fresh(): Frame? {
        if (!copy() && !first || closed) return null
        val rows = if (first) 0 until height else rows() ?: return null
        first = false
        rough = rough?.let { minOf(it.first, rows.first)..maxOf(it.last, rows.last) } ?: rows
        return Frame(rows.first, compress(rows, FAST))
    }

    private fun refine(): Frame? {
        val rows = rough ?: return null
        rough = null
        return Frame(rows.first, compress(rows, FINE))
    }

    private fun copy(): Boolean {
        val image = reader.acquireLatestImage() ?: return false
        image.use {
            val p = it.planes[0]
            val ints: IntBuffer = p.buffer.asIntBuffer()
            val row = p.rowStride / 4
            val t = before
            before = now
            now = t
            if (row == width) ints.get(now, 0, minOf(now.size, ints.remaining()))
            else for (y in 0 until height) {
                ints.position(y * row)
                ints.get(now, y * width, width)
            }
        }
        return true
    }

    private fun same(y: Int): Boolean {
        val a = now
        val b = before
        for (i in y * width until (y + 1) * width) if (a[i] != b[i]) return false
        return true
    }

    private fun rows(): IntRange? {
        var top = 0
        while (top < height && same(top)) top++
        if (top == height) return null
        var bottom = height - 1
        while (bottom > top && same(bottom)) bottom--
        // a blocchi di sedici: dove due pezzi si toccano la compressione non lascia righe
        return top / 16 * 16..minOf(height - 1, bottom / 16 * 16 + 15)
    }

    private fun bitmap(rows: IntRange): Bitmap {
        val h = rows.count()
        val b = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888)
        // gli interi letti dal buffer hanno i byte nell'ordine del bitmap: si copiano come stanno
        b.copyPixelsFromBuffer(IntBuffer.wrap(now, rows.first * width, h * width))
        return b
    }

    private fun compress(rows: IntRange, quality: Int): ByteArray {
        val b = bitmap(rows)
        out.reset()
        b.compress(Bitmap.CompressFormat.JPEG, quality, out)
        b.recycle()
        return out.toByteArray()
    }

    override fun close() {
        lock.withLock { closed = true; changed.signalAll() }
        synchronized(reading) {
            reader.close()
            // venti megabyte: qualcosa di Android può ricordarsi della finestra chiusa ancora per un po'
            now = IntArray(0)
            before = now
        }
        thread.quitSafely()
    }

    private companion object {
        const val FAST = 75
        const val FINE = 95
    }
}
