package net.maxeo.casadoc.photoedit.psd

import net.maxeo.casadoc.photoedit.Adjust
import net.maxeo.casadoc.photoedit.Adjustment
import net.maxeo.casadoc.photoedit.Blend
import net.maxeo.casadoc.photoedit.Grain
import net.maxeo.casadoc.photoedit.Group
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.Picture
import net.maxeo.casadoc.photoedit.PixelRef
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.Vignette
import net.maxeo.casadoc.photoedit.clippings
import net.maxeo.casadoc.photoedit.exact
import net.maxeo.casadoc.photoedit.gl.Drawing
import java.util.stream.IntStream
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Gli stessi livelli di [p] ma solo con cose che un PSD sa dire. La vignettatura e la grana, che non ci sono, diventano un livello che
 * cambia solo quello che cambiano loro; le altre (nitidezza, sfocatura) uno con l'immagine come si vede in quel punto, che copre quello che sta
 * sotto. L'aspetto resta lo stesso in ogni programma. Le immagini fatte qui stanno in [made]. [known] dice una
 * regolazione con quelle del formato, o null; [adds]: il formato ha la fusione che serve alla grana.
 */
internal class PsdPlan(private val p: PhotoProject, private val drawing: Drawing, private val made: PixelStore, private val known: (Adjustment) -> List<Adjustment>? = PsdAdjustments::native, private val adds: Boolean = true) {
    private val names = HashSet<String>()

    fun isMade(r: PixelRef) = r.name in names

    fun layers(): List<Layer> = list(p.layers, bare = true) { it }!!

    /**
     * [around] mette i livelli più bassi di un gruppo in tutto quello che c'è sotto di loro. [bare]: sotto [layers] non c'è altro. Null se in un
     * gruppo che si fonde con quello sotto servirebbe coprire qualcosa di trasparente: allora si copre tutto il gruppo.
     */
    private fun list(layers: List<Layer>, bare: Boolean, around: (List<Layer>) -> List<Layer>): List<Layer>? {
        var out = emptyList<Layer>()
        var below = emptyList<Layer>()
        for (g in layers.clippings()) {
            val base = g[0].copy(clipped = false)
            val content = base.content
            /** L'immagine fin qui, al posto di [base]. */
            fun cover(): Boolean {
                val image = image(around(below + base), full = false)
                if (image.clear) {
                    if (!bare) return false
                    out = out.map { it.copy(visible = false) }
                }
                out = out + Layer(base.id, base.name, Picture(image))
                return true
            }
            when {
                content is Picture -> out = out + base
                content is Group -> {
                    val joined = content.through && g.size == 1
                    val inside = if (!base.visible) hidden(content.layers) else if (joined) list(content.layers, false) { around(below + base.copy(opacity = 1f, fill = 1f, mask = null, content = Group(it))) } else list(content.layers, true) { it }
                    if (inside != null) out = out + base.copy(content = Group(inside, joined)) else if (!cover()) return null
                }
                content is Adjust && !base.visible -> out = out + hidden(listOf(base))
                content is Adjust && !content.settings.neutral -> {
                    val known = native(base, clipped = false)
                    val light = if (known == null && g.size == 1) above(base, around(below), around(below + base.copy(opacity = 1f, fill = 1f, mask = null)), clipped = false) else null
                    if (known != null) out = out + known else if (light != null) out = out + light else if (!cover()) return null
                }
            }
            val shown = ArrayList<Layer>()
            val alone = base.copy(opacity = 1f, fill = 1f, blend = Blend.NORMAL)
            for (l in g.drop(1)) {
                val c = l.content
                out = out + when {
                    !l.visible -> hidden(listOf(l))
                    c is Group -> listOf(l.copy(content = Group(list(c.layers, true) { it }!!, false)))
                    c is Adjust -> if (c.settings.neutral) emptyList() else native(l, clipped = true)
                        ?: listOf(above(l, listOf(alone) + shown, listOf(alone) + shown + l.copy(opacity = 1f, fill = 1f, mask = null), clipped = true) ?: Layer(l.id, l.name, Picture(image(listOf(alone) + shown + l, full = true)), clipped = true))
                    else -> listOf(l)
                }
                shown += l
            }
            below = below + g
        }
        return out
    }

    /** Di quelli nascosti si scrive quello che si può: l'aspetto non cambia. */
    private fun hidden(layers: List<Layer>): List<Layer> = layers.flatMap { l ->
        when (val c = l.content) {
            is Adjust -> native(l, l.clipped).orEmpty()
            is Group -> listOf(l.copy(content = Group(hidden(c.layers), c.through)))
            is Picture -> listOf(l)
        }
    }

