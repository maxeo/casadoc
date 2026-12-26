package net.maxeo.casadoc.video

import kotlin.math.abs
import kotlin.math.hypot

enum class PairLayout { INSET, HALVES, FIRST, SECOND }
enum class PairShape { TALL, SQUARE, CIRCLE }
enum class PairBorder { NONE, WHITE, ACCENT }

data class Framing(val x: Float = .5f, val y: Float = .5f, val zoom: Float = 1f) {
    internal fun interpolate(to: Framing, part: Float) = Framing(
        mix(x, to.x, part), mix(y, to.y, part), mix(zoom, to.zoom, part),
    )

    internal fun shifted(from: Framing, to: Framing) = Framing(
        (x + (to.x - from.x)).coerceIn(0f, 1f),
        (y + (to.y - from.y)).coerceIn(0f, 1f),
        (zoom + (to.zoom - from.zoom)).coerceIn(1f, 4f),
    )
}

data class PairLook(
    val layout: PairLayout = PairLayout.INSET,
    val x: Float = .78f,
    val y: Float = .28f,
    val swapped: Boolean = false,
    val shape: PairShape = PairShape.TALL,
    val corner: Float = 0f,
    val size: Float = .32f,
    val border: PairBorder = PairBorder.WHITE,
    val first: Framing = Framing(),
    val other: Framing = Framing(),
) {
    fun framing(index: Int) = if (index == 0) first else other

    fun withFraming(index: Int, framing: Framing) = if (index == 0) copy(first = framing) else copy(other = framing)

    fun flipped() = when (layout) {
        PairLayout.FIRST -> copy(layout = PairLayout.SECOND)
        PairLayout.SECOND -> copy(layout = PairLayout.FIRST)
        else -> copy(swapped = !swapped)
    }

    fun sameChoices(to: PairLook) = layout == to.layout && swapped == to.swapped && shape == to.shape && border == to.border

    internal fun interpolate(to: PairLook, part: Float) = copy(
        x = mix(x, to.x, part), y = mix(y, to.y, part), size = mix(size, to.size, part), corner = mix(corner, to.corner, part),
        first = first.interpolate(to.first, part), other = other.interpolate(to.other, part),
    )

    internal fun shifted(from: PairLook, to: PairLook) = copy(
        layout = if (from.layout == to.layout) layout else to.layout,
        swapped = swapped xor (from.swapped != to.swapped),
        shape = if (from.shape == to.shape) shape else to.shape,
        border = if (from.border == to.border) border else to.border,
        x = (x + (to.x - from.x)).coerceIn(0f, 1f),
        y = (y + (to.y - from.y)).coerceIn(0f, 1f),
        size = (size + (to.size - from.size)).coerceIn(MIN_SIZE, MAX_SIZE),
        corner = (corner + (to.corner - from.corner)).coerceIn(0f, 1f),
        first = first.shifted(from.first, to.first), other = other.shifted(from.other, to.other),
    )

    internal fun distance(to: PairLook) = maxOf(
        abs(x - to.x), abs(y - to.y), abs(size - to.size), abs(corner - to.corner),
        abs(first.x - to.first.x), abs(first.y - to.first.y), abs(first.zoom - to.first.zoom) / 3,
        abs(other.x - to.other.x), abs(other.y - to.other.y), abs(other.zoom - to.other.zoom) / 3,
    )

    companion object {
        const val MIN_SIZE = .18f
        const val MAX_SIZE = .60f
        const val ACCENT = 0xFF0B6B88
    }
}

/** Movimenti ordinati per istante del file della prima ripresa, in microsecondi. */
data class PairMove(val at: Long, val look: PairLook)

fun SecondView.lookAt(at: Long): PairLook = moves.sample(at, look, PairMove::at, PairMove::look, PairLook::interpolate)

/** Solo i movimenti fra [from] e [to], gli stessi istante per istante: un movimento a cavallo di un bordo si spezza lì. */
fun SecondView.during(from: Long, to: Long): SecondView {
    val inside = moves.filter { it.at > from && it.at < to }
    val before = moves.any { it.at <= from }
    val kept = buildList {
        if (before) add(PairMove(from, lookAt(from)))
        addAll(inside)
        if (isNotEmpty() && moves.any { it.at >= to }) add(PairMove(to, lookAt(to)))
    }
    val initial = if (before) lookAt(from) else look
    return copy(look = initial, moves = if (kept.all { it.look == initial }) emptyList() else kept)
}

fun SecondView.flipViews() = copy(look = look.flipped(), moves = moves.map { it.copy(look = it.look.flipped()) })

fun SecondView.shiftLook(from: PairLook, to: PairLook): SecondView {
    if (from == to) return this
    return copy(look = look.shifted(from, to), moves = moves.map { it.copy(look = it.look.shifted(from, to)) })
}

/** Quando si separano le riprese, ciascuna tiene la sua inquadratura coi tempi del proprio file. */
data class FramingMove(val at: Long, val framing: Framing)

data class FramingTrack(val initial: Framing, val moves: List<FramingMove>) {
    fun at(time: Long) = moves.sample(time, initial, FramingMove::at, FramingMove::framing, Framing::interpolate)
}

private fun <T, V> List<T>.sample(at: Long, initial: V, time: (T) -> Long, value: (T) -> V, interpolate: (V, V, Float) -> V): V {
    val index = binarySearch { time(it).compareTo(at) }
    if (index >= 0) return value(this[index])
    val next = -index - 1
    if (next == 0) return initial
    val before = this[next - 1]
    if (next == size) return value(before)
    val after = this[next]
    return interpolate(value(before), value(after), (at - time(before)).toFloat() / (time(after) - time(before)))
}

