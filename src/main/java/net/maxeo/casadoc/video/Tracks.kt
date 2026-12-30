package net.maxeo.casadoc.video

/**
 * Le tracce sopra la striscia A e quelle dell'audio, quante se ne vogliono: ognuna ha un numero, da 1 in su. Fra quelle video la 1 è la B, e la più
 * alta sta sopra. Una traccia vuota non esiste, tranne la B, che resta come invito: ci pensa [compact], alla fine di ogni passo. Senza Android.
 */
object Tracks {
    /** La traccia B, dove stanno anche le riprese a due camere. */
    const val SECOND = 1

    /** L'ultima traccia video che c'è: almeno la B. */
    fun last(p: VideoProject) = maxOf(SECOND, p.overlays.maxOfOrNull { it.track } ?: 0)

    /** L'ultima traccia audio; 0 se non ce ne sono. */
    fun lastSound(p: VideoProject) = p.sounds.maxOfOrNull { it.track } ?: 0

    /** La lettera della striscia [index]: 0 è A, 1 è B; dopo la Z viene AA. */
    fun letter(index: Int): String {
        var n = index
        var s = ""
        do {
            s = 'A' + n % 26 + s
            n = n / 26 - 1
        } while (n >= 0)
        return s
    }

    /** Senza tracce vuote in mezzo: quelle dopo prendono il loro posto, con quello che hanno di nascosto e di muto. */
    fun compact(p: VideoProject): VideoProject {
        val video = (p.overlays.map { it.track } + SECOND).distinct().sorted().withIndex().associate { (i, t) -> t to i + 1 }
        val audio = p.sounds.map { it.track }.distinct().sorted().withIndex().associate { (i, t) -> t to i + 1 }
        fun Set<Int>.on(tracks: Map<Int, Int>) = mapNotNull(tracks::get).toSet()
        val next = p.copy(
            overlays = p.overlays.map { it.copy(track = video.getValue(it.track)) }, sounds = p.sounds.map { it.copy(track = audio.getValue(it.track)) },
            hiddenTracks = p.hiddenTracks.on(video), mutedTracks = p.mutedTracks.on(video), mutedSounds = p.mutedSounds.on(audio),
        )
        return if (next == p) p else next
    }

    /** Il pezzo che si vede subito sotto la traccia [track] all'istante [at]; null se sotto c'è solo A, o una ripresa a due camere. */
    fun below(p: VideoProject, track: Int, at: Long): Overlay? =
        p.overlays.filter { it.track < track && !p.hidden(it.track) && at >= it.at && at < it.until }.maxByOrNull { it.track }

    /** Se sotto [o] c'è solo la striscia A per tutto il suo tratto: allora la sua inquadratura è quella del pezzo di A, se no quella di tutto il video. */
    fun restsOnFirst(p: VideoProject, o: Overlay) = o.track == SECOND || p.overlays.none { it.track < o.track && !p.hidden(it.track) && it.at < o.until && it.until > o.at } &&
        (p.hiddenSecond || p.starts.zip(p.clips).none { (at, c) -> c.second != null && at < o.until && at + c.length > o.at })

    fun hide(p: VideoProject, track: Int, hidden: Boolean) =
        if (track == SECOND) p.copy(hiddenSecond = hidden) else p.copy(hiddenTracks = p.hiddenTracks.with(track, hidden))

    fun mute(p: VideoProject, track: Int, muted: Boolean) = p.copy(mutedTracks = p.mutedTracks.with(track, muted))

    fun muteSound(p: VideoProject, track: Int, muted: Boolean) = p.copy(mutedSounds = p.mutedSounds.with(track, muted))

    private fun Set<Int>.with(track: Int, on: Boolean) = if (on) this + track else this - track
}

/** Gli audio sotto il video: come i pezzi della striscia B, nella stessa traccia non si sovrappongono mai. */
object SoundEdits {
    private const val SHORTEST = Edits.SHORTEST

    fun find(p: VideoProject, id: String?): Sound? = p.sounds.find { it.id == id }

    /** L'audio della traccia [track] all'istante [at]. */
    fun at(p: VideoProject, track: Int, at: Long): Sound? = p.sounds.lastOrNull { it.track == track && at >= it.at && at < it.until }

    private fun taken(p: VideoProject, track: Int, except: String?) = p.sounds.filter { it.track == track && it.id != except }.map { it.at to it.until }.sortedBy { it.first }

    private fun free(p: VideoProject, track: Int, from: Long, to: Long, except: String? = null) = taken(p, track, except).none { (a, b) -> a < to && b > from }

    /** La prima traccia dove il tratto è tutto libero; se non ce n'è, una nuova. */
    private fun freeTrack(p: VideoProject, from: Long, to: Long, except: Set<Int> = emptySet()) = generateSequence(1) { it + 1 }.first { it !in except && free(p, it, from, to) }

    /** Aggiunge [sound] dove c'è posto: la traccia che ha non conta. */
    fun add(p: VideoProject, sound: Sound) = p.copy(sounds = p.sounds + sound.copy(track = freeTrack(p, sound.at, sound.until)))

