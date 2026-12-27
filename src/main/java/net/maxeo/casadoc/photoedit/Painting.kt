package net.maxeo.casadoc.photoedit

import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.Box
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Che cosa si sta facendo col dito su un livello; [from] è di quanto è lontano il posto da cui si copia. */
data class Job(
    val layer: String,
    /** Null: si dipinge la maschera, per far vedere ([reveal]) o nascondere. */
    val brush: Brush?, val strength: Float, val from: Spot? = null, val reveal: Boolean = false,
    /** Per dipingere: il colore, come i punti dell'immagine. */
    val color: Int = 0,
)

/**
 * Una pennellata mentre si fa. Si vede subito, su una maschera grande quanto quello che c'è sullo schermo ([seen], in punti dell'immagine): i punti
 * veri si cambiano dopo, coi [Brushes].
 */
class Painting(private val store: PixelStore, p: PhotoProject, val job: Job, seen: Box, val radius: Double, val hardness: Double) {
    private val step = max(1.0 / 4, max(seen.width, seen.height) / FINE)
    private val w = (seen.width / step).toInt().coerceAtLeast(1)
    private val h = (seen.height / step).toInt().coerceAtLeast(1)
    private val way = Affine.move(-seen.left, -seen.top).then(Affine.scale(1 / step))
    private val cover = IntArray(w * h)
    private val line = ArrayList<Spot>()
    private val small = ArrayList<Spot>()

    /** Dove la selezione lascia lavorare. */
    private val chosen = p.selection?.let { s -> store.maskRows(s.copy(place = s.place.then(way)), 0, 0, w, h) }

    /** La maschera com'era, per quello che se ne vede. */
    private val old = if (job.brush != null) null else p.find(job.layer)?.mask?.let { m -> store.maskRows(m.copy(place = m.place.then(way)), 0, 0, w, h) } ?: IntArray(w * h) { 255 }
    private val ink by lazy { store.loose(1, 1, intArrayOf(job.color), 4) }
    private var mask: Mask? = null

    // la maschera si rifà quando la si guarda: fra un fotogramma e l'altro possono arrivare molti punti
    private var fresh = false
    private val picture = p.find(job.layer)?.content as? Picture

    val stroke get() = Stroke(line.toList(), radius, hardness)

    fun add(at: Spot) {
        if (line.lastOrNull() == at) return
        line += at
        small += Spot(way.x(at.x, at.y), way.y(at.x, at.y))
        Stroke(small, radius / step, hardness).add(cover, 0, 0, w, h, small.size - 2)
        fresh = true
    }

    /** Tutta una zona in una volta: la toppa. */
    fun fill(area: Region) {
        area.moved(way).cover(cover, 0, 0, w, h)
        fresh = true
    }

    private fun shown() {
        fresh = false
        val k = job.strength
        val values = IntArray(w * h) { i ->
            val c = (cover[i] * k).let { if (chosen == null) it else it * chosen[i] / 255 }
            when {
                old != null -> (old[i] + ((if (job.reveal) 255 else 0) - old[i]) * c / 255).roundToInt()
                job.brush == Brush.ERASE -> 255 - c.roundToInt()
                else -> c.roundToInt()
            }
        }
        mask = Mask(store.loose(w, h, values), way.inverse(), if (job.brush == Brush.ERASE) 255 else 0)
    }

    /** [p] come si vede adesso; [from] per la toppa, che cambia posto mentre la si trascina. */
    fun show(p: PhotoProject, from: Spot? = job.from): PhotoProject {
        if (fresh) shown()
        val m = mask ?: return p
        return Edits.update(p, job.layer) { l ->
            if (job.brush == null) return@update l.copy(mask = m)
            fun over(content: Content) = listOf(Layer("${l.id}-over", "", content, clipped = true, mask = m))
            val over = when (job.brush) {
                Brush.ERASE -> emptyList()
                // un punto solo di colore, grande come l'immagine
                Brush.PAINT -> listOf(Layer("${l.id}-over", "", Picture(ink, Affine(p.width.toDouble(), 0.0, 0.0, 0.0, p.height.toDouble(), 0.0)), mask = m))
                Brush.DODGE -> over(Adjust(Brushes.dodge(1f)))
                Brush.BURN -> over(Adjust(Brushes.dodge(-1f)))
                Brush.BLUR -> over(Adjust(Blur(blurOf(radius * 0.29, p))))
                Brush.CLONE, Brush.PATCH -> if (from == null || picture == null) return@update l else over(picture.copy(place = picture.place.then(Affine.move(-from.x, -from.y))))
                // le macchie si vedono sparire quando si alza il dito
                Brush.HEAL -> return@update l
            }
            val inside = l.copy(id = "${l.id}-in", opacity = 1f, fill = 1f, blend = Blend.NORMAL, clipped = false, visible = true)
            l.copy(content = Group(listOf(inside) + over, through = false), mask = if (job.brush == Brush.ERASE) m else null)
        }
    }

    companion object {
        /** Punti della maschera sul lato lungo dello schermo. */
        private const val FINE = 960.0

        /** Il valore di [Blur] che sfoca di [sigma] punti: il contrario di [Effect.sigma]. */
        fun blurOf(sigma: Double, p: PhotoProject) = sqrt(max(0.0, sigma / min(p.width, p.height) - 0.0004) / 0.03).toFloat().coerceIn(0.01f, 1f)

        /** Fa davvero quello che dice [job] nella zona [cover]: dà [p] cambiata, o la stessa se non c'era niente da fare. */
        fun done(store: PixelStore, p: PhotoProject, job: Job, cover: Cover): PhotoProject {
            val l = p.find(job.layer) ?: return p
            val brushes = Brushes(store)
            if (job.brush == null) return Edits.update(p, l.id) { it.copy(mask = brushes.mask(l.mask, cover, if (job.reveal) 255 else 0, job.strength, p.selection, p.width to p.height)) }
            val c = l.content as? Picture ?: return p
            val ref = brushes.paint(c, cover, job.brush, job.strength, p.selection, job.from, job.color) ?: return p
            // ritoccato a mano, un testo o una forma non si può più ridisegnare
            return Edits.update(p, l.id) { it.copy(content = c.copy(pixels = ref, made = c.made?.takeIf { m -> m.art == Ink })) }
        }
    }
}
