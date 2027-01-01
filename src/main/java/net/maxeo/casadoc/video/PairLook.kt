package net.maxeo.casadoc.video

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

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
    /** Fra le due metà: dove passa la linea, da un bordo all'altro. */
    val split: Float = .5f,
    /** Di quanti gradi è girata la linea, in senso orario: può fare più di un giro, e nei movimenti si vede. */
    val tilt: Float = 0f,
    /** Quanto sfuma il bordo del riquadro, o la linea fra le due metà. */
    val feather: Float = 0f,
    /** Quanto copre il riquadro: a 0 non si vede. */
    val opacity: Float = 1f,
) {
    /** La maschera non è netta: le due riprese si mescolano. */
    val soft get() = layout == PairLayout.HALVES && feather > 0 || layout == PairLayout.INSET && (feather > 0 || opacity < 1)

    /** Lasciando la linea quasi a metà o quasi dritta (o a 45°) ci va del tutto. */
    fun settled(): PairLook {
        val step = (tilt / 45).roundToInt() * 45f
        return copy(split = if (abs(split - .5f) < .02f) .5f else split, tilt = if (abs(tilt - step) < 3) step else tilt)
    }

    /** Se la ripresa [index] è quella nel riquadro. */
    fun inset(index: Int) = layout == PairLayout.INSET && (index == 0) == swapped

    /** La ripresa davanti all'altra, l'unica a cui si può togliere un colore: quella nel riquadro, o la seconda a tutto schermo. Null se nessuna. */
    val front get() = when (layout) {
        PairLayout.INSET -> if (swapped) 0 else 1
        PairLayout.SECOND -> 1
        else -> null
    }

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
        split = mix(split, to.split, part), tilt = mix(tilt, to.tilt, part),
        feather = mix(feather, to.feather, part), opacity = mix(opacity, to.opacity, part),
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
        split = (split + (to.split - from.split)).coerceIn(MIN_SPLIT, 1 - MIN_SPLIT), tilt = tilt + (to.tilt - from.tilt),
        feather = (feather + (to.feather - from.feather)).coerceIn(0f, 1f), opacity = (opacity + (to.opacity - from.opacity)).coerceIn(0f, 1f),
    )

    internal fun distance(to: PairLook) = maxOf(
        abs(x - to.x), abs(y - to.y), abs(size - to.size), abs(corner - to.corner),
        abs(split - to.split), abs(tilt - to.tilt) / 180, abs(feather - to.feather), abs(opacity - to.opacity),
        abs(first.x - to.first.x), abs(first.y - to.first.y), abs(first.zoom - to.first.zoom) / 3,
        abs(other.x - to.other.x), abs(other.y - to.other.y), abs(other.zoom - to.other.zoom) / 3,
    )

    companion object {
        const val MIN_SIZE = .18f
        /** Un cerchio così copre tutto il fotogramma, anche da un angolo. */
        const val MAX_SIZE = 5f
        const val MIN_SPLIT = .15f
        const val ACCENT = 0xFF0B6B88
    }
}

/** Movimenti ordinati per istante del file della prima ripresa, in microsecondi. */
data class PairMove(val at: Long, val look: PairLook)

fun PairTrack.lookAt(at: Long): PairLook = moves.sample(at, look, PairMove::at, PairMove::look, PairLook::interpolate)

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

/**
 * La linea fra le due metà: la prima sta dove [side] è negativo. Le misure sono in altezze del fotogramma, così gli angoli sono quelli veri.
 */
class PairLine(val x: Float, val y: Float, private val offset: Float, private val aspect: Float) {
    val straight get() = abs(x) < .0001f || abs(y) < .0001f
    /** La distanza della linea dall'angolo in alto a sinistra, lungo la sua perpendicolare. */
    val reach get() = x * aspect / 2 + y / 2 + offset

    fun side(point: PairPoint) = x * (point.x - .5f) * aspect + y * (point.y - .5f) - offset

