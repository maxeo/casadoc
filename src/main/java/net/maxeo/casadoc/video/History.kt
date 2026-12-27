package net.maxeo.casadoc.video

/** Annulla e ripeti: restano finché l'editor è aperto. */
data class History(val now: VideoProject, val past: List<VideoProject> = emptyList(), val future: List<VideoProject> = emptyList()) {
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()

    /** Un passo nuovo; uguale a quello di prima non conta. */
    fun add(next: VideoProject): History = if (next == now) this else History(next, (past + now).takeLast(LIMIT), emptyList())

    /** Come [add], ma se l'ultimo passo ha aggiunto l'audio [sound], [next] ne prende il posto: annullando si torna a prima di tutti e due. */
    fun replace(sound: String?, next: VideoProject): History {
        val last = sound != null && now.sounds.any { it.id == sound } && past.lastOrNull()?.sounds?.none { it.id == sound } == true
        return if (last) undo().add(next) else add(next)
    }

    fun undo(): History = if (past.isEmpty()) this else History(past.last(), past.dropLast(1), listOf(now) + future)

    fun redo(): History = if (future.isEmpty()) this else History(future.first(), past + now, future.drop(1))

    /** Cambia il presente senza farne un passo: per un salvataggio che aggiorna la data. */
    fun replace(next: VideoProject) = copy(now = next)

    /** Tutti i passi cambiati allo stesso modo. */
    fun map(change: (VideoProject) -> VideoProject) = History(change(now), past.map(change), future.map(change))

    private companion object {
        const val LIMIT = 100
    }
}
