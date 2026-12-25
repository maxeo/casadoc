package net.maxeo.casadoc.retouch

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Un movimento del piano: x' = a·x + b·y + c, y' = d·x + e·y + f. */
data class Affine(val a: Double, val b: Double, val c: Double, val d: Double, val e: Double, val f: Double) {
    fun x(x: Double, y: Double) = a * x + b * y + c
    fun y(x: Double, y: Double) = d * x + e * y + f

    /** Prima questo, poi [next]. */
    fun then(next: Affine) = Affine(
        next.a * a + next.b * d, next.a * b + next.b * e, next.a * c + next.b * f + next.c,
        next.d * a + next.e * d, next.d * b + next.e * e, next.d * c + next.e * f + next.f,
    )

    fun inverse(): Affine {
        val det = a * e - b * d
        return Affine(e / det, -b / det, (b * f - c * e) / det, -d / det, a / det, (c * d - a * f) / det)
    }

    /** Il rettangolo che contiene [box] dopo il movimento. */
    fun around(box: Box): Box {
        val xs = box.corners().map { (x, y) -> x(x, y) }
        val ys = box.corners().map { (x, y) -> y(x, y) }
        return Box(xs.min(), ys.min(), xs.max(), ys.max())
    }

    companion object {
        fun move(x: Double, y: Double) = Affine(1.0, 0.0, x, 0.0, 1.0, y)
        fun scale(s: Double) = Affine(s, 0.0, 0.0, 0.0, s, 0.0)

        /** Gira in senso orario di [degrees] intorno a un punto. */
        fun turn(degrees: Double, x: Double, y: Double): Affine {
            val r = degrees * PI / 180
            return move(-x, -y).then(Affine(cos(r), -sin(r), 0.0, sin(r), cos(r), 0.0)).then(move(x, y))
        }
    }
}

data class Box(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    val width get() = right - left
    val height get() = bottom - top
    fun corners() = listOf(left to top, right to top, right to bottom, left to bottom)
    fun moved(x: Double, y: Double) = Box(left + x, top + y, right + x, bottom + y)
    fun toward(o: Box, t: Double) = Box(left + (o.left - left) * t, top + (o.top - top) * t, right + (o.right - right) * t, bottom + (o.bottom - bottom) * t)
}

/** Le proporzioni del ritaglio; [ratio] è larghezza su altezza, coricata. */
enum class CropShape(val ratio: Double?) { FREE(null), ORIGINAL(null), SQUARE(1.0), FOUR_THREE(4.0 / 3), SIXTEEN_NINE(16.0 / 9) }

/** Da dove si prende il ritaglio: gli angoli, i lati, o il centro per spostarlo. */
enum class Grip(val x: Int, val y: Int) {
    TOP_LEFT(-1, -1), TOP_RIGHT(1, -1), BOTTOM_RIGHT(1, 1), BOTTOM_LEFT(-1, 1), LEFT(-1, 0), TOP(0, -1), RIGHT(1, 0), BOTTOM(0, 1), WHOLE(0, 0)
}

/**
 * Le modifiche a una foto. Prima si specchia ([mirrored], in orizzontale) e si gira di [quarters] quarti in senso orario, poi si raddrizza
 * di [angle] gradi intorno al centro, poi si ritaglia. [crop] è in punti della foto girata, com'è stato chiesto: quello vero, senza
 * angoli vuoti, lo dà [frame].
 */
data class Retouch(
    val quarters: Int = 0, val mirrored: Boolean = false, val angle: Double = 0.0, val crop: Box? = null,
    val shape: CropShape = CropShape.FREE, val tall: Boolean = false, val look: Look = Look(),
)

/** Le modifiche [r] su una foto di [width] × [height] punti, già raddrizzata secondo il suo EXIF. */
class Geometry(private val width: Int, private val height: Int, private val r: Retouch) {
    /** Le misure della foto girata. */
    val w = if (r.quarters % 2 == 0) width.toDouble() else height.toDouble()
    val h = if (r.quarters % 2 == 0) height.toDouble() else width.toDouble()
    private val whole = Box(0.0, 0.0, w, h)