    /** La parte del fotogramma dalla parte di [first], come poligono. */
    fun region(first: Boolean): List<PairPoint> {
        val sign = if (first) 1 else -1
        return buildList {
            for (i in CORNERS.indices) {
                val a = CORNERS[i]
                val b = CORNERS[(i + 1) % CORNERS.size]
                val from = side(a) * sign
                val to = side(b) * sign
                if (from <= 0) add(a)
                if (from < 0 && to > 0 || from > 0 && to < 0) {
                    val part = from / (from - to)
                    add(PairPoint(a.x + (b.x - a.x) * part, a.y + (b.y - a.y) * part))
                }
            }
        }
    }

    /** I due punti in cui tocca i bordi. */
    fun ends(): Pair<PairPoint, PairPoint>? {
        val near = region(true).filter { abs(side(it)) < .0005f }
        val from = near.firstOrNull() ?: return null
        return from to near.maxBy { hypot((it.x - from.x) * aspect, it.y - from.y) }
    }

    private companion object {
        val CORNERS = listOf(PairPoint(0f, 0f), PairPoint(1f, 0f), PairPoint(1f, 1f), PairPoint(0f, 1f))
    }
}

data class PairGeometry(val aspect: Float) {
    /** A riposo divide il lato lungo; girandola resta sempre dentro il fotogramma, perché [PairLook.split] conta sulla sua perpendicolare. */
    fun line(look: PairLook): PairLine = normal(look.tilt).let { (x, y) -> PairLine(x, y, (look.split - .5f) * extent(x, y), aspect) }

    private fun normal(tilt: Float): Pair<Float, Float> {
        val angle = Math.toRadians(tilt.toDouble())
        val along = cos(angle).toFloat()
        val across = sin(angle).toFloat()
        return if (aspect >= 1) along to across else -across to along
    }

    private fun extent(x: Float, y: Float) = abs(x) * aspect + abs(y)

    /** La linea segue le dita: si sposta con loro e gira attorno a [at], dove sono adesso. */
    fun moveLine(look: PairLook, dx: Float, dy: Float, turn: Float, at: PairPoint): PairLook {
        val far = line(look).side(PairPoint(at.x - dx, at.y - dy))
        val tilt = look.tilt + turn
        val (x, y) = normal(tilt)
        val offset = x * (at.x - .5f) * aspect + y * (at.y - .5f) - far
        return look.copy(split = (.5f + offset / extent(x, y)).coerceIn(PairLook.MIN_SPLIT, 1 - PairLook.MIN_SPLIT), tilt = tilt)
    }

    /** Può uscire dai bordi: il centro resta dentro, così si riprende sempre col dito. */
    fun inset(look: PairLook): PairRect {
        val side = look.size.coerceIn(PairLook.MIN_SIZE, PairLook.MAX_SIZE)
        val width = if (look.shape == PairShape.TALL) side else side / maxOf(1f, aspect)
        val height = if (look.shape == PairShape.TALL) side else side * minOf(1f, aspect)
        return PairRect(look.x - width / 2, look.y - height / 2, look.x + width / 2, look.y + height / 2)
    }

    fun slot(look: PairLook, index: Int): PairRect? {
        val firstSlot = (index == 0) != look.swapped
        return when (look.layout) {
            PairLayout.INSET -> if (look.inset(index)) inset(look) else PairRect.FULL
            PairLayout.FIRST -> PairRect.FULL.takeIf { index == 0 }
            PairLayout.SECOND -> PairRect.FULL.takeIf { index == 1 }
            // con la linea obliqua è il rettangolo attorno alla sua parte, che poi si taglia sulla linea
            PairLayout.HALVES -> line(look).region(firstSlot).let { part ->
                PairRect(part.minOf { it.x }, part.minOf { it.y }, part.maxOf { it.x }, part.maxOf { it.y })
            }
        }
    }

    /** La parte della ripresa [index] quando le due si dividono il fotogramma. */
    fun region(look: PairLook, index: Int) = line(look).region((index == 0) != look.swapped)

    fun radius(look: PairLook) = if (look.shape == PairShape.CIRCLE) 1f else look.corner

    /** Quanto sfuma il bordo, in altezze del fotogramma: a 1 il riquadro sfuma fino al centro, e la linea per un quarto del lato corto. */
    fun feather(look: PairLook): Float = look.feather * if (look.layout == PairLayout.HALVES) minOf(aspect, 1f) / 4
        else inset(look).let { minOf(it.width * aspect, it.height) / 2 }

