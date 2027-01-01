package net.maxeo.casadoc.video

/** Un tratto da [start] a [end], questo escluso, coi tempi del file della prima ripresa. */
data class PairSpan(val start: Long, val end: Long) {
    operator fun contains(at: Long) = at in start until end
}

/** Un tratto in cui si vedono sempre le stesse riprese, nello stesso ordine. */
data class PairView(val span: PairSpan, val layout: PairLayout)

/** Le modifiche a un tratto di un pezzo con due camere, senza dividerlo: fuori dal tratto resta tutto com'è. */
object PairEdits {
    /** In fondo al pezzo più vicino di così non resta niente da cambiare. */
    private const val LAST = 50_000L

    /** Che cosa si vede: in una ripresa sola l'ordine non conta. */
    private fun PairLook.seen() = layout to (swapped && (layout == PairLayout.INSET || layout == PairLayout.HALVES))

    /** Il pezzo diviso dove cambia la vista. Forma, bordo e movimenti non dividono. */
    fun views(second: PairTrack, clip: PairSpan): List<PairView> = buildList {
        var from = clip.start
        var look = second.lookAt(clip.start)
        for (move in second.moves) if (move.at > clip.start && move.at < clip.end && move.look.seen() != look.seen()) {
            add(PairView(PairSpan(from, move.at), look.layout))
            from = move.at
            look = move.look
        }
        add(PairView(PairSpan(from, clip.end), look.layout))
    }

    /** Da [at] al prossimo cambio di vista, o alla fine del pezzo. In fondo, dove non resta niente, vale il tratto che finisce lì. */
    fun fromHere(views: List<PairView>, at: Long): PairSpan {
        val end = views.last().span.end
        val span = views.lastOrNull { it.span.start <= at }?.span ?: views.first().span
        return if (end - at < LAST) views.last().span else span.copy(start = maxOf(at, span.start))
    }

    /** Dove del pezzo ci sono tutte e due le riprese; null se la seconda ([otherLength], 0 se non si sa) non c'è mai. */
    fun covered(clip: Clip, otherLength: Long): PairSpan? {
        val span = SecondSpan.of(clip, otherLength)?.takeIf { it.shown > 0 } ?: return null
        return PairSpan(clip.start + if (span.lead > SecondSpan.HOLD) span.lead else 0, clip.end - if (span.tail > SecondSpan.HOLD) span.tail else 0)
    }

    /**
     * Cambia le disposizioni di [span] con [change]. Ai due bordi si scrivono due campioni a un microsecondo l'uno dall'altro: il salto resta lì
     * e i movimenti prima e dopo sono gli stessi, anche riallungando il pezzo.
     */
    fun <T : PairTrack> edit(second: T, span: PairSpan, change: (PairLook) -> PairLook): T {
        if (span.end <= span.start) return second
        val moves = second.moves
        val edges = listOf(span.start - 1, span.start, span.end - 1, span.end).filter { it >= 0 }
        // prima del primo campione vale la disposizione di partenza: aggiungendone uno lì nascerebbe un movimento che non c'era
        val first = moves.firstOrNull()?.takeIf { it.at > 0 && it.look != second.look && edges.first() < it.at }
        val times = (edges + listOfNotNull(first?.let { it.at - 1 })).distinct().filter { time -> moves.binarySearch { it.at.compareTo(time) } < 0 }
        val all = (moves + times.map { PairMove(it, second.lookAt(it)) }).sortedBy { it.at }
        val next = all.map { if (it.at in span) it.copy(look = change(it.look)) else it }
        @Suppress("UNCHECKED_CAST")
        return if (next == all) second else second.with(second.look, next) as T
    }

    /** Quello che si è spostato da [from] a [to] si sposta di altrettanto in tutto [span]: i movimenti restano. */
    fun <T : PairTrack> shift(second: T, span: PairSpan, from: PairLook, to: PairLook) =
        if (from == to) second else edit(second, span) { it.shifted(from, to) }

    /** In [span] si vede [layout]; con due riprese in vista l'ordine è quello di [shown], così non saltano fuori cambi nascosti. */
    fun <T : PairTrack> show(second: T, span: PairSpan, layout: PairLayout, shown: PairLook) = edit(second, span) {
        val both = layout == PairLayout.INSET || layout == PairLayout.HALVES
        it.copy(layout = layout, swapped = if (both) shown.swapped else it.swapped)
    }

    fun <T : PairTrack> swap(second: T, span: PairSpan) = edit(second, span) { it.copy(swapped = !it.swapped) }

    /**
     * Riquadro o linea, quello che si vede con [layout], tornano al loro posto in [span]: così si ritrovano anche da fuori schermo. L'inquadratura torna intera solo se nel tratto sta
     * ferma: quella che segue un volto continua a seguirlo.
     */
    fun <T : PairTrack> reset(second: T, span: PairSpan, layout: PairLayout): T {
        val start = PairLook()
        val looks = second.moves.filter { it.at in span }.map { it.look } + second.lookAt(span.start) + second.lookAt(span.end - 1)
        val still = (0..1).map { i -> looks.all { it.framing(i) == looks.first().framing(i) } }
        return edit(second, span) { look ->
            val placed = when (layout) {
                PairLayout.INSET -> look.copy(x = start.x, y = start.y, size = start.size)
                PairLayout.HALVES -> look.copy(split = start.split, tilt = start.tilt)
                else -> look
            }
            placed.copy(first = if (still[0]) start.first else look.first, other = if (still[1]) start.other else look.other)
        }
    }
}

/** La ripresa che sta sopra nel pezzo [id], di A o di un'altra traccia; null se non c'è più. */
internal fun VideoProject.pair(id: String): PairTrack? = OverlayEdits.find(this, id) ?: clips.find { it.id == id }?.second

internal fun VideoProject.with(id: String, pair: PairTrack): VideoProject =
    if (pair is Overlay) OverlayEdits.change(this, id) { it.with(pair.look, pair.moves) }
    else Edits.second(this, clips.indexOfFirst { it.id == id }) { it.with(pair.look, pair.moves) }