    /** Dai punti della foto a quelli della foto girata e raddrizzata, prima del ritaglio. */
    val placed: Affine = run {
        val (sw, sh) = width.toDouble() to height.toDouble()
        val mirror = if (r.mirrored) Affine(-1.0, 0.0, sw, 0.0, 1.0, 0.0) else Affine.move(0.0, 0.0)
        val turn = when (r.quarters) {
            1 -> Affine(0.0, -1.0, sh, 1.0, 0.0, 0.0)
            2 -> Affine(-1.0, 0.0, sw, 0.0, -1.0, sh)
            3 -> Affine(0.0, 1.0, 0.0, -1.0, 0.0, sw)
            else -> Affine.move(0.0, 0.0)
        }
        val straight = mirror.then(turn)
        if (r.angle == 0.0) straight else straight.then(Affine.turn(r.angle, w / 2, h / 2))
    }

    /** Il ritaglio vero: quello chiesto, rimpicciolito verso il centro quanto basta perché non prenda gli angoli vuoti. A foto dritta sono punti interi. */
    val frame: Box = (r.crop ?: whole).let { wanted ->
        if (r.angle == 0.0) {
            val left = wanted.left.roundToInt().coerceIn(0, w.toInt() - 1)
            val top = wanted.top.roundToInt().coerceIn(0, h.toInt() - 1)
            Box(left.toDouble(), top.toDouble(), wanted.right.roundToInt().coerceIn(left + 1, w.toInt()).toDouble(), wanted.bottom.roundToInt().coerceIn(top + 1, h.toInt()).toDouble())
        } else held(largest(wanted.width / wanted.height), wanted)
    }

    val outWidth = floor(frame.width + 1e-6).toInt().coerceAtLeast(1)
    val outHeight = floor(frame.height + 1e-6).toInt().coerceAtLeast(1)

    /** Dai punti della foto a quelli della copia. */
    val output: Affine get() = placed.then(Affine.move(-frame.left, -frame.top))

    val straight get() = r.angle == 0.0
    private val full get() = straight && frame == whole

    /** Non cambierebbe niente. */
    val untouched get() = full && r.quarters == 0 && !r.mirrored && r.look.neutral

    /** Soltanto girata di quarti: basta scriverlo nell'orientamento EXIF. */
    val onlyTurned get() = full && r.quarters != 0 && !r.mirrored && r.look.neutral

    /** Larghezza su altezza che il ritaglio deve tenere, o null se è libero. */
    val ratio: Double? get() = if (r.shape == CropShape.ORIGINAL) w / h else r.shape.ratio?.let { if (r.tall) 1 / it else it }

    /** Il ritaglio più grande con questa proporzione, al centro. */
    fun largest(ratio: Double): Box {
        val a = r.angle * PI / 180
        val (c, s) = abs(cos(a)) to abs(sin(a))
        // mezzo punto di margine: sul bordo la foto inclinata sfuma nel vuoto
        val edge = if (straight) 0.0 else 1.0
        val half = min((w / 2 - edge) / (ratio * c + s), (h / 2 - edge) / (ratio * s + c)).coerceAtLeast(0.001)
        return Box(w / 2 - half * ratio, h / 2 - half, w / 2 + half * ratio, h / 2 + half)
    }

    private fun inside(b: Box): Boolean {
        val back = Affine.turn(-r.angle, w / 2, h / 2)
        val edge = if (straight) -1e-6 else 1.0 - 1e-6
        return b.corners().all { (x, y) -> back.x(x, y) in edge..w - edge && back.y(x, y) in edge..h - edge }
    }

    /** [wanted], o il più vicino andando da [from], che va bene, verso di lui. */
    private fun held(from: Box, wanted: Box): Box {
        if (inside(wanted)) return wanted
        var good = 0.0
        var bad = 1.0
        repeat(40) { ((good + bad) / 2).let { if (inside(from.toward(wanted, it))) good = it else bad = it } }
        return from.toward(wanted, good)
    }