    /** Quanto è fuori dal riquadro [point], in altezze del fotogramma; dentro è negativo. */
    internal fun outside(look: PairLook, point: PairPoint): Float {
        val rect = inset(look)
        val halfWidth = rect.width * aspect / 2
        val halfHeight = rect.height / 2
        val radius = minOf(halfWidth, halfHeight) * radius(look)
        val x = abs(point.x - rect.x) * aspect - halfWidth + radius
        val y = abs(point.y - rect.y) - halfHeight + radius
        return hypot(maxOf(x, 0f), maxOf(y, 0f)) + minOf(maxOf(x, y), 0f) - radius
    }

    /**
     * Con la maschera sfumata, quanto si vede in [point] della ripresa nel riquadro, o fra le due metà della prima; [pixel] è un punto del video in
     * altezze. È la stessa formula dello shader di PlaceEffect.
     */
    fun cover(look: PairLook, point: PairPoint, pixel: Float): Float {
        val soft = feather(look)
        if (look.layout == PairLayout.HALVES) return 1 - smooth(-soft, soft, line(look).side(point) * if (look.swapped) -1 else 1)
        return look.opacity * (1 - smooth(-maxOf(soft, .75f * pixel), if (soft > 0) 0f else .75f * pixel, outside(look, point)))
    }

    private fun smooth(from: Float, to: Float, at: Float) = ((at - from) / (to - from)).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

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
     * Che parte dell'immagine già adattata al montaggio va in [rect]. Senza inquadratura ([framed]) e a tutto schermo resta com'è, con le sue bande;
     * una metà ([fill]) si riempie sempre.
     */
    fun crop(rect: PairRect, sourceAspect: Float, framing: Framing, framed: Boolean, fill: Boolean = false): PairRect {
        if (!fill && rect == PairRect.FULL && framing == Framing() && !framed) return PairRect.FULL
        val content = fit(sourceAspect)
        val window = window(rect, sourceAspect, framing, keepCenter = framed)
        return PairRect(content.left + window.left * content.width, content.top + window.top * content.height,
            content.left + window.right * content.width, content.top + window.bottom * content.height)
    }

    fun moveInset(look: PairLook, dx: Float, dy: Float, scale: Float = 1f): PairLook {
        return look.copy(x = (look.x + dx).coerceIn(0f, 1f), y = (look.y + dy).coerceIn(0f, 1f),
            size = (look.size * scale).coerceIn(PairLook.MIN_SIZE, PairLook.MAX_SIZE))
    }

    /** Dove si ferma lasciandolo: il riquadro uscito appena da un bordo ci si appoggia, la linea si raddrizza. */
    fun settled(look: PairLook): PairLook {
        if (look.layout == PairLayout.HALVES) return look.settled()
        if (look.layout != PairLayout.INSET) return look
        val rect = inset(look)
        fun back(from: Float, to: Float) = if (from < 0 && from > -EDGE) -from else if (to > 1 && to < 1 + EDGE) 1 - to else 0f
        return look.copy(x = look.x + back(rect.left, rect.right), y = look.y + back(rect.top, rect.bottom))
    }

    /** Trascinando il riquadro: vicino al centro o a un bordo del fotogramma ci va preciso, e dove si aggancia c'è una riga. */
    fun snapped(look: PairLook): PairSnap {
        val rect = inset(look)
        fun near(at: Float, size: Float) = listOf(.5f to .5f, size / 2 to 0f, 1 - size / 2 to 1f).filter { abs(at - it.first) < NEAR }.minByOrNull { abs(at - it.first) }
        val x = near(look.x, rect.width)
        val y = near(look.y, rect.height)
        return PairSnap(look.copy(x = x?.first ?: look.x, y = y?.first ?: look.y), x?.second, y?.second)
    }

    private companion object {
        const val EDGE = .03f
        const val NEAR = .012f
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

/** [look] agganciata; [x] e [y] sono le righe da mostrare, da 0 a 1. */
data class PairSnap(val look: PairLook, val x: Float?, val y: Float?)
