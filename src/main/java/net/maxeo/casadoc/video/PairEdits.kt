package net.maxeo.casadoc.video

/** Un tratto da [start] a [end], questo escluso, coi tempi del file della prima ripresa. */
data class PairSpan(val start: Long, val end: Long) {
    operator fun contains(at: Long) = at in start until end
}

/** Un tratto in cui si vedono sempre le stesse riprese, nello stesso ordine. */
data class PairView(val span: PairSpan, val layout: PairLayout)

/**
 * Le modifiche a come stanno insieme due riprese: valgono sempre per tutto il pezzo. Chi le vuole da un certo punto in poi divide il pezzo lì, e cambia la
 * seconda parte.
 */
object PairEdits {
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

    /**
     * Gli istanti dentro [clip] dove l'aspetto cambia di colpo, coi tempi del suo file: nei montaggi di prima una modifica valeva da un punto in poi. Quelli troppo
     * vicini a un bordo per dividere lì non contano.
     */
    fun changes(second: PairTrack, clip: FileSpan): List<Long> {
        val room = clip.covers(Edits.SHORTEST)
        var last = clip.start
        return buildList {
            for (i in second.moves.indices) {
                val at = second.moves[i].at
                if (at < last + room || at > clip.end - room || !second.jumps(i)) continue
                add(at)
                last = at
            }
        }
    }

    private fun PairTrack.before(i: Int) = if (i == 0) look else moves[i - 1].look

    /** Il campione [i] non è la fine di un movimento: lì si passa di colpo a un altro aspetto. */
    private fun PairTrack.jumps(i: Int) = before(i).let { it != moves[i].look && (i == 0 || moves[i].at - moves[i - 1].at <= 1 || !it.sameChoices(moves[i].look)) }

    /** Dove del pezzo ci sono tutte e due le riprese; null se la seconda ([otherLength], 0 se non si sa) non c'è mai. */
    fun covered(clip: Clip, otherLength: Long): PairSpan? {
        val span = SecondSpan.of(clip, otherLength)?.takeIf { it.shown > 0 } ?: return null
        return PairSpan(clip.start + if (span.lead > SecondSpan.HOLD) span.lead else 0, clip.end - if (span.tail > SecondSpan.HOLD) span.tail else 0)
    }

    /** Cambia ogni disposizione di [second] con [change]; anche quelle fuori dal pezzo, che riallungandolo tornano a vedersi. */
    fun <T : PairTrack> edit(second: T, change: (PairLook) -> PairLook): T {
        val look = change(second.look)
        val moves = second.moves.map { it.copy(look = change(it.look)) }
        return second.next(look, moves)
    }

    private fun <T : PairTrack> T.next(look: PairLook, moves: List<PairMove>): T {
        val kept = if (moves.all { it.look == look }) emptyList() else moves
        @Suppress("UNCHECKED_CAST")
        return if (look == this.look && kept == this.moves) this else with(look, kept) as T
    }

    /** Una delle misure di una disposizione. */
    private class Part(val of: (PairLook) -> Float, val put: PairLook.(Float) -> PairLook)

    private val PARTS = listOf(
        Part({ it.x }) { copy(x = it) }, Part({ it.y }) { copy(y = it) }, Part({ it.size }) { copy(size = it) }, Part({ it.corner }) { copy(corner = it) },
        Part({ it.split }) { copy(split = it) }, Part({ it.tilt }) { copy(tilt = it) }, Part({ it.feather }) { copy(feather = it) }, Part({ it.opacity }) { copy(opacity = it) },
        Part({ it.first.x }) { copy(first = first.copy(x = it)) }, Part({ it.first.y }) { copy(first = first.copy(y = it)) }, Part({ it.first.zoom }) { copy(first = first.copy(zoom = it)) },
        Part({ it.other.x }) { copy(other = other.copy(x = it)) }, Part({ it.other.y }) { copy(other = other.copy(y = it)) }, Part({ it.other.zoom }) { copy(other = other.copy(zoom = it)) },
    )

    /**
     * Quello che è cambiato da [from] a [to] cambia in tutto il pezzo, e solo quello. Una misura che sta ferma diventa quella di [to], anche dove prima ce n'era
     * un'altra; una che si muove, come l'inquadratura che segue un volto, si sposta di altrettanto e continua a muoversi.
     */
    fun <T : PairTrack> shift(second: T, from: PairLook, to: PairLook): T {
        if (from == to) return second
        val touched = PARTS.filter { it.of(from) != it.of(to) }
        fun moved(part: List<PairLook>): List<PairLook> {
            val still = touched.filter { p -> part.all { p.of(it) == p.of(part[0]) } }
            return part.map { still.fold(it.shifted(from, to)) { look, p -> p.put(look, p.of(to)) } }
        }
        // da un salto all'altro è un tratto: dentro si guarda che cosa si muove
        val parts = ArrayList<MutableList<PairLook>>()
        second.moves.forEachIndexed { i, m -> if (i == 0 || second.jumps(i)) parts += mutableListOf(m.look) else parts.last() += m.look }
        val looks = parts.flatMap(::moved)
        return second.next(moved(listOf(second.look)).single(), second.moves.mapIndexed { i, m -> m.copy(look = looks[i]) })
    }

