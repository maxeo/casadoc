package net.maxeo.casadoc.photoedit.psd

import net.maxeo.casadoc.photoedit.Adjust
import net.maxeo.casadoc.photoedit.Blend
import net.maxeo.casadoc.photoedit.Group
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.Picture
import net.maxeo.casadoc.photoedit.PixelRef
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.clippings
import net.maxeo.casadoc.photoedit.gl.Drawing

/**
 * Gli stessi livelli di [p] ma solo con cose che un PSD sa dire. Una regolazione che non c'è (nitidezza, grana…) diventa un livello con
 * l'immagine come si vede in quel punto, che copre quello che sta sotto: l'aspetto resta lo stesso in ogni programma. Le immagini fatte
 * qui stanno in [made].
 */
internal class PsdPlan(private val p: PhotoProject, private val drawing: Drawing, private val made: PixelStore) {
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
                    val inside = if (!base.visible) hidden(content.layers) else if (joined) list(content.layers, false) { around(below + base.copy(opacity = 1f, mask = null, content = Group(it))) } else list(content.layers, true) { it }
                    if (inside != null) out = out + base.copy(content = Group(inside, joined)) else if (!cover()) return null
                }
                content is Adjust && !base.visible -> out = out + hidden(listOf(base))
                content is Adjust && !content.settings.neutral -> {
                    val known = native(base, clipped = false)
                    if (known != null) out = out + known else if (!cover()) return null
                }
            }
            val shown = ArrayList<Layer>()
            for (l in g.drop(1)) {
                val c = l.content
                out = out + when {
                    !l.visible -> hidden(listOf(l))
                    c is Group -> listOf(l.copy(content = Group(list(c.layers, true) { it }!!, false)))
                    c is Adjust -> if (c.settings.neutral) emptyList() else native(l, clipped = true)
                        ?: listOf(Layer(l.id, l.name, Picture(image(listOf(base.copy(opacity = 1f, blend = Blend.NORMAL)) + shown + l, full = true)), clipped = true))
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
        val all = PsdAdjustments.native(l.adjustment!!)?.map(::Adjust) ?: return null
        if (all.size <= 1) return all.map { l.copy(content = it) }
        if (l.opacity == 1f && l.mask == null && l.blend == Blend.NORMAL) return all.mapIndexed { i, c -> l.copy(id = if (i == 0) l.id else "${l.id}-$i", content = c) }
        if (clipped || l.blend != Blend.NORMAL) return null
        return listOf(l.copy(content = Group(all.mapIndexed { i, c -> Layer("${l.id}-$i", l.name, c) })))
    }

    /** Come si vedono [layers]; [full]: senza mezze trasparenze, per un livello agganciato che la trasparenza la prende da quello sotto. */
    private fun image(layers: List<Layer>, full: Boolean): PixelRef = made.create(p.width, p.height).use { w ->
        drawing.strips(p.copy(layers = layers)) { pixels, count, _ ->
            if (full) for (i in 0 until p.width * count) if (pixels[i] ushr 24 != 0) pixels[i] = pixels[i] or (255 shl 24)
            w.rows(pixels, count)
        }
        w.finish()
    }.also { names += it.name }
}