    /** Come [add], ma non in una traccia muta: lì non si sentirebbe. */
    fun addHeard(p: VideoProject, sound: Sound) = p.copy(sounds = p.sounds + sound.copy(track = freeTrack(p, sound.at, sound.until, p.mutedSounds)))

    fun change(p: VideoProject, id: String, change: (Sound) -> Sound) = p.copy(sounds = p.sounds.map { if (it.id == id) change(it) else it })

    fun remove(p: VideoProject, id: String) = p.copy(sounds = p.sounds.filter { it.id != id })

    /** Dove l'audio [id] sta tutto, nella traccia [track], il più vicino ad [at]: come [OverlayEdits.room], ma non va mai oltre la fine del video. */
    fun room(p: VideoProject, id: String, track: Int, at: Long): Long? {
        val s = find(p, id) ?: return null
        return Room.nearest(taken(p, track, id), s.length, at, p.length - s.length)
    }

    /** Sposta l'audio [id] nella traccia [track], anche nuova, ad [at] o il più vicino possibile; se lì non c'è posto resta com'è. */
    fun move(p: VideoProject, id: String, track: Int, at: Long): VideoProject {
        val place = room(p, id, track, at) ?: return p
        return change(p, id) { it.copy(at = place, track = track) }
    }

    /** L'audio [id] parte da [at] e va avanti fino in fondo al video, al vicino o finché il suo file dura; se lì è occupato, in un'altra traccia. */
    fun place(p: VideoProject, id: String, at: Long, fileLength: Long): VideoProject {
        val s = find(p, id) ?: return p
        val from = at.coerceIn(0, maxOf(0, p.length - SHORTEST))
        val rest = p.copy(sounds = p.sounds.filter { it.id != id })
        val track = if (free(p, s.track, from, from + SHORTEST, id)) s.track else freeTrack(rest, from, from + SHORTEST)
        val until = taken(p, track, id).filter { it.first >= from }.minOfOrNull { it.first } ?: p.length
        return change(p, id) { it.copy(track = track, at = from, end = minOf(it.start + until - from, maxOf(fileLength, it.end))) }
    }

    /** Sposta un bordo a [fileTime], coi tempi del suo file ([fileLength]), fino al vicino e alla fine del video. Dall'inizio il suono resta al suo istante. */
    fun trim(p: VideoProject, id: String, end: Boolean, fileTime: Long, fileLength: Long): VideoProject {
        val s = find(p, id) ?: return p
        val others = taken(p, s.track, id)
        return change(p, id) {
            if (end) {
                val right = minOf(others.filter { o -> o.first >= s.until }.minOfOrNull { o -> o.first } ?: Long.MAX_VALUE, p.length)
                it.copy(end = fileTime.coerceIn(it.start + SHORTEST, maxOf(it.start + SHORTEST, minOf(maxOf(it.end, fileLength), it.start + right - it.at))))
            } else {
                val left = others.filter { o -> o.second <= s.at }.maxOfOrNull { o -> o.second } ?: 0
                val start = fileTime.coerceIn(minOf(maxOf(it.start - (it.at - left), 0), it.end - SHORTEST), it.end - SHORTEST)
                it.copy(at = it.at + start - it.start, start = start)
            }
        }
    }

    /** Divide in due l'audio [id]; null se [at] è fuori o troppo vicino a un bordo. */
    fun split(p: VideoProject, id: String, at: Long, newId: () -> String): VideoProject? {
        val s = find(p, id) ?: return null
        val d = at - s.at
        if (d < SHORTEST || s.length - d < SHORTEST) return null
        // la dissolvenza dell'inizio resta alla prima parte, quella della fine alla seconda
        return p.copy(sounds = p.sounds.flatMap {
            if (it.id == id) listOf(it.copy(end = it.start + d, fadeOut = 0), it.copy(id = newId(), at = at, start = it.start + d, fadeIn = 0)) else listOf(it)
        })
    }

    /** Quelli che si sovrappongono nella stessa traccia, come nei progetti di prima, passano nella prima libera: non se ne perde nessuno. */
    fun settle(p: VideoProject): VideoProject {
        var q = p.copy(sounds = emptyList())
        for (s in p.sounds.withIndex().sortedWith(compareBy({ it.value.track }, { it.value.at }, { it.index })).map { it.value })
            q = q.copy(sounds = q.sounds + if (free(q, s.track, s.at, s.until)) s else s.copy(track = freeTrack(q, s.at, s.until)))
        val tracks = q.sounds.associate { it.id to it.track }
        // l'ordine nel file resta quello
        return p.copy(sounds = p.sounds.map { it.copy(track = tracks[it.id] ?: it.track) })
    }
}

/** I posti liberi di una traccia. */
internal object Room {
    /** Dove un tratto lungo [length] non tocca quelli presi ([taken], in ordine), il più vicino ad [at] e non oltre [last]; null se non c'è. */
    fun nearest(taken: List<Pair<Long, Long>>, length: Long, at: Long, last: Long): Long? {
        var from = 0L
        val places = ArrayList<Long>()
        for ((a, b) in taken) {
            if (a - from >= length) places += at.coerceIn(from, a - length)
            from = maxOf(from, b)
        }
        if (from <= last) places += at.coerceIn(from, last)
        return places.filter { it <= last }.minByOrNull { kotlin.math.abs(it - at) }
    }
}