    /** Si vede [layout]; dove prima si vedeva una ripresa sola l'ordine diventa quello di [shown], così non saltano fuori cambi nascosti. */
    fun <T : PairTrack> show(second: T, layout: PairLayout, shown: PairLook) = edit(second) {
        it.copy(layout = layout, swapped = if (layout.both && !it.layout.both) shown.swapped else it.swapped)
    }

    private val PairLayout.both get() = this == PairLayout.INSET || this == PairLayout.HALVES

    fun <T : PairTrack> swap(second: T) = edit(second) { it.copy(swapped = !it.swapped) }

    /**
     * Riquadro o linea, quello che si vede con [layout], tornano al loro posto: così si ritrovano anche da fuori schermo. L'inquadratura torna intera solo se sta
     * ferma: quella che segue un volto continua a seguirlo.
     */
    fun <T : PairTrack> reset(second: T, layout: PairLayout): T {
        val start = PairLook()
        // prima del primo campione vale la disposizione di partenza, che se comincia da zero non si vede mai
        val looks = second.moves.map { it.look }.ifEmpty { listOf(second.look) }
        val still = (0..1).map { i -> looks.all { it.framing(i) == looks.first().framing(i) } }
        return edit(second) { look ->
            val placed = when (layout) {
                PairLayout.INSET -> look.copy(x = start.x, y = start.y, size = start.size)
                PairLayout.HALVES -> look.copy(split = start.split, tilt = start.tilt)
                else -> look
            }
            placed.copy(first = if (still[0]) start.first else look.first, other = if (still[1]) start.other else look.other)
        }
    }

    /** Il pezzo [id] diviso all'istante [at] del montaggio, e il nome della seconda parte; null se lì non si può. */
    fun part(p: VideoProject, id: String, at: Long, newId: () -> String): Pair<VideoProject, String>? {
        val name = newId()
        if (OverlayEdits.find(p, id) != null) return OverlayEdits.split(p, id, at) { name }?.to(name)
        val i = p.clips.indexOfFirst { it.id == id }
        if (i < 0 || Edits.clipAt(p, at) != i) return null
        return Edits.split(p, at) { name }?.to(name)
    }

    /** Il pezzo [id] diviso dove il suo aspetto cambia: si vede come prima, e ogni parte si modifica da sola. */
    fun partAtChanges(p: VideoProject, id: String, newId: () -> String): VideoProject {
        val (piece, from) = p.place(id) ?: return p
        val second = p.pair(id) ?: return p
        // dall'ultimo, così la prima parte tiene il suo nome e i tempi di prima restano buoni
        return changes(second, piece).asReversed().fold(p) { q, at -> part(q, id, from + piece.elapsedAt(at), newId)?.let { (made, new) -> made.unjumped(id).begun(new) } ?: q }
    }

    /** Il pezzo [id] finisce dove l'aspetto saltava: il salto, che ora è del pezzo dopo, riallungandolo non torna. */
    private fun VideoProject.unjumped(id: String): VideoProject {
        val (piece, _) = place(id) ?: return this
        val second = pair(id) ?: return this
        val next = second.moves.indexOfFirst { it.at >= piece.end }
        if (next < 0 || !second.jumps(next)) return this
        val moves = second.moves.take(next)
        return with(id, second.with(second.look, if (moves.all { it.look == second.look }) emptyList() else moves))
    }

    /** Il pezzo [id] comincia dove l'aspetto saltava: quello di partenza è il suo, e riallungandolo all'indietro resta. */
    private fun VideoProject.begun(id: String): VideoProject {
        val (piece, _) = place(id) ?: return this
        val second = pair(id) ?: return this
        val moves = second.moves.dropWhile { it.at <= piece.start }
        val look = second.lookAt(piece.start)
        return with(id, second.with(look, if (moves.all { it.look == look }) emptyList() else moves))
    }

    private fun VideoProject.place(id: String): Pair<FileSpan, Long>? =
        OverlayEdits.find(this, id)?.let { it to it.at } ?: clips.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let { clips[it] to starts[it] }
}

/** La ripresa che sta sopra nel pezzo [id], di A o di un'altra traccia; null se non c'è più. */
internal fun VideoProject.pair(id: String): PairTrack? = OverlayEdits.find(this, id) ?: clips.find { it.id == id }?.second

internal fun VideoProject.with(id: String, pair: PairTrack): VideoProject =
    if (pair is Overlay) OverlayEdits.change(this, id) { it.with(pair.look, pair.moves) }
    else Edits.second(this, clips.indexOfFirst { it.id == id }) { it.with(pair.look, pair.moves) }
