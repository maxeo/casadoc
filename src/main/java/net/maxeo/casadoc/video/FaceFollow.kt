package net.maxeo.casadoc.video

import kotlin.math.abs
import kotlin.math.exp

/** Un punto dell'immagine com'è sul sensore, nell'immagine girata di [rotation] gradi in senso orario. */
internal fun PairPoint.turned(rotation: Int) = when (rotation) {
    90 -> PairPoint(1 - y, x)
    180 -> PairPoint(1 - x, 1 - y)
    270 -> PairPoint(y, 1 - x)
    else -> this
}

/**
 * Tiene il volto al centro del suo spazio spostando l'inquadratura con dolcezza. Se il volto è verso un bordo ingrandisce quanto basta, fino a
 * [CLOSE]: oltre, resta di lato. I piccoli movimenti non contano, così l'immagine non trema.
 */
internal class FaceFollow {
    private var zoom = 1f
    private var mine: Framing? = null
    private var moving = false
    private var last = 0L

    /** L'inquadratura senza l'ingrandimento messo da qui: è quella da ricordare. */
    fun chosen(framing: Framing) = if (framing == mine) framing.copy(zoom = zoom) else framing

    fun next(geometry: PairGeometry, rect: PairRect, source: Float, framing: Framing, face: PairPoint, now: Long): Framing {
        // chi ingrandisce con le dita sceglie il nuovo punto di partenza
        if (framing.zoom != mine?.zoom) zoom = framing.zoom
        val pause = now - last
        last = now
        val whole = geometry.window(rect, source, Framing())
        val x = face.x.coerceIn(.01f, .99f)
        val y = face.y.coerceIn(.01f, .99f)
        val needed = maxOf(whole.width / (2 * minOf(x, 1 - x)), whole.height / (2 * minOf(y, 1 - y)))
        val fitted = geometry.window(rect, source, Framing(x, y, needed.coerceIn(zoom, maxOf(zoom, CLOSE))))
        val wanted = Framing(fitted.x, fitted.y, needed.coerceIn(zoom, maxOf(zoom, CLOSE)))
        val seen = geometry.window(rect, source, framing)
        val off = maxOf(abs(wanted.x - seen.x) / seen.width, abs(wanted.y - seen.y) / seen.height, abs(wanted.zoom - framing.zoom) / 3)
        moving = off > if (moving) .01f else .06f
        if (!moving) return framing
        val part = 1 - exp(-pause.coerceIn(0, 100) / 280f)
        return Framing(seen.x, seen.y, framing.zoom).interpolate(wanted, part).also { mine = it }
    }

    private companion object {
        const val CLOSE = 1.8f
    }
}
