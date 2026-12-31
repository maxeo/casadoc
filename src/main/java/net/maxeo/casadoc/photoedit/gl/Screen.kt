package net.maxeo.casadoc.photoedit.gl

import android.graphics.Bitmap
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.PixelStore
import java.io.Closeable
import java.util.concurrent.Executors
import kotlin.math.ceil
import kotlin.math.floor

/** Come si guarda l'immagine sullo schermo: [zoom] punti dello schermo per ogni suo punto, a partire da ([x], [y]). */
data class Sight(val zoom: Float, val x: Float, val y: Float)

/** L'anteprima: disegna sul suo thread l'ultima cosa che le si chiede, e salta quelle in mezzo. */
class Screen(private val store: PixelStore, private val drawn: () -> Unit = {}, private val failed: (Throwable) -> Unit) : Closeable {
    private class Wish(val project: PhotoProject, val sight: Sight)

    private val thread = HandlerThread("photo-screen").apply { start() }
    private val hand = Handler(thread.looper)
    private val reader = Executors.newSingleThreadExecutor()
    private var egl: Egl? = null
    private var compositor: Compositor? = null
    private var width = 0
    private var height = 0

    /** Quante volte di fila non si è riusciti a disegnare [stuck]. */
    private var failures = 0
    private var stuck: PhotoProject? = null
    private var told = false
    private var resized = false
    private var first = true
    private var shown: Any? = null

    @Volatile private var wish: Wish? = null
    @Volatile private var closed = false

    /** Quanto ci è voluto a disegnare l'ultima volta, in millesimi di secondo. */
    @Volatile var spent = 0f
        private set

    private val draw = Runnable { guarded { paint() } }

    /**
     * Un intoppo può passare: Android toglie la memoria video a chi non è davanti, o per un momento ne manca. Si rifà tutto da capo e si riprova; dopo
     * [TRIES] volte lo si dice, e si aspetta che cambi qualcosa: un'altra immagine, o lo schermo.
     */
    private fun guarded(block: () -> Unit) {
        if (closed) return
        try {
            block()
        } catch (e: Throwable) {
            if (e !is Exception && e !is OutOfMemoryError) throw e
            AppLog.error("CasadocPhoto", LogEvent.FILE_IO, e as? Exception ?: java.io.IOException(e.toString()))
            dropAll()
            stuck = wish?.project
            if (++failures < TRIES) hand.postDelayed(draw, 100L * failures)
            else if (!told) {
                told = true
                Handler(Looper.getMainLooper()).post { failed(e) }
            }
        }
    }

    private fun dropAll() {
        runCatching { compositor?.close() }
        runCatching { egl?.close() }
        compositor = null
        egl = null
    }

    /** Pronto a disegnare su [shown]; quello che manca si rifà. */
    private fun ready(): Boolean {
        if (shown == null) return false
        if (egl == null) egl = Egl().also { it.show(shown) }
        if (compositor == null) compositor = Compositor(store, Reading())
        return egl?.visible == true
    }

    /** Legge i punti su un altro thread; se intanto il disegno si è rifatto, quelli chiesti prima non servono. */
    private inner class Reading : Fetch {
        override fun run(read: () -> IntArray, then: (IntArray) -> Unit): Boolean {
            val asking = compositor
            if (!closed) reader.execute {
                val pixels = runCatching(read).getOrNull() ?: return@execute
                hand.post {
                    if (asking === compositor) guarded { then(pixels) }
                    again()
                }
            }
            return false
        }
    }

    fun show(project: PhotoProject, sight: Sight) {
        wish = Wish(project, sight)
        again()
    }

    private fun again() {
        hand.removeCallbacks(draw)
        hand.post(draw)
    }

    /** [old] se ne va: si torna solo dopo averlo lasciato. */
    fun leave(old: Any) = surface(null, 0, 0, old)

