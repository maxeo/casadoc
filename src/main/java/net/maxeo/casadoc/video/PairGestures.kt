package net.maxeo.casadoc.video

import kotlin.math.abs
import kotlin.math.hypot

internal sealed interface PairTarget {
    data object Inset : PairTarget
    /** Un angolo del riquadro: lo ingrandisce tenendo le proporzioni. */
    data object Corner : PairTarget
    /** La linea fra le due metà. */
    data object Line : PairTarget
    data class Shot(val index: Int) : PairTarget
}

/** Un passo del gesto: spostamento in parti del fotogramma, ingrandimento, gradi in senso orario e il punto fra le dita. */
internal data class PairStep(
    val dx: Float, val dy: Float, val zoom: Float = 1f, val multiple: Boolean = false, val turn: Float = 0f, val at: PairPoint = PairPoint(.5f, .5f),
)

/** Le maniglie del riquadro, che stanno sui suoi angoli, si prendono anche da [reach] fuori. */
internal fun PairGeometry.corner(look: PairLook, point: PairPoint, reach: Float): Boolean {
    if (look.layout != PairLayout.INSET) return false
    val rect = inset(look)
    // in un riquadro piccolo gli angoli non devono prendersi tutto il posto
    val near = minOf(reach, maxOf(reach / 2, minOf(rect.width * aspect, rect.height) / 3))
    return listOf(rect.left, rect.right).any { x -> listOf(rect.top, rect.bottom).any { y -> hypot((point.x - x) * aspect, point.y - y) < near } }
}

/** [reach] è quanto vicino alla linea basta toccare, in altezze del fotogramma. */
internal fun PairGeometry.target(look: PairLook, point: PairPoint, reach: Float = 0f): PairTarget? {
    if (point !in PairRect.FULL) return null
    if (look.layout == PairLayout.HALVES) {
        val side = line(look).side(point)
        return if (abs(side) < reach) PairTarget.Line else PairTarget.Shot(if ((side < 0) != look.swapped) 0 else 1)
    }
    if (hitInset(look, point)) return PairTarget.Inset
    return (0..1).firstOrNull { index ->
        val rect = slot(look, index)
        rect != null && point in rect && !look.inset(index)
    }?.let { PairTarget.Shot(it) }
}

internal fun PairGeometry.drag(
    look: PairLook, target: PairTarget, source: (Int) -> Float, step: PairStep,
): PairLook = when (target) {
    PairTarget.Line -> moveLine(look, step.dx, step.dy, step.turn, step.at)
    PairTarget.Inset -> if (step.multiple) {
        val index = if (look.swapped) 0 else 1
        val resized = if (step.zoom == 1f) look else moveInset(look, 0f, 0f, step.zoom)
        if (step.dx == 0f && step.dy == 0f) resized else moveFraming(resized, index, source(index), step.dx, step.dy, 1f)
    } else moveInset(look, step.dx, step.dy)
    PairTarget.Corner -> {
        fun far(x: Float, y: Float) = hypot((x - look.x) * aspect, y - look.y).coerceAtLeast(.01f)
        moveInset(look, 0f, 0f, far(step.at.x, step.at.y) / far(step.at.x - step.dx, step.at.y - step.dy))
    }
    is PairTarget.Shot -> if (step.multiple) moveFraming(look, target.index, source(target.index), step.dx, step.dy, step.zoom) else look
}
