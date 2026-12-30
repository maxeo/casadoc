package net.maxeo.casadoc.video

/**
 * «Tieni»: di una ripresa si vede solo quello che sta dentro la forma, e fuori è trasparente. Vale per tutto il pezzo: per una parte sola lo si divide. [points] e [keys] sono come in
 * [HiddenZone], coi tempi del file del pezzo. [soft] è quanto sfuma il bordo, da 0 a 1, verso l'interno: fuori dalla forma non si vede mai niente.
 *
 * Non sta fra le zone nascoste: quelle si disegnano prima, sull'immagine intera, e dentro la forma coprono sempre.
 */
data class Keep(val shape: ZoneShape, val points: List<PairPoint>, val keys: List<ZoneKey>, val soft: Float = SOFT) {
    /** La stessa forma come zona, da [start] a [end]: i conti e i gesti sono quelli. */
    fun zone(start: Long, end: Long) = HiddenZone(ID, start, end, ZoneKind.COVER, shape, points, keys)

    /** Dov'è la forma all'istante [time] del file. */
    fun at(time: Long): KeepNow = KeepNow(zone(0, 1).at(time), soft)

    fun later(by: Long) = if (by == 0L) this else of(zone(0, 1).later(by), soft)

    /** Sull'immagine che prima era messa come [old] e adesso come [new]. */
    fun posed(old: Pose, new: Pose) = of(ZoneEdits.posed(listOf(zone(0, 1)), old, new).single(), soft)

    /** Ferma com'è a [time], per una foto di quel fotogramma. */
    fun frozen(time: Long): Keep {
        val now = at(time).zone
        val still = Keep(shape, now.points.map { PairPoint(ZonePoints.tidy(it.x), ZonePoints.tidy(it.y)) }, listOf(ZoneKey(0, now.x, now.y, now.scale, now.turn)), soft)
        // a metà fra due forme disegnate a mano può non restare niente: allora vale quella di partenza
        return if (ZoneEdits.sound(still.zone(0, 1))) still else still.copy(points = points)
    }

    companion object {
        /** Ce n'è una sola per ripresa. */
        const val ID = "keep"
        const val SOFT = .1f

        fun of(z: HiddenZone, soft: Float) = Keep(z.shape, z.points, z.keys, soft)
    }
}

/** La forma da tenere a un istante preciso. */
data class KeepNow(val zone: ZoneNow, val soft: Float)

/** Le modifiche a «Tieni», senza Android. */
object KeepEdits {
    /** Quella del pezzo [id], di A o di un'altra traccia; con [second] quella della sua seconda ripresa. */
    fun of(p: VideoProject, id: String, second: Boolean = false): Keep? =
        p.clips.find { it.id == id }.let { c -> if (c == null) p.overlays.find { it.id == id }?.keep else if (second) c.second?.keep else c.keep }

    fun change(p: VideoProject, id: String, second: Boolean = false, to: Keep?): VideoProject = p.copy(
        clips = p.clips.map { c -> if (c.id != id) c else if (second) c.copy(second = c.second?.copy(keep = to)) else c.copy(keep = to) },
        overlays = p.overlays.map { if (it.id == id) it.copy(keep = to) else it },
    )

    /** Tutte, col nome che dà [ZoneEdits.key]. */
    fun all(p: VideoProject): Map<String, Keep> =
        (p.clips.flatMap { listOf(it.id to it.keep, ZoneEdits.key(it.id, true) to it.second?.keep) } + p.overlays.map { it.id to it.keep }).mapNotNull { (key, keep) -> keep?.let { key to it } }.toMap()

    fun any(p: VideoProject) = all(p).isNotEmpty()

    /**
     * Il pezzo [index] di A passa sopra gli altri, intero, nella prima traccia dove c'è posto: lì fuori dalla forma si vede quello che ha sotto. Null se non può
     * ([OverlayEdits.movable]).
     */
    fun lift(p: VideoProject, index: Int): VideoProject? {
        val id = p.clips.getOrNull(index)?.id ?: return null
        val up = (Tracks.SECOND..Tracks.last(p) + 1).firstNotNullOfOrNull { OverlayEdits.toSecond(p, index, track = it) } ?: return null
        return OverlayEdits.change(up, id) { o -> o.copy(look = o.look.copy(layout = PairLayout.SECOND), moves = o.moves.map { it.copy(look = it.look.copy(layout = PairLayout.SECOND)) }) }
    }
}
