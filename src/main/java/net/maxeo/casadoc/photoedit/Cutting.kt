package net.maxeo.casadoc.photoedit

import net.maxeo.casadoc.photoedit.gl.Drawing
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.vision.CutoutEngine
import net.maxeo.casadoc.vision.Dot
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Un tocco sulla foto: quello che c'è lì si tiene o si toglie. */
data class CutTap(val at: Dot, val keep: Boolean)

/**
 * I tocchi che hanno fatto una maschera, per poterne aggiungere un altro. [base] è quella che c'era prima del primo, sulla griglia: con [within] se ne
 * tiene solo quello che si tocca, se no ci si aggiunge. [values] è come viene dai soli tocchi, senza i pennelli.
 */
class Cut(val source: PhotoProject, val base: ByteArray?, val within: Boolean, val taps: List<CutTap>, val values: ByteArray)

/** Lo scontorno: dai tocchi alla maschera del livello, e quello che si vede dietro. La foto resta intera, e la maschera si corregge coi pennelli. */
object Cutting {
    /** Il lato più lungo della maschera: più fine di così il modello non vede, e i pennelli la rifanno a grandezza vera. */
    private const val LONGEST = 2048
    private const val SIDE = CutoutEngine.SIDE

    /** La grandezza a cui si riempie il posto del soggetto dietro allo sfocato. */
    private const val SMALL = 512
    const val BLUR = 0.6f

    enum class Behind { NOTHING, COLOR, PHOTO, BLUR }

    // lo sfondo si ritrova dal nome del suo livello, che resta nella bozza
    private const val BEHIND = "-behind."
    private fun prefix(id: String) = id + BEHIND

    /** Quello che questa parte ha messo dietro al livello [id]; i livelli dentro al gruppo hanno un pezzo in più. */
    fun behind(p: PhotoProject, id: String): Layer? = p.all.find { it.id.startsWith(prefix(id)) && '.' !in it.id.removePrefix(prefix(id)) }

    fun kind(l: Layer?) = when {
        l == null -> Behind.NOTHING
        l.content is Group -> Behind.BLUR
        l.id.substringAfterLast('.').startsWith("color") -> Behind.COLOR
        else -> Behind.PHOTO
    }

    fun colorOf(l: Layer?) = l?.id?.substringAfterLast(".color-", "")?.toIntOrNull(16)

    /** Il livello da scontornare: quello scelto, o quello a cui fa da sfondo; se non è un'immagine, la foto più in alto che si vede. */
    fun target(p: PhotoProject, selected: String?): Layer? = p.all.find { selected?.startsWith(prefix(it.id)) == true }
        ?: p.find(selected)?.takeIf { it.content is Picture }
        ?: p.all.lastOrNull { l -> l.content is Picture && l.content.made == null && Edits.shown(p, l.id) && BEHIND !in l.id }

    // ---------------------------------------------------------------- la maschera

    /** Il livello da solo e tutto intero, dov'è nell'immagine: finché questo non cambia, la foto è già stata guardata. */
    fun source(p: PhotoProject, l: Layer) = PhotoProject(p.width, p.height, listOf(Layer("", "", l.content)), p.wide)

    fun drawn(p: PhotoProject, w: Int, h: Int, drawing: Drawing): IntArray = IntArray(w * h).also { all ->
        drawing.strips(Edits.resize(p, w, h)) { pixels, count, top -> System.arraycopy(pixels, 0, all, top * w, count * w) }
    }

    fun grid(p: PhotoProject, side: Int = LONGEST): Pair<Int, Int> = min(1.0, side.toDouble() / max(p.width, p.height)).let { s ->
        (p.width * s).roundToInt().coerceAtLeast(1) to (p.height * s).roundToInt().coerceAtLeast(1)
    }

    /** I valori di [m] sulla griglia [w] × [h] di [p]. */
    fun rows(store: PixelStore, p: PhotoProject, m: Mask, w: Int, h: Int) =
        store.maskRows(m.copy(place = m.place.then(Affine(w.toDouble() / p.width, 0.0, 0.0, 0.0, h.toDouble() / p.height, 0.0))), 0, 0, w, h)

    fun mask(p: PhotoProject, ref: PixelRef) = Mask(ref, Affine(p.width.toDouble() / ref.width, 0.0, 0.0, 0.0, p.height.toDouble() / ref.height, 0.0))

