package net.maxeo.casadoc.video

/** I tempi arrivano dai fotogrammi della prima ripresa; il PTS iniziale si aggiunge alla chiusura del file. */
internal class PairCapture(initial: PairLook) {
    var initial = initial
        private set
    private val samples = ArrayList<PairMove>()
    private var last: PairMove? = null

    fun sample(firstNs: Long, frameNs: Long, look: PairLook) {
        if (firstNs <= 0 || frameNs < firstNs) {
            if (last == null) initial = look
            return
        }
        val at = (frameNs - firstNs) / 1_000
        val before = last
        val previous = before?.look ?: initial
        if (look == previous) return
        val mark = PairMove(at, look)
        if (!look.sameChoices(previous) || before == null || at - before.at > REST) {
            append(before)
            if (at > 0) append(PairMove((at - SAMPLE).coerceAtLeast(before?.at ?: 0), previous))
            append(mark)
        } else if (at - (samples.lastOrNull()?.at ?: 0) >= SAMPLE) {
            append(mark)
        }
        last = mark
    }

    private fun append(move: PairMove?) {
        if (move == null) return
        if (samples.lastOrNull()?.at == move.at) samples[samples.lastIndex] = move
        else samples += move
    }

    fun moves(start: Long, end: Long): List<PairMove> {
        append(last)
        val valid = samples.filter { it.at < end - start }
        if (valid.all { it.look == initial }) return emptyList()
        return thinMoves(valid).map { it.copy(at = start + it.at) }
    }

    private companion object {
        const val SAMPLE = 67_000L
        const val REST = 160_000L
    }
}

/** Conserva le svolte e i cambi che scattano; scarta i campioni quasi allineati tra loro. */
internal fun thinMoves(points: List<PairMove>, tolerance: Float = .0015f): List<PairMove> {
    if (points.size < 3) return points
    val anchors = buildList {
        add(0)
        for (i in 1 until points.size) {
            if (!points[i - 1].look.sameChoices(points[i].look)) {
                if (last() != i - 1) add(i - 1)
                add(i)
            } else if (i - last() >= 180) {
                // Limita il lavoro alla chiusura anche per le riprese lunghe.
                add(i)
            }
        }
        if (last() != points.lastIndex) add(points.lastIndex)
    }
    val keep = BooleanArray(points.size)
    anchors.forEach { keep[it] = true }
    val ranges = ArrayDeque(anchors.zipWithNext())
    while (ranges.isNotEmpty()) {
        val (left, right) = ranges.removeLast()
        val a = points[left]
        val b = points[right]
        var furthest = -1
        var distance = tolerance
        for (i in left + 1 until right) {
            val p = points[i]
            val part = (p.at - a.at).toFloat() / (b.at - a.at)
            val error = p.look.distance(a.look.interpolate(b.look, part))
            if (error > distance) {
                distance = error
                furthest = i
            }
        }
        if (furthest >= 0) {
            keep[furthest] = true
            ranges.addLast(left to furthest)
            ranges.addLast(furthest to right)
        }
    }
    return points.filterIndexed { index, _ -> keep[index] }
}