private fun mix(from: Float, to: Float, part: Float) = from + (to - from) * part

data class PairRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    val x get() = (left + right) / 2
    val y get() = (top + bottom) / 2

    operator fun contains(point: PairPoint) = point.x in left..right && point.y in top..bottom

    companion object {
        val FULL = PairRect(0f, 0f, 1f, 1f)
    }
}

data class PairPoint(val x: Float, val y: Float)

data class PairGeometry(val aspect: Float) {
    fun inset(look: PairLook): PairRect {
        val side = look.size.coerceIn(PairLook.MIN_SIZE, PairLook.MAX_SIZE)
        val width = if (look.shape == PairShape.TALL) side else side / maxOf(1f, aspect)
        val height = if (look.shape == PairShape.TALL) side else side * minOf(1f, aspect)
        val x = look.x.coerceIn(width / 2, 1 - width / 2)
        val y = look.y.coerceIn(height / 2, 1 - height / 2)
        return PairRect(x - width / 2, y - height / 2, x + width / 2, y + height / 2)
    }

    fun slot(look: PairLook, index: Int): PairRect? {
        val firstSlot = (index == 0) != look.swapped
        return when (look.layout) {
            PairLayout.INSET -> if (firstSlot) PairRect.FULL else inset(look)
            PairLayout.FIRST -> PairRect.FULL.takeIf { index == 0 }
            PairLayout.SECOND -> PairRect.FULL.takeIf { index == 1 }
            PairLayout.HALVES -> if (aspect >= 1) {
                if (firstSlot) PairRect(0f, 0f, .5f, 1f) else PairRect(.5f, 0f, 1f, 1f)
            } else {
                if (firstSlot) PairRect(0f, 0f, 1f, .5f) else PairRect(0f, .5f, 1f, 1f)
            }
        }
    }

    fun radius(look: PairLook) = if (look.shape == PairShape.CIRCLE) 1f else look.corner

    fun hitInset(look: PairLook, point: PairPoint): Boolean {
        if (look.layout != PairLayout.INSET) return false
        val rect = inset(look)
        if (point !in rect) return false
        val halfWidth = rect.width * aspect / 2
        val halfHeight = rect.height / 2
        val radius = minOf(halfWidth, halfHeight) * radius(look)
        val x = maxOf(0f, abs(point.x - rect.x) * aspect - halfWidth + radius)
        val y = maxOf(0f, abs(point.y - rect.y) - halfHeight + radius)
        return hypot(x, y) <= radius
    }

    fun window(rect: PairRect, sourceAspect: Float, framing: Framing, keepCenter: Boolean = false): PairRect {
        val target = rect.width * aspect / rect.height
        val width = minOf(1f, target / sourceAspect)
        val height = minOf(1f, sourceAspect / target)
        // Separando una ripresa, il nuovo spazio può essere più largo: serve più zoom per tenere il centro registrato.
        val zoom = if (keepCenter) maxOf(framing.zoom, width / (2 * minOf(framing.x, 1 - framing.x)),
            height / (2 * minOf(framing.y, 1 - framing.y))).coerceIn(1f, 4f) else framing.zoom.coerceIn(1f, 4f)
        val w = width / zoom
        val h = height / zoom
        val x = framing.x.coerceIn(w / 2, 1 - w / 2)
        val y = framing.y.coerceIn(h / 2, 1 - h / 2)
        return PairRect(x - w / 2, y - h / 2, x + w / 2, y + h / 2)
    }

    /** Le bande del filmato intero restano se l'inquadratura è quella di partenza. */
    fun fit(sourceAspect: Float): PairRect {
        val w = minOf(1f, sourceAspect / aspect)
        val h = minOf(1f, aspect / sourceAspect)
        return PairRect((1 - w) / 2, (1 - h) / 2, (1 + w) / 2, (1 + h) / 2)
    }

    /**
     * Che parte dell'immagine già adattata al montaggio va in [rect]. Senza inquadratura ([framed]) e a tutto schermo resta com'è, con le sue bande.
     */
    fun crop(rect: PairRect, sourceAspect: Float, framing: Framing, framed: Boolean): PairRect {
        if (rect == PairRect.FULL && framing == Framing() && !framed) return PairRect.FULL
        val content = fit(sourceAspect)
        val window = window(rect, sourceAspect, framing, keepCenter = framed)
        return PairRect(content.left + window.left * content.width, content.top + window.top * content.height,
            content.left + window.right * content.width, content.top + window.bottom * content.height)
    }

    fun moveInset(look: PairLook, dx: Float, dy: Float, scale: Float = 1f): PairLook {
        val previous = inset(look)
        val moved = look.copy(x = previous.x + dx, y = previous.y + dy, size = (look.size * scale).coerceIn(PairLook.MIN_SIZE, PairLook.MAX_SIZE))
        val fitted = inset(moved)
        return moved.copy(x = fitted.x, y = fitted.y)
    }

    fun moveFraming(look: PairLook, index: Int, source: Float, dx: Float, dy: Float, scale: Float): PairLook {
        val rect = slot(look, index) ?: return look
        val current = look.framing(index)
        val previous = window(rect, source, current)
        val next = Framing(
            previous.x - dx / rect.width * previous.width,
            previous.y - dy / rect.height * previous.height,
            (current.zoom * scale).coerceIn(1f, 4f),
        )
        val fitted = window(rect, source, next)
        return look.withFraming(index, Framing(fitted.x, fitted.y, next.zoom))
    }
}