    /** Lo schermo su cui disegnare; null: nessuno. Con [old] solo se è ancora quello: girando il telefono quello nuovo può arrivare prima. */
    fun surface(surface: Any?, w: Int, h: Int, old: Any? = null) {
        val done = java.util.concurrent.CountDownLatch(1)
        val job = Runnable {
            try {
                if (old != null && old !== shown) return@Runnable
                val same = surface != null && surface === shown && egl?.visible == true
                shown = surface
                width = w
                height = h
                failures = 0
                if (same) {
                    // cambia solo la misura, come trascinando il pannello: la superficie resta, e delle misure in mezzo si disegna l'ultima
                    resized = true
                    again()
                    return@Runnable
                }
                guarded {
                    egl?.show(surface)
                    if (surface != null) {
                        paint()
                        // il primo disegno dopo un cambio di misura può avere ancora quella vecchia
                        again()
                    }
                }
            } finally {
                done.countDown()
            }
        }
        if (!hand.post(job)) return
        if (surface == null) done.await(2, java.util.concurrent.TimeUnit.SECONDS)
    }

    private fun paint() {
        val w = wish ?: return
        if (width <= 0 || height <= 0) return
        if (failures >= TRIES) {
            if (w.project === stuck) return
            failures = 0
        }
        if (!ready()) return
        val e = egl ?: return
        val c = compositor ?: return
        val start = System.nanoTime()
        val p = w.project
        val s = w.sight
        // i punti dello schermo che servono, più quelli intorno per gli effetti che guardano i vicini
        val margin = ceil(Compositor.reach(p) * s.zoom).toInt().coerceAtMost(600)
        val (ox, oy) = floor(s.x).toInt() to floor(s.y).toInt()
        val left = (-ox - margin).coerceAtLeast(0)
        val top = (-oy - margin).coerceAtLeast(0)
        // l'ultimo punto coperto a metà resta fuori: non si mostra, e lo sfocato ne spanderebbe la trasparenza verso l'interno
        val right = minOf(covered(p.width, s.zoom).toInt(), width - ox + margin)
        val bottom = minOf(covered(p.height, s.zoom).toInt(), height - oy + margin)
        if (right <= left || bottom <= top) return
        val drawn = c.render(p, View(right - left, bottom - top, s.zoom.toDouble(), left.toDouble(), top.toDouble()))
        c.show(drawn, width, height, ox + left, oy + top, floatArrayOf(ox.toFloat(), oy.toFloat(), ox + covered(p.width, s.zoom), oy + covered(p.height, s.zoom)), p.wide, CHECK)
        c.release(drawn)
        // una superficie che non risponde più si rifà
        if (!e.swap()) e.show(shown)
        if (resized) {
            // il primo disegno dopo un cambio di misura può avere ancora quella vecchia
            resized = false
            again()
        }
        failures = 0
        stuck = null
        told = false
        spent = (System.nanoTime() - start) / 1e6f
        if (first) {
            first = false
            Handler(Looper.getMainLooper()).post(this.drawn)
        }
    }

    /** Un'immagine piccola di [p] fatta qui, da consegnare a [done] sul thread principale. */
    fun small(p: PhotoProject, side: Int, done: (Bitmap?) -> Unit) {
        if (closed) return
        reader.execute {
            val b = runCatching { Painter(store).use { it.small(p, side) } }.getOrNull()
            Handler(Looper.getMainLooper()).post { if (!closed) done(b) }
        }
    }

    override fun close() {
        closed = true
        reader.shutdown()
        hand.post {
            dropAll()
            thread.quitSafely()
        }
    }

    private companion object {
        const val CHECK = 24f
        const val TRIES = 4

        /** I punti dello schermo coperti per intero: in quello dopo, preso a metà, si vedrebbero gli scacchi. */
        fun covered(size: Int, zoom: Float) = floor(size * zoom + 0.01f).coerceAtLeast(1f)
    }
}
