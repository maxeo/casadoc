package net.maxeo.casadoc.photoedit

import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.Box
import java.util.UUID
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Annulla e ripeti, senza limite: un passo pesa poco, i punti stanno nei file. */
data class History(val now: PhotoProject, private val past: Steps? = null, private val future: Steps? = null) {
    class Steps(val project: PhotoProject, val before: Steps?)

    val canUndo get() = past != null
    val canRedo get() = future != null

    fun add(next: PhotoProject, before: PhotoProject = now) = if (next == before) copy(now = next) else History(next, Steps(before, past))
    fun undo() = past?.let { History(it.project, it.before, Steps(now, future)) } ?: this
    fun redo() = future?.let { History(it.project, Steps(now, past), it.before) } ?: this

    /** Com'era prima di ogni passo, dall'ultimo. */
    val before get() = steps(past)

    /** I file che servono ancora a qualche passo. */
    val files get() = (sequenceOf(now) + steps(past) + steps(future)).flatMapTo(HashSet()) { it.files }

    private fun steps(s: Steps?) = generateSequence(s) { it.before }.map { it.project }
}

/** Le modifiche a un'immagine a livelli: ognuna ne dà una nuova. */
object Edits {
    fun newId() = UUID.randomUUID().toString()

    /** [p] col livello [id] cambiato; [change] dà quelli che prendono il suo posto. */
    fun replace(p: PhotoProject, id: String, change: (Layer) -> List<Layer>): PhotoProject {
        fun inside(all: List<Layer>): List<Layer> = if (all.none { l -> l.id == id || l.content is Group && l.all.any { it.id == id } }) all
            else all.flatMap { l -> if (l.id == id) change(l) else if (l.content is Group) listOf(l.copy(content = l.content.copy(layers = inside(l.content.layers)))) else listOf(l) }
        return p.copy(layers = inside(p.layers))
    }

    fun update(p: PhotoProject, id: String, change: (Layer) -> Layer) = replace(p, id) { listOf(change(it)) }

    /** Mette [layer] sopra quello [over] e ai suoi agganciati, o in cima. */
    fun add(p: PhotoProject, layer: Layer, over: String? = null): PhotoProject {
        val base = p.find(over) ?: return p.copy(layers = p.layers + layer)
        val all = siblings(p, base.id)
        var at = all.indexOfFirst { it.id == base.id } + 1
        // in mezzo a quelli agganciati si aggancerebbe anche lui, o li staccherebbe
        if (!layer.clipped) while (at < all.size && all[at].clipped) at++
        return withSiblings(p, base.id, all.take(at) + layer + all.drop(at))
    }

    /** I gruppi in cui sta [id], dal più esterno. */
    fun around(p: PhotoProject, id: String?): List<Layer> = p.all.filter { g -> g.id != id && g.content is Group && g.all.any { it.id == id } }.sortedByDescending { it.all.size }

    /** Il livello [id] e tutti i gruppi in cui sta si vedono. */
    fun shown(p: PhotoProject, id: String?) = p.find(id)?.visible == true && around(p, id).all { it.visible }

    /** Il livello [id] e i suoi vicini, nello stesso gruppo. */
    fun siblings(p: PhotoProject, id: String): List<Layer> = p.all.firstOrNull { l -> (l.content as? Group)?.layers?.any { it.id == id } == true }?.let { (it.content as Group).layers } ?: p.layers

    private fun withSiblings(p: PhotoProject, id: String, now: List<Layer>): PhotoProject {
        val parent = p.all.firstOrNull { l -> (l.content as? Group)?.layers?.any { it.id == id } == true } ?: return p.copy(layers = now)
        return update(p, parent.id) { it.copy(content = (it.content as Group).copy(layers = now)) }
    }

    fun remove(p: PhotoProject, id: String): PhotoProject = if (p.all.count { it.content !is Group } <= p.find(id)?.all.orEmpty().count { it.content !is Group }) p else replace(p, id) { emptyList() }