    private fun native(l: Layer, clipped: Boolean): List<Layer>? {
        val all = known(l.adjustment!!)?.map(::Adjust) ?: return null
        if (all.size <= 1) return all.map { l.copy(content = it) }
        if (l.cover == 1f && l.mask == null && l.blend == Blend.NORMAL) return all.mapIndexed { i, c -> l.copy(id = if (i == 0) l.id else "${l.id}-$i", content = c) }
        if (clipped || l.blend != Blend.NORMAL) return null
        return listOf(l.copy(content = Group(all.mapIndexed { i, c -> Layer("${l.id}-$i", l.name, c) })))
    }

    /**
     * La vignettatura o la grana [l] come un livello che si mette sopra e basta: nero o bianco e più o meno trasparente la prima, un grigio che
     * aggiunge e toglie la seconda. [under] è quello che c'è sotto, [with] lo stesso con la regolazione al massimo. Null per le altre, o dove sotto è trasparente.
     */
    private fun above(l: Layer, under: List<Layer>, with: List<Layer>, clipped: Boolean): Layer? {
        val a = l.adjustment
        if (l.blend != Blend.NORMAL) return null
        val image = when (a) {
            is Vignette -> {
                if (!clipped && !solid(under)) return null
                val color = if (a.amount > 0) 0 else 0xffffff
                made.create(p.width, p.height).use { w ->
                    val rows = IntArray(p.width * STRIP)
                    for (top in 0 until p.height step STRIP) {
                        val n = minOf(STRIP, p.height - top)
                        IntStream.range(0, n).parallel().forEach { y -> for (x in 0 until p.width) rows[y * p.width + x] = (a.cover((x + 0.5) / p.width, (top + y + 0.5) / p.height) * 255).roundToInt() shl 24 or color }
                        w.rows(rows, n)
                    }
                    w.finish()
                }.also { names += it.name }
            }
            is Grain -> {
                if (!adds) return null
                val before = image(under, full = clipped)
                if (!clipped && before.clear) return null
                val line = IntArray(p.width)
                var row = -1
                drawn(with) { c, i ->
                    if (i / p.width != row) {
                        row = i / p.width
                        made.read(before, 0, 0, row, p.width, 1, line)
                    }
                    val b = line[i % p.width]
                    if (b ushr 24 == 0) 0 else ((added(b, c) + 256 shr 1).coerceIn(0, 255) * 0x10101) or BLACK
                }
            }
            else -> return null
        }
        return l.copy(content = Picture(image), opacity = l.cover, fill = 1f, blend = if (a is Grain) Blend.LINEAR_LIGHT else Blend.NORMAL, clipped = clipped)
    }

    /** Quanto la grana ha aggiunto da [b] a [c]: lo stesso per i tre colori, tranne dove uno era già al limite. */
    private fun added(b: Int, c: Int): Int {
        var sum = 0
        var n = 0
        var most = 0
        for (s in 0..16 step 8) {
            val v = c shr s and 255
            val d = v - (b shr s and 255)
            if (abs(d) > abs(most)) most = d
            if (v in 1..254) {
                sum += d
                n++
            }
        }
        return if (n == 0) most else (sum / n.toFloat()).roundToInt()
    }

    private fun solid(layers: List<Layer>): Boolean {
        // una foto intera e senza trasparenze basta a saperlo, senza disegnare tutto
        if (layers.any { l -> val c = l.content; l.visible && !l.clipped && l.cover == 1f && l.mask == null && c is Picture && !c.pixels.clear && c.place.exact && c.place.around(c.pixels.box).let { it.left <= 0 && it.top <= 0 && it.right >= p.width && it.bottom >= p.height } }) return true
        var all = true
        drawing.strips(p.copy(layers = layers)) { pixels, count, _ -> if (all) for (i in 0 until p.width * count) if (pixels[i] ushr 24 != 255) all = false }
        return all
    }

    /** [layers] disegnati e cambiati un punto per volta da [each], che sa anche quale punto è. */
    private fun drawn(layers: List<Layer>, each: (Int, Int) -> Int): PixelRef = made.create(p.width, p.height).use { w ->
        drawing.strips(p.copy(layers = layers)) { pixels, count, top ->
            for (i in 0 until p.width * count) pixels[i] = each(pixels[i], top * p.width + i)
            w.rows(pixels, count)
        }
        w.finish()
    }.also { names += it.name }

    /** Come si vedono [layers]; [full]: senza mezze trasparenze, per un livello agganciato che la trasparenza la prende da quello sotto. */
    private fun image(layers: List<Layer>, full: Boolean): PixelRef = made.create(p.width, p.height).use { w ->
        drawing.strips(p.copy(layers = layers)) { pixels, count, _ ->
            if (full) for (i in 0 until p.width * count) if (pixels[i] ushr 24 != 0) pixels[i] = pixels[i] or (255 shl 24)
            w.rows(pixels, count)
        }
        w.finish()
    }.also { names += it.name }

    private companion object {
        const val BLACK = 255 shl 24
        const val STRIP = 128
    }
}
