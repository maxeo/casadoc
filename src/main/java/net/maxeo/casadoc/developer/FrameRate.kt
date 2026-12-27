package net.maxeo.casadoc.developer

/** I fotogrammi disegnati negli ultimi istanti; i tempi sono in nanosecondi. */
class FrameRate {
    private val drawn = ArrayDeque<Long>()
    private val late = ArrayDeque<Long>()

    @Synchronized fun add(at: Long, isLate: Boolean) {
        drawn.addLast(at)
        if (isLate) late.addLast(at)
        // nessuno sta guardando: non si accumula
        while (drawn.size > MAX) drawn.removeFirst()
        while (late.size > MAX) late.removeFirst()
    }

    /** Quanti nell'ultimo secondo, e quanti in ritardo negli ultimi dieci. */
    @Synchronized fun read(now: Long): Pair<Int, Int> {
        while (drawn.isNotEmpty() && now - drawn.first() >= SECOND) drawn.removeFirst()
        while (late.isNotEmpty() && now - late.first() >= 10 * SECOND) late.removeFirst()
        return drawn.size to late.size
    }

    @Synchronized fun clear() {
        drawn.clear()
        late.clear()
    }

    private companion object {
        const val SECOND = 1_000_000_000L
        const val MAX = 3000
    }
}
