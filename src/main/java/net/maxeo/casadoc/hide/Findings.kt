package net.maxeo.casadoc.hide

import net.maxeo.casadoc.pdf.Spot
import kotlin.math.min

/** Un dato trovato, con le zone in cui sta: più d'una se va a capo. */
class Found(val kind: DataKind, val zones: List<Zone>)

/** Quello che si è trovato in una foto. [text] e [faces] sono falsi se non si è potuto guardare tutto: non è lo stesso di non trovare niente. */
class Findings(val items: List<Found>, val text: Boolean, val faces: Boolean) {
    companion object {
        /** Le foto grandi si guardano anche a pezzi, e con più d'un modello: lo stesso dato trovato più volte resta uno. */
        fun single(all: List<Found>): List<Found> {
            val out = ArrayList<Found>()
            for (f in all) {
                val same = out.indexOfFirst { it.kind == f.kind && it.zones.any { a -> f.zones.any { b -> inside(a, b) > .5f || inside(b, a) > .5f } } }
                if (same < 0) out += f else out[same] = Found(f.kind, distinct(out[same].zones + f.zones))
            }
            // un pezzo di IBAN tagliato dal bordo sembra un telefono: basta l'IBAN
            return out.filter { f -> f.kind == DataKind.FACE || out.none { o -> o !== f && o.kind != DataKind.FACE && f.zones.all { z -> o.zones.any { inside(z, it) == 1f && size(z) < size(it) } } } }
        }

        /** Un dato trovato riguardando la foto con le zone [hidden] coperte è nuovo se sta quasi tutto fuori: a cavallo di una coperta è lei, o il suo bordo. */
        fun fresh(f: Found, hidden: List<Zone>) = f.zones.all { z -> points(z).count { p -> hidden.any { it.near(p.x, p.y) } } < POINTS * STRADDLE }

        private const val POINTS = 45
        private const val STRADDLE = .3f

        private fun distinct(zones: List<Zone>) = ArrayList<Zone>().also { kept -> for (z in zones.sortedByDescending(::size)) if (kept.none { inside(z, it) == 1f }) kept += z }

        private fun size(z: Zone) = (z.right - z.left) * (z.bottom - z.top)

        /** Quanta parte di [a] sta in [b], provata in più punti, angoli compresi: il riquadro intorno a una riga storta prende anche le righe vicine. */
        private fun inside(a: Zone, b: Zone): Float {
            // il margine intorno alle scritte è più grande di questa tolleranza
            val near = min(b.right - b.left, b.bottom - b.top) * .1f
            return points(a).count { b.near(it.x, it.y, near) } / POINTS.toFloat()
        }

        /** Punti sparsi in tutta la zona, angoli compresi. */
        private fun points(z: Zone): List<Spot> {
            val (p, q, r, s) = z.corners
            return (0 until POINTS).map { k ->
                val (u, v) = k % 9 / 8f to k / 9 / 4f
                fun at(p: Float, q: Float, r: Float, s: Float) = (p * (1 - u) + q * u) * (1 - v) + (s * (1 - u) + r * u) * v
                Spot(at(p.x, q.x, r.x, s.x), at(p.y, q.y, r.y, s.y))
            }
        }
    }
}
