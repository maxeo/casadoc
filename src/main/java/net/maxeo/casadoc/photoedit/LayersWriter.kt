package net.maxeo.casadoc.photoedit

import net.maxeo.casadoc.photoedit.gl.Drawing
import net.maxeo.casadoc.photoedit.psd.PsdPlan
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.PngWriter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** Quello che hanno in comune i formati a livelli degli altri programmi, oltre al PSD: che cosa si scrive di ogni livello, e i suoi punti. */
internal abstract class LayersWriter(protected val store: PixelStore, protected val drawing: Drawing, protected val folder: File) {
    /** Una zona dell'immagine, di punti interi. */
    protected class Area(val left: Int, val top: Int, val width: Int, val height: Int) {
        val empty get() = width <= 0 || height <= 0
    }

    protected lateinit var p: PhotoProject
    protected lateinit var made: PixelStore
    private lateinit var plan: PsdPlan

    /** Dove rileggere i punti di un livello che nel file sono uguali ai nostri. */
    protected val places = LinkedHashMap<String, net.maxeo.casadoc.format.JsonObject>()

    /** Una regolazione detta con quelle del formato; null se non si può. */
    protected abstract fun native(a: Adjustment): List<Adjustment>?

    /** Il formato ha la fusione «luce lineare», che serve alla grana. */
    protected open val adds get() = true

    /** Scrive [layers] in [target], coi nostri dati in fondo; [temporary] è una cartella di passaggio, che poi si butta. */
    protected abstract fun write(target: File, layers: List<Layer>, temporary: File, progress: (Float) -> Unit)

    /** [progress] va da 0 a 1; può fermare tutto con un'eccezione. */
    fun write(project: PhotoProject, target: File, progress: (Float) -> Unit = {}) {
        p = project
        val temporary = File(folder, "livelli-${System.nanoTime()}")
        if (!temporary.mkdirs()) throw IOException("cartella di passaggio")
        try {
            PixelStore(temporary).use { m ->
                made = m
                plan = PsdPlan(p, drawing, m, ::native, adds)
                store.lending(m) {
                    val layers = plan.layers()
                    progress(0.2f)
                    write(target, layers, temporary) { progress(0.2f + it * 0.7f) }
                }
                progress(1f)
            }
        } finally {
            temporary.deleteRecursively()
        }
    }

    protected fun from(r: PixelRef) = if (plan.isMade(r) || r.name in baked) made else store
    protected val baked = HashSet<String>()

    /** I punti del livello si scrivono come sono; se no si disegnano al loro posto. */
    protected fun direct(c: Picture) = c.place.exact && maxOf(c.pixels.width, c.pixels.height) <= PhotoProject.LONGEST

    protected fun area(c: Picture): Area {
        if (direct(c)) return Area(c.place.c.roundToInt(), c.place.f.roundToInt(), c.pixels.width, c.pixels.height)
        val b = c.place.around(c.pixels.box)
        val (l, t) = floor(b.left).toInt().coerceAtLeast(0) to floor(b.top).toInt().coerceAtLeast(0)
        return Area(l, t, ceil(b.right).toInt().coerceAtMost(p.width) - l, ceil(b.bottom).toInt().coerceAtMost(p.height) - t)
    }

    /** La parte di [a] dove c'è qualcosa: un disegno è grande come tutta la foto, ma quasi vuoto. */
    protected fun trimmed(c: Picture, a: Area): Area {
        if (!direct(c)) return a
        val (x, y) = from(c.pixels).file(c.pixels.name).drawn() ?: return Area(a.left, a.top, 0, 0)
        val s = PixelFile.SIDE
        val (l, t) = x.first * s to y.first * s
        return Area(a.left + l, a.top + t, minOf(a.width, (x.last + 1) * s) - l, minOf(a.height, (y.last + 1) * s) - t)
    }

    /** I punti di [c] nella sua [area], o in una parte, a strisce di al più [high] righe. */
    protected fun strips(c: Picture, a: Area, high: Int, rows: (IntArray, Int) -> Unit) {
        if (direct(c)) {
            val into = IntArray(a.width * minOf(high, a.height))
            for (top in 0 until a.height step high) minOf(high, a.height - top).let { n ->
                from(c.pixels).read(c.pixels, 0, a.left - c.place.c.roundToInt(), a.top - c.place.f.roundToInt() + top, a.width, n, into)
                rows(into, n)
            }
        } else drawing.strips(Edits.canvas(p.copy(layers = listOf(Layer("one", "", c)), selection = null), a.width, a.height, Affine.move(-a.left.toDouble(), -a.top.toDouble()))) { pixels, count, _ -> rows(pixels, count) }
    }

    /** Come si vedono [layers] da soli, in un'immagine sola. */
    protected fun baked(layers: List<Layer>): PixelRef = made.create(p.width, p.height).use { w ->
        drawing.strips(p.copy(layers = layers, selection = null)) { pixels, count, _ -> w.rows(pixels, count) }
        w.finish()
    }.also { baked += it.name }

    protected fun png(out: OutputStream, w: Int, h: Int, profile: ByteArray?, rows: ((IntArray, Int) -> Unit) -> Unit) = PngWriter(out, w, h, true, null, profile, 3).run {
        rows { pixels, count -> rows(pixels, count) }
        finish()
    }

    /** L'immagine intera col lato lungo di [side] punti. */
    protected fun small(side: Int, profile: ByteArray?): ByteArray {
        val s = minOf(1.0, side.toDouble() / maxOf(p.width, p.height))
        val (w, h) = (p.width * s).roundToInt().coerceAtLeast(1) to (p.height * s).roundToInt().coerceAtLeast(1)
        return ByteArrayOutputStream().also { out -> png(out, w, h, profile) { rows -> drawing.strips(Edits.resize(p, w, h)) { pixels, count, _ -> rows(pixels, count) } } }.toByteArray()
    }
}
