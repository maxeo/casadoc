package net.maxeo.casadoc.video.exchange

import net.maxeo.casadoc.video.Framing
import net.maxeo.casadoc.video.FramingTrack
import net.maxeo.casadoc.video.PairBorder
import net.maxeo.casadoc.video.PairGeometry
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairRect
import net.maxeo.casadoc.video.PairShape
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Dove sta un'immagine nel fotogramma, come la dicono gli altri programmi: tutta l'immagine, ritagli compresi, è grande [scale] volte quella che ci sta
 * intera, col centro in [x] e [y] (da 0 a 1, dall'alto a sinistra). I ritagli sono parti dell'immagine, da 0 a 1.
 */
internal data class Placement(val scale: Double = 1.0, val x: Double = .5, val y: Double = .5, val left: Double = 0.0, val top: Double = 0.0, val right: Double = 0.0, val bottom: Double = 0.0, val opacity: Double = 1.0) {
    val cropped get() = left > NEAR || top > NEAR || right > NEAR || bottom > NEAR
    val centered get() = abs(x - .5) < NEAR && abs(y - .5) < NEAR

    /** L'immagine intera al centro, com'è quando nessuno la tocca. */
    val plain get() = abs(scale - 1) < NEAR && centered && !cropped && opacity > 1 - NEAR

    fun visible(source: Double, frame: Double): Area {
        val w = minOf(1.0, source / frame) * scale
        val h = minOf(1.0, frame / source) * scale
        return Area(x - w / 2 + w * left, y - h / 2 + h * top, x + w / 2 - w * right, y + h / 2 - h * bottom)
    }

    /** La parte dell'immagine che si vede in [area], che è tutta coperta. */
    private fun window(area: Area, source: Double, frame: Double): Area {
        val w = minOf(1.0, source / frame) * scale
        val h = minOf(1.0, frame / source) * scale
        return Area((area.left - x) / w + .5, (area.top - y) / h + .5, (area.right - x) / w + .5, (area.bottom - y) / h + .5)
    }

    /** L'inquadratura che mostra in [area] quello che ci si vede adesso; [exact] è falso se non ci si arriva. */
    fun framing(area: Area, source: Double, frame: Double): Framed {
        val w = window(area, source, frame)
        val target = area.width * frame / area.height
        val zoom = minOf(1.0, target / source) / w.width
        val framing = Framing(w.x.coerceIn(0.0, 1.0).toFloat(), w.y.coerceIn(0.0, 1.0).toFloat(), zoom.coerceIn(1.0, 4.0).toFloat())
        return Framed(framing, zoom > .98 && zoom < 4.05 && w.left > -.02 && w.top > -.02 && w.right < 1.02 && w.bottom < 1.02)
    }

    class Framed(val framing: Framing, val exact: Boolean)

    companion object {
        const val NEAR = .004

        fun of(area: PairRect, window: PairRect, source: Double, frame: Double, opacity: Float = 1f): Placement {
            val w = area.width.toDouble() / window.width
            val h = area.height.toDouble() / window.height
            fun cut(part: Float) = part.toDouble().takeIf { it > 1e-4 } ?: 0.0
            return Placement(w / minOf(1.0, source / frame), area.left + (.5 - window.left) * w, area.top + (.5 - window.top) * h, cut(window.left), cut(window.top), cut(1 - window.right), cut(1 - window.bottom), opacity.toDouble())
        }

        /** Dove sta la ripresa [index] con la disposizione [look]; null se non si vede. La linea fra le due metà dev'essere dritta. */
        fun of(look: PairLook, index: Int, source: Double, frame: Double): Placement? {
            val geometry = PairGeometry(frame.toFloat())
            val area = geometry.slot(look, index) ?: return null
            val framing = look.framing(index)
            val opacity = if (look.inset(index)) look.opacity else 1f
            if (look.layout != PairLayout.HALVES && area == PairRect.FULL && framing == Framing()) return Placement(opacity = opacity.toDouble())
            return of(area, geometry.window(area, source.toFloat(), framing), source, frame, opacity)
        }

        /** Un pezzo della striscia di base con la sua inquadratura. */
        fun of(framing: Framing, source: Double, frame: Double): Placement =
            of(PairRect.FULL, PairGeometry(frame.toFloat()).window(PairRect.FULL, source.toFloat(), framing, keepCenter = true), source, frame)

        /** L'inquadratura di un pezzo della striscia di base. Null, senza inquadratura, se è intero; [Base.exact] è falso se non copre tutto il fotogramma. */
        fun base(place: Placement, source: Double, frame: Double): Base {
            if (place.plain) return Base(null, true)
            val seen = place.visible(source, frame)
            if (seen.left > .01 || seen.top > .01 || seen.right < .99 || seen.bottom < .99) return Base(null, false)
            val f = place.framing(Area.FULL, source, frame)
            return Base(FramingTrack(f.framing, emptyList()), f.exact && place.opacity > 1 - NEAR)
        }

        class Base(val framing: FramingTrack?, val exact: Boolean)

        /**
         * La disposizione di un pezzo sopra gli altri. Un riquadro qui ha la forma del video o è quadrato: gli altri diventano il più simile, e allora
         * [Over.exact] è falso. [under] è dove sta quello che ha sotto, e [below] la sua forma: servono quando si dividono il fotogramma.
         */
        fun over(place: Placement, source: Double, frame: Double, under: Placement? = null, below: Double = frame): Over {
            if (place.plain) return Over(PairLook(PairLayout.SECOND), true)
            // quello che esce dal fotogramma non si vede
            val seen = place.visible(source, frame)
            if (seen.width <= .001 || seen.height <= .001) return Over(PairLook(PairLayout.FIRST), true)
            val opaque = place.opacity > 1 - NEAR
            val shown = seen.inside()
            if (opaque && shown.width > .99 && shown.height > .99) {
                val f = place.framing(Area.FULL, source, frame)
                // intera e che copre appena il fotogramma: un'inquadratura di partenza vorrebbe dire con le bande
                val framing = if (f.framing == Framing()) Framing(zoom = 1.001f) else f.framing
                return Over(PairLook(PairLayout.SECOND, other = framing), f.exact)
            }
            if (opaque) halves(shown, frame)?.let { look ->
                val f = place.framing(shown, source, frame)
                val rest = checkNotNull(PairGeometry(frame.toFloat()).slot(look, 0)).let { Area(it.left.toDouble(), it.top.toDouble(), it.right.toDouble(), it.bottom.toDouble()) }
                val first = (under ?: Placement()).framing(rest, below, frame)
                return Over(look.copy(first = first.framing, other = f.framing), f.exact && first.exact)
            }
            val square = seen.width * frame / seen.height
            val short = minOf(1.0, frame)
            val (shape, size) = when {
                abs(seen.width / seen.height - 1) < .02 -> PairShape.TALL to seen.width
                abs(square - 1) < .02 -> PairShape.SQUARE to seen.height / short
                abs(square - 1) < abs(square / frame - 1) -> PairShape.SQUARE to sqrt(seen.width * frame * seen.height) / short
                else -> PairShape.TALL to sqrt(seen.width * seen.height)
            }
            val exact = abs(seen.width / seen.height - 1) < .02 || abs(square - 1) < .02
            val look = PairLook(PairLayout.INSET, seen.x.coerceIn(0.0, 1.0).toFloat(), seen.y.coerceIn(0.0, 1.0).toFloat(), false, shape,
                size = size.toFloat().coerceIn(PairLook.MIN_SIZE, PairLook.MAX_SIZE), border = PairBorder.NONE, opacity = place.opacity.coerceIn(0.0, 1.0).toFloat())
            val area = PairGeometry(frame.toFloat()).inset(look).let { Area(it.left.toDouble(), it.top.toDouble(), it.right.toDouble(), it.bottom.toDouble()) }
            val f = place.framing(if (exact) seen else area, source, frame)
            return Over(look.copy(other = f.framing), exact && (f.exact && size > PairLook.MIN_SIZE * .98 && size < PairLook.MAX_SIZE * 1.02 && seen.x in -.01..1.01 && seen.y in -.01..1.01))
        }

        class Over(val look: PairLook, val exact: Boolean)

        /** Le due metà con la linea dritta in cui la seconda ripresa sta in [area]; null se non ce ne sono. */
        fun halves(area: Area, frame: Double): PairLook? {
            val geometry = PairGeometry(frame.toFloat())
            val part = if (area.width < .99) area.width else area.height
            for (tilt in listOf(0f, 90f)) for (swapped in listOf(false, true)) for (split in listOf(part, 1 - part)) {
                if (split < PairLook.MIN_SPLIT || split > 1 - PairLook.MIN_SPLIT) continue
                val look = PairLook(PairLayout.HALVES, swapped = swapped, border = PairBorder.NONE, split = split.toFloat(), tilt = tilt)
                val slot = geometry.slot(look, 1) ?: continue
                if (abs(slot.left - area.left) < .01 && abs(slot.top - area.top) < .01 && abs(slot.right - area.right) < .01 && abs(slot.bottom - area.bottom) < .01) return look
            }
            return null
        }
    }
}

internal data class Area(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    val width get() = right - left
    val height get() = bottom - top
    val x get() = (left + right) / 2
    val y get() = (top + bottom) / 2

    fun inside() = Area(left.coerceIn(0.0, 1.0), top.coerceIn(0.0, 1.0), right.coerceIn(0.0, 1.0), bottom.coerceIn(0.0, 1.0))

    companion object {
        val FULL = Area(0.0, 0.0, 1.0, 1.0)
    }
}
