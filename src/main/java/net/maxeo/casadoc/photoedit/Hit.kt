package net.maxeo.casadoc.photoedit

import kotlin.math.floor

/** Il livello immagine più in alto che in quel punto si vede davvero: contano trasparenza e maschere. Quelli bloccati si saltano, dei gruppi vale quello che c'è dentro. */
fun PixelStore.hit(p: PhotoProject, x: Double, y: Double): Layer? {
    // quello che sporge dall'immagine non si vede
    if (x < 0 || y < 0 || x >= p.width || y >= p.height) return null
    fun seen(l: Layer): Double {
        if (!l.visible) return 0.0
        val mask = l.mask?.takeIf { it.on }?.let { maskRows(it, floor(x).toInt(), floor(y).toInt(), 1, 1)[0] / 255.0 } ?: 1.0
        if (mask == 0.0) return 0.0
        return l.cover * mask * when (val c = l.content) {
            is Adjust -> 0.0
            is Group -> c.layers.maxOfOrNull(::seen) ?: 0.0
            is Picture -> if (c.place.zoom < 1e-6) 0.0 else c.place.inverse().let { back ->
                val (px, py) = floor(back.x(x, y)).toInt() to floor(back.y(x, y)).toInt()
                (read(c.pixels, 0, px, py, 1, 1)[0] ushr 24) / 255.0
            }
        }
    }
    fun find(all: List<Layer>): Layer? {
        for (g in all.clippings().reversed()) {
            // quelli agganciati si vedono solo dove c'è il loro
            val base = seen(g[0])
            if (base < LEAST) continue
            for (l in g.reversed()) {
                if (l.locked || l !== g[0] && seen(l) < LEAST) continue
                return (if (l.content is Group) find(l.content.layers) else l) ?: continue
            }
        }
        return null
    }
    return find(p.layers)
}

private const val LEAST = 0.05