    /** Il ritaglio dopo aver trascinato [grip] di ([dx], [dy]) punti a partire da [start], che era quello mostrato. */
    fun dragged(start: Box, grip: Grip, dx: Double, dy: Double): Box {
        val least = (min(w, h) / 20).coerceIn(1.0, 64.0)
        val ratio = ratio
        if (grip == Grip.WHOLE) {
            val x = dx.coerceIn(minOf(0.0, -start.left), maxOf(0.0, w - start.right))
            val y = dy.coerceIn(minOf(0.0, -start.top), maxOf(0.0, h - start.bottom))
            // un verso per volta: arrivato a un bordo inclinato scivola lungo l'altro
            val across = held(start, start.moved(x, 0.0))
            return held(across, across.moved(0.0, y))
        }
        if (ratio == null) {
            fun across(b: Box) = when (grip.x) {
                -1 -> b.copy(left = (start.left + dx).coerceIn(0.0, maxOf(0.0, start.right - least)))
                1 -> b.copy(right = (start.right + dx).coerceIn(minOf(w, start.left + least), w))
                else -> b
            }
            fun down(b: Box) = when (grip.y) {
                -1 -> b.copy(top = (start.top + dy).coerceIn(0.0, maxOf(0.0, start.bottom - least)))
                1 -> b.copy(bottom = (start.bottom + dy).coerceIn(minOf(h, start.top + least), h))
                else -> b
            }
            val first = held(start, across(start))
            return held(first, down(first))
        }
        val byWidth = start.width + grip.x * dx
        val byHeight = (start.height + grip.y * dy) * ratio
        val width = (if (grip.y == 0) byWidth else if (grip.x == 0) byHeight else (byWidth + byHeight) / 2).coerceAtLeast(least * maxOf(1.0, ratio))
        val height = width / ratio
        // il lato o l'angolo di fronte resta fermo
        val left = when (grip.x) { -1 -> start.right - width; 1 -> start.left; else -> (start.left + start.right - width) / 2 }
        val top = when (grip.y) { -1 -> start.bottom - height; 1 -> start.top; else -> (start.top + start.bottom - height) / 2 }
        return held(start, Box(left, top, left + width, top + height))
    }
}

/** La foto, com'è adesso, girata di un quarto in senso orario. */
fun Retouch.turned(width: Int, height: Int): Retouch {
    val h = Geometry(width, height, this).h
    return copy(quarters = (quarters + 1) % 4, crop = crop?.let { Box(h - it.bottom, it.left, h - it.top, it.right) }, tall = !tall)
}

/** La foto, com'è adesso, vista allo specchio. */
fun Retouch.flipped(width: Int, height: Int): Retouch {
    val w = Geometry(width, height, this).w
    return copy(quarters = (4 - quarters) % 4, mirrored = !mirrored, angle = if (angle == 0.0) 0.0 else -angle, crop = crop?.let { Box(w - it.right, it.top, w - it.left, it.bottom) })
}

/** Le proporzioni [shape], in piedi se [tall]: il ritaglio più grande che ci sta. */
fun Retouch.shaped(width: Int, height: Int, shape: CropShape, tall: Boolean = this.tall): Retouch {
    val next = copy(shape = shape, tall = tall)
    val g = Geometry(width, height, next)
    return next.copy(crop = if (shape == CropShape.FREE) crop else g.ratio?.let(g::largest))
}

/** Le modifiche fatte fin qui, da annullare e ripristinare. */
data class Steps<T>(val now: T, private val past: List<T> = emptyList(), private val future: List<T> = emptyList()) {
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()

    /** Un passo nuovo: da [before], com'era prima del gesto, a [next]. */
    fun add(next: T, before: T = now) = if (next == before) copy(now = next) else Steps(next, (past + before).takeLast(100))
    fun undo() = if (canUndo) Steps(past.last(), past.dropLast(1), future + now) else this
    fun redo() = if (canRedo) Steps(future.last(), past + now, future.dropLast(1)) else this
}
