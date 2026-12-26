package net.maxeo.casadoc.video

internal sealed interface PairTarget {
    data object Inset : PairTarget
    data class Shot(val index: Int) : PairTarget
}

internal fun PairGeometry.target(look: PairLook, point: PairPoint): PairTarget? {
    if (point !in PairRect.FULL) return null
    if (hitInset(look, point)) return PairTarget.Inset
    return (0..1).firstOrNull { index ->
        val rect = slot(look, index)
        rect != null && point in rect && (look.layout != PairLayout.INSET || rect == PairRect.FULL)
    }?.let { PairTarget.Shot(it) }
}

internal fun PairGeometry.drag(
    look: PairLook, target: PairTarget, source: (Int) -> Float, dx: Float, dy: Float, zoom: Float, multiple: Boolean,
): PairLook = when (target) {
    PairTarget.Inset -> if (multiple) {
        val index = if (look.swapped) 0 else 1
        val resized = if (zoom == 1f) look else moveInset(look, 0f, 0f, zoom)
        if (dx == 0f && dy == 0f) resized else moveFraming(resized, index, source(index), dx, dy, 1f)
    } else moveInset(look, dx, dy)
    is PairTarget.Shot -> if (multiple) moveFraming(look, target.index, source(target.index), dx, dy, zoom) else look
}