    /** Sposta [id] di [by] posti fra i suoi vicini: in su se è positivo. */
    fun shift(p: PhotoProject, id: String, by: Int): PhotoProject {
        val all = siblings(p, id)
        val from = all.indexOfFirst { it.id == id }
        val to = (from + by).coerceIn(0, all.lastIndex)
        if (from < 0 || from == to) return p
        return withSiblings(p, id, all.toMutableList().also { it.add(to, it.removeAt(from)) }.let(::settled))
    }

    /** L'ultimo in basso non ha niente a cui agganciarsi. */
    private fun settled(all: List<Layer>) = all.mapIndexed { i, l -> if (i == 0 && l.clipped) l.copy(clipped = false) else l }

    fun duplicate(p: PhotoProject, id: String, name: String): PhotoProject {
        fun fresh(l: Layer): Layer = l.copy(id = newId(), content = (l.content as? Group)?.let { g -> g.copy(layers = g.layers.map(::fresh)) } ?: l.content)
        val l = p.find(id) ?: return p
        return replace(p, id) { listOf(it, fresh(l).copy(name = name)) }
    }

    // ---------------------------------------------------------------- più livelli insieme

    /** Quelli di [ids] che ci sono, dal basso; chi sta in un gruppo scelto è già compreso. */
    fun picked(p: PhotoProject, ids: Set<String>): List<String> {
        fun of(all: List<Layer>): List<String> = all.flatMap { l -> if (l.id in ids) listOf(l.id) else (l.content as? Group)?.let { of(it.layers) }.orEmpty() }
        return of(p.layers)
    }

    /** I livelli [ids], coi loro agganciati, se stanno uno sopra l'altro e quello in basso non è agganciato ad altri; se no null: metterli insieme cambierebbe l'immagine. */
    fun together(p: PhotoProject, ids: Set<String>): List<Layer>? {
        val wanted = picked(p, ids)
        if (wanted.size < 2) return null
        val near = siblings(p, wanted[0])
        val from = near.indexOfFirst { it.id == wanted[0] }
        val last = near.indexOfFirst { it.id == wanted.last() }
        if (from < 0 || last < from || near[from].clipped) return null
        if (wanted.any { id -> near.none { it.id == id } } || near.subList(from, last + 1).any { it.id !in wanted && !it.clipped }) return null
        return near.subList(from, last + 1) + near.drop(last + 1).takeWhile { it.clipped }
    }

    /** Mette [layers], presi da [together], in un gruppo che non cambia come si vedono. */
    fun group(p: PhotoProject, layers: List<Layer>, id: String, name: String): PhotoProject {
        val gone = layers.mapTo(HashSet()) { it.id }
        return withSiblings(p, layers[0].id, siblings(p, layers[0].id).flatMap { l -> if (l.id == layers[0].id) listOf(Layer(id, name, Group(layers, through = true))) else if (l.id in gone) emptyList() else listOf(l) })
    }

    /** I livelli del gruppo [id] tornano per conto loro, al suo posto; opacità, fusione e maschera del gruppo se ne vanno con lui. */
    fun ungroup(p: PhotoProject, id: String): PhotoProject {
        val g = p.find(id) ?: return p
        val inside = (g.content as? Group)?.layers ?: return p
        return replace(p, id) { inside.map { it.copy(visible = it.visible && g.visible, clipped = it.clipped || g.clipped) } }
    }

    /** Il livello [id] in cima al gruppo [group]. */
    fun into(p: PhotoProject, id: String, group: String): PhotoProject {
        val l = p.find(id) ?: return p
        if (p.find(group)?.content !is Group || l.all.any { it.id == group }) return p
        val rest = withSiblings(p, id, siblings(p, id).filter { it.id != id }.let(::settled))
        return update(rest, group) { g -> g.copy(content = (g.content as Group).let { it.copy(layers = it.layers + l.copy(clipped = false)) }) }
    }

    /** Il livello [id] fuori dal suo gruppo, subito sopra; un gruppo rimasto vuoto se ne va. */
    fun out(p: PhotoProject, id: String): PhotoProject {
        val l = p.find(id) ?: return p
        val g = around(p, id).lastOrNull() ?: return p
        val rest = (g.content as Group).layers.filter { it.id != id }.let(::settled)
        val moved = add(replace(p, id) { emptyList() }, l.copy(clipped = false), g.id)
        return if (rest.isEmpty()) replace(moved, g.id) { emptyList() } else update(moved, g.id) { it.copy(content = g.content.copy(layers = rest)) }
    }