    /**
     * La maschera col tocco [tap] in più, sulla griglia [w] × [h]. [now] è com'è adesso, [before] i tocchi da cui viene: dove da allora si è passato il
     * pennello conta il pennello. [thing] trova la cosa toccata, senza quello che c'è negli altri punti. Null se lì non c'è niente.
     */
    fun tapped(source: PhotoProject, w: Int, h: Int, now: IntArray?, before: Cut?, tap: CutTap, thing: (Dot, List<Dot>) -> FloatArray): Pair<IntArray, Cut>? {
        val taps = before?.taps.orEmpty() + tap
        val base = if (before != null) before.base else now?.bytes()
        // toccando quello che si vede si vuole solo quello, toccando altro lo si aggiunge
        val within = before?.within ?: (tap.keep && now != null && now[(tap.at.y * h).toInt().coerceIn(0, h - 1) * w + (tap.at.x * w).toInt().coerceIn(0, w - 1)] >= 128)
        val (keep, away) = taps.partition { it.keep }.let { (a, b) -> a.map { it.at } to b.map { it.at } }
        if (tap.keep && !found(thing(tap.at, away))) return null
        val next = if (keep.isEmpty()) IntArray(w * h) else fine(keep.map { thing(it, away) }.reduce { a, b -> FloatArray(a.size) { max(a[it], b[it]) } }, w, h)
        if (base != null) {
            for (i in next.indices) next[i] = base.at(i).let { if (within) min(next[i], it) else max(next[i], it) }
            if (!within) for (d in away) fine(thing(d, keep), w, h).let { m -> for (i in next.indices) next[i] = min(next[i], 255 - m[i]) }
        }
        val cut = Cut(source, base, within, taps, next.bytes())
        if (before == null || now == null) return next to cut
        val again = if (tap.keep) fine(thing(tap.at, away), w, h) else null
        for (i in next.indices) {
            val n = next[i]
            val old = before.values.at(i)
            val v = now[i]
            if (abs(v - old) <= CLOSE) continue
            next[i] = if (again != null && again[i] >= 128) max(v, again[i]) else if (n > old + CLOSE) max(v, n) else if (n < old - CLOSE) min(v, n) else v
        }
        return next to cut
    }

    /** Nella maschera [v] c'è una cosa: abbastanza grande, e quasi tutta piena. Toccando fra due soggetti il modello non sa scegliere e viene una nebbia. */
    private fun found(v: FloatArray): Boolean {
        val full = v.count { it > 0.8f }
        return full >= SIDE * SIDE / 5000 && full >= v.count { it > 0.2f } * SURE
    }

    /** Il soggetto al centro: se proprio nel mezzo non c'è niente si guarda lì intorno. Null se non si trova. */
    fun middle(thing: (Dot, List<Dot>) -> FloatArray): Dot? = MIDDLE.firstOrNull { found(thing(it, emptyList())) }

    private val MIDDLE = listOf(Dot(.5f, .5f), Dot(.5f, .35f), Dot(.5f, .65f), Dot(.35f, .5f), Dot(.65f, .5f))

    // dalle prove: anche una bicicletta coi raggi sta sopra 0,49, una nebbia sotto 0,28
    private const val SURE = 0.35f

    private const val CLOSE = 16
    private fun IntArray.bytes() = ByteArray(size) { this[it].toByte() }
    private fun ByteArray.at(i: Int) = this[i].toInt() and 255

    /** Dai [SIDE] × [SIDE] punti del modello alla griglia. Il bordo si stringe: gli aloni appena accennati spariscono, e dove è quasi pieno è pieno. */
    fun fine(v: FloatArray, w: Int, h: Int): IntArray {
        val out = IntArray(w * h)
        java.util.stream.IntStream.range(0, h).parallel().forEach { y ->
            val py = ((y + 0.5f) * SIDE / h - 0.5f).coerceIn(0f, SIDE - 1f)
            val y0 = min(floor(py).toInt(), SIDE - 2)
            val fy = py - y0
            for (x in 0 until w) {
                val px = ((x + 0.5f) * SIDE / w - 0.5f).coerceIn(0f, SIDE - 1f)
                val x0 = min(floor(px).toInt(), SIDE - 2)
                val fx = px - x0
                val i = y0 * SIDE + x0
                val a = (v[i] * (1 - fx) + v[i + 1] * fx) * (1 - fy) + (v[i + SIDE] * (1 - fx) + v[i + SIDE + 1] * fx) * fy
                out[y * w + x] = ((a - 0.3f) / 0.5f * 255).roundToInt().coerceIn(0, 255)
            }
        }
        return out
    }

    // ---------------------------------------------------------------- quello che c'è dietro

    /** [p] con [layer] dietro al livello [id], al posto di quello che c'era; null non ci lascia niente. */
    fun put(p: PhotoProject, id: String, layer: Layer?): PhotoProject {
        val bare = generateSequence(p) { q -> behind(q, id)?.let { b -> Edits.replace(q, b.id) { emptyList() } } }.last()
        if (layer == null) return bare
        // un livello agganciato si porta dietro quello a cui è agganciato
        val all = Edits.siblings(bare, id)
        val under = all.take(all.indexOfFirst { it.id == id } + 1).lastOrNull { !it.clipped } ?: all.first()
        return Edits.replace(bare, under.id) { listOf(layer, it) }
    }

