package net.maxeo.casadoc.video

/** Un pezzo che si vede in un punto del montaggio; [inset] se è in un riquadro, se no prende tutto il fotogramma. [id] è il suo nome, sulla traccia [track]. */
data class Seen(val id: String, val track: Int, val inset: Boolean)

/** Quello che si vede nel punto [point] all'istante [at], dal più alto: una ripresa a due camere conta una volta sola, dalla B. */
fun VideoProject.seenAt(at: Long, point: PairPoint, geometry: PairGeometry): List<Seen> = buildList {
    fun piece(id: String, track: Int, second: PairTrack, time: Long) {
        val look = second.lookAt(time)
        if (look.layout == PairLayout.INSET) { if (geometry.hitInset(look, point)) add(Seen(id, track, true)) }
        else if (look.layout != PairLayout.FIRST) add(Seen(id, track, false))
    }
    for (o in OverlayEdits.all(this@seenAt, at).asReversed()) if (!hidden(o.track)) piece(o.id, o.track, o, o.fileAt(at - o.at))
    val index = Edits.clipAt(this@seenAt, at)
    val clip = clips.getOrNull(index) ?: return@buildList
    clip.second?.takeIf { !hidden(Tracks.SECOND) }?.let { piece(clip.id, Tracks.SECOND, it, clip.fileAt(at - starts[index])) }
    if (!hiddenFirst && none { it.id == clip.id }) add(Seen(clip.id, 0, false))
}