    /** Toglie [ids]; la stessa se non resterebbe niente. */
    fun remove(p: PhotoProject, ids: Set<String>): PhotoProject = picked(p, ids).fold(p) { now, id -> remove(now, id).also { if (it == now) return p } }

    /** Agganciato al livello sotto, o di nuovo per conto suo. */
    fun clip(p: PhotoProject, id: String, on: Boolean) = if (siblings(p, id).firstOrNull()?.id == id) p else update(p, id) { it.copy(clipped = on) }

    // ---------------------------------------------------------------- la tela

    /** L'immagine diventa [width] × [height] punti, dopo che tutto si è mosso di [by]. */
    fun canvas(p: PhotoProject, width: Int, height: Int, by: Affine) = p.copy(width = width.coerceAtLeast(1), height = height.coerceAtLeast(1), layers = p.layers.map { it.moved(by) }, selection = p.selection?.let { it.copy(place = it.place.then(by)) })

    /** Tutto più grande o più piccolo, fino a [width] × [height] punti. */
    fun resize(p: PhotoProject, width: Int, height: Int) = canvas(p, width, height, Affine(width.toDouble() / p.width, 0.0, 0.0, 0.0, height.toDouble() / p.height, 0.0))

    fun crop(p: PhotoProject, to: Box): PhotoProject {
        val (l, t) = to.left.roundToInt() to to.top.roundToInt()
        return canvas(p, to.right.roundToInt() - l, to.bottom.roundToInt() - t, Affine.move(-l.toDouble(), -t.toDouble()))
    }

    // ---------------------------------------------------------------- spostare un livello

    /** Il rettangolo che contiene i livelli immagine di [layer], prima delle maschere; null se non ce n'è. */
    fun bounds(layer: Layer): Box? = layer.all.mapNotNull { l -> (l.content as? Picture)?.let { it.place.around(it.pixels.box) } }.reduceOrNull { a, b -> Box(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom)) }

    /** Uno spostamento con la guida a cui si è fermato: in verticale ([x]) e in orizzontale ([y]). */
    class Snap(val dx: Double, val dy: Double, val x: Double?, val y: Double?)

    /** Di quanto aggiustare [box], mossa col dito, perché si fermi al centro o ai bordi dell'immagine se è più vicina di [near]. */
    fun snap(p: PhotoProject, box: Box, near: Double): Snap {
        fun along(low: Double, high: Double, size: Double): Pair<Double, Double?> =
            listOf(size / 2 to (low + high) / 2, 0.0 to low, size to high, size to low, 0.0 to high).map { (guide, at) -> guide - at to guide }.filter { abs(it.first) <= near }.minByOrNull { abs(it.first) }
                ?.let { it.first to it.second } ?: (0.0 to null)
        val (dx, x) = along(box.left, box.right, p.width.toDouble())
        val (dy, y) = along(box.top, box.bottom, p.height.toDouble())
        return Snap(dx, dy, x, y)
    }

    /** Un'immagine nuova di [w] × [h] punti al centro di [p], rimpicciolita se non ci sta. */
    fun centered(p: PhotoProject, w: Int, h: Int): Affine {
        val s = minOf(1.0, p.width * 0.8 / w, p.height * 0.8 / h)
        return Affine.scale(s).then(Affine.move(floor((p.width - w * s) / 2), floor((p.height - h * s) / 2)))
    }
}

/** Quante volte ingrandisce, in media. */
val Affine.zoom get() = kotlin.math.sqrt(abs(a * e - b * d))

/** Quanto gira, in gradi, in senso orario; se è anche allo specchio, prima si specchia e poi gira. */
val Affine.degrees get() = Math.toDegrees(if (a * e - b * d < 0) kotlin.math.atan2(-d, -a) else kotlin.math.atan2(d, a)) + 0.0

/** Sposta soltanto, di punti interi: i colori restano esatti. */
val Affine.exact get() = hypot(a - 1, b) < 1e-9 && hypot(d, e - 1) < 1e-9 && abs(c - c.roundToInt()) < 1e-6 && abs(f - f.roundToInt()) < 1e-6