    fun color(store: PixelStore, p: PhotoProject, id: String, name: String, color: Int): Layer {
        val points = IntArray(p.width * 64) { (color shr 16 and 255) or (color and 0xff00) or (color and 255 shl 16) or (255 shl 24) }
        val ref = store.create(p.width, p.height).use { w ->
            for (top in 0 until p.height step 64) w.rows(points, min(64, p.height - top))
            w.finish()
        }
        return Layer(prefix(id) + "color-%06x".format(color), name, Picture(ref))
    }

    /** L'altra foto riempie tutta l'immagine, tagliata dove avanza. */
    fun photo(p: PhotoProject, id: String, name: String, ref: PixelRef): Layer {
        val s = max(p.width.toDouble() / ref.width, p.height.toDouble() / ref.height)
        return Layer(prefix(id) + "photo", name, Picture(ref, Affine.scale(s).then(Affine.move((p.width - ref.width * s) / 2, (p.height - ref.height * s) / 2))))
    }

    /**
     * La stessa foto sfocata. Prima il posto del soggetto si riempie coi colori che ha intorno, se no sfocando gli resterebbe un alone. È un gruppo: la
     * foto intera, il riempimento, i colori agganciati alla foto e lo sfocato, che si regola come sempre.
     */
    fun blurred(store: PixelStore, p: PhotoProject, id: String, name: String, radius: Float, drawing: Drawing): Layer? {
        val l = p.find(id) ?: return null
        val own = prefix(id) + "blur"
        val all = Edits.siblings(p, id)
        val colors = all.drop(all.indexOfFirst { it.id == id } + 1).takeWhile { it.clipped }.filter { it.content is Adjust && it.visible }
        return Layer(own, name, Group(listOfNotNull(Layer("$own.photo", l.name, l.content), filled(store, p, l, "$own.fill", drawing)) +
            colors.mapIndexed { i, c -> c.copy(id = "$own.colors$i", clipped = false) } + Layer("$own.soft", name, Adjust(Blur(radius))), through = false))
    }

    fun soft(p: PhotoProject, id: String) = p.find(prefix(id) + "blur.soft")

    private fun filled(store: PixelStore, p: PhotoProject, l: Layer, id: String, drawing: Drawing): Layer? {
        val m = l.mask ?: return null
        val (w, h) = grid(p, SMALL)
        val pixels = drawn(source(p, l), w, h, drawing)
        // un poco più largo del soggetto, che il suo bordo non finisca nello sfocato
        val hole = wide(wide(rows(store, p, m, w, h).let { v -> IntArray(v.size) { if (v[it] > 12) 255 else 0 } }, w, h, WIDER, false), w, h, WIDER, true)
        val weight = FloatArray(w * h) { if (hole[it] == 0 && pixels[it] ushr 24 == 255) 1f else 0f }
        val planes = Brushes(store).spread(List(3) { c -> FloatArray(w * h) { (pixels[it] ushr c * 8 and 255).toFloat() } }, weight, w, h)
        val data = IntArray(w * h) { i -> (0..2).fold(255 shl 24) { v, c -> v or (planes[c][i].roundToInt().coerceIn(0, 255) shl c * 8) } }
        val mask = mask(p, store.create(w, h, hole, 1))
        return Layer(id, l.name, Picture(store.create(w, h, data), mask.place), mask = mask)
    }

    private const val WIDER = 5

    /** Il valore più alto entro [r] punti, in riga o ([down]) in colonna. */
    private fun wide(v: IntArray, w: Int, h: Int, r: Int, down: Boolean) = IntArray(w * h) { i ->
        val (x, y) = i % w to i / w
        if (down) (max(0, y - r)..min(h - 1, y + r)).maxOf { v[it * w + x] } else (max(0, x - r)..min(w - 1, x + r)).maxOf { v[y * w + it] }
    }

    /** Dopo che da [from] si è passati a [to]: dove è cambiata la maschera di un soggetto con lo sfondo sfocato, il suo posto si riempie di nuovo. */
    fun follow(store: PixelStore, from: PhotoProject, to: PhotoProject, drawing: (() -> Drawing)): PhotoProject = to.all.fold(to) { p, l ->
        val fill = p.find(prefix(l.id) + "blur.fill")
        if (fill == null || l.mask == null || l.mask == from.find(l.id)?.mask || from.find(fill.id) != fill) p
        else filled(store, p, l, fill.id, drawing())?.let { now -> Edits.replace(p, fill.id) { listOf(now) } } ?: p
    }
}
