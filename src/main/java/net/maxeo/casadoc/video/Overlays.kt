package net.maxeo.casadoc.video

import kotlin.math.abs

/**
 * Le modifiche ai pezzi sopra la striscia A, senza Android. In A i pezzi stanno in fila e si richiudono; nelle altre tracce ognuno resta dove lo si
 * lascia, e due della stessa non si sovrappongono mai: dove c'è una ripresa a due camere la B è già occupata. I tempi sono quelli del montaggio,
 * salvo dove è scritto «del file».
 */
object OverlayEdits {
    private const val SHORTEST = Edits.SHORTEST

    /** I pezzi all'istante [at], dalla traccia più bassa. */
    fun all(p: VideoProject, at: Long): List<Overlay> = p.overlays.filter { at >= it.at && at < it.until }.sortedBy { it.track }

    /** Il pezzo più in alto all'istante [at], fra quelli che si vedono se ce n'è; null se c'è solo A. */
    fun at(p: VideoProject, at: Long): Overlay? = all(p, at).let { here -> here.lastOrNull { !p.hidden(it.track) } ?: here.lastOrNull() }

    /** Il pezzo della traccia [track] all'istante [at]. */
    fun at(p: VideoProject, at: Long, track: Int): Overlay? = all(p, at).find { it.track == track }

    fun find(p: VideoProject, id: String?): Overlay? = p.overlays.find { it.id == id }

    private fun pairs(p: VideoProject): List<Pair<Long, Long>> = p.starts.zip(p.clips).filter { it.second.second != null }.map { (s, c) -> s to s + c.length }

    /** I tratti della traccia [track] già presi, in ordine; quello del pezzo [except] non conta. */
    private fun taken(p: VideoProject, track: Int, except: String?) =
        ((if (track == Tracks.SECOND) pairs(p) else emptyList()) + p.overlays.filter { it.track == track && it.id != except }.map { it.at to it.until }).sortedBy { it.first }

    /** Dove un pezzo lungo [length] sta tutto in uno spazio libero di [track], il più vicino ad [at]; null se non c'è. In fondo può avanzare oltre A. */
    fun room(p: VideoProject, length: Long, at: Long, except: String? = null, track: Int = Tracks.SECOND): Long? =
        Room.nearest(taken(p, track, except), length, at, p.length - SHORTEST)

    /** Sposta il pezzo [id] ad [at], o il più vicino possibile: al bordo del vicino si ferma. Cambia traccia se [track], che può essere nuova, è un'altra. */
    fun move(p: VideoProject, id: String, at: Long, track: Int? = null): VideoProject {
        val o = find(p, id) ?: return p
        val to = track ?: o.track
        val place = room(p, o.length, at, id, to) ?: return p
        return change(p, id) { it.copy(at = place, track = to) }
    }

    fun change(p: VideoProject, id: String, change: (Overlay) -> Overlay) = p.copy(overlays = p.overlays.map { if (it.id == id) change(it) else it }.sortedBy { it.at })

    fun remove(p: VideoProject, id: String) = p.copy(overlays = p.overlays.filter { it.id != id })

    /** Mette una copia di [o] nella sua traccia, o in una nuova se qui non c'è, il più vicino possibile ad [at]; null se non c'è posto. */
    fun paste(p: VideoProject, o: Overlay, at: Long, newId: () -> String): VideoProject? {
        val track = minOf(o.track, Tracks.last(p) + 1)
        return room(p, o.length, at, track = track)?.let { p.copy(overlays = (p.overlays + o.copy(id = newId(), at = it, track = track)).sortedBy(Overlay::at)) }
    }

    /** Divide in due il pezzo [id]; null se [at] è fuori o troppo vicino a un bordo. */
    fun split(p: VideoProject, id: String, at: Long, newId: () -> String): VideoProject? {
        val o = find(p, id) ?: return null
        if (at <= o.at || at >= o.until) return null
        val (first, second) = o.before(at) to o.after(at, newId())
        if (first.length < SHORTEST || second.length < SHORTEST) return null
        return p.copy(overlays = p.overlays.flatMap { if (it.id == id) listOf(first, second) else listOf(it) })
    }

    private fun Overlay.before(cut: Long) = fileAt(cut - at).let { copy(end = it, effects = effects.within(start, it)) }
    private fun Overlay.after(cut: Long, id: String) = fileFrom(cut - at).let { copy(id = id, at = cut, start = it, effects = effects.within(it, end)) }

    /**
     * Sposta un bordo a [fileTime], coi tempi del suo file: fin dove il file arriva ([fileLength]) e fino al bordo del vicino. Dall'inizio
     * l'immagine resta ferma nel montaggio. Una foto si allunga da tutte e due le parti.
     */
    fun trim(p: VideoProject, id: String, end: Boolean, fileTime: Long, fileLength: Long): VideoProject {
        val o = find(p, id) ?: return p
        val others = taken(p, o.track, id)
        val left = others.filter { it.second <= o.at }.maxOfOrNull { it.second } ?: 0
        val right = others.filter { it.first >= o.until }.minOfOrNull { it.first } ?: Long.MAX_VALUE
        val next = if (end) {
            val most = if (o.still) o.start + Edits.MAX_STILL else maxOf(o.end, fileLength)
            o.copy(end = fileTime.coerceIn(o.fileAt(SHORTEST), maxOf(o.fileAt(SHORTEST), minOf(most, if (right == Long.MAX_VALUE) most else o.fileAt(right - o.at)))))
        } else {
            val least = maxOf(o.fileAt(left - o.at), if (o.still) o.end - Edits.MAX_STILL else 0)
            val start = fileTime.coerceIn(minOf(least, o.end - o.covers(SHORTEST)), o.end - o.covers(SHORTEST))
            // il tempo di una foto non è di nessun file: se va sotto zero si sposta tutto
            val later = if (start < 0) -start else 0
            o.copy(at = o.until - o.copy(start = start).length, start = start + later, end = o.end + later,
                moves = if (later == 0L) o.moves else o.moves.map { it.copy(at = it.at + later) },
                effects = if (later == 0L) o.effects else o.effects.map { it.copy(start = it.start + later, end = it.end + later) },
                zones = o.zones.map { it.later(later) }, keep = o.keep?.later(later))
        }
        // coi tempi di prima: quelli di una foto possono essersi appena spostati
        val by = if (!end && o.still) next.end - o.end else 0
        return change(p, id) { next.copy(effects = next.effects.within(next.start, next.end), zones = ZoneEdits.stretched(next.zones, o.start + by, o.end + by, next.start, next.end)) }
    }

    /**
     * Il pezzo [id] va a [speed], o il più vicino possibile senza diventare troppo corto: comincia dov'era e il resto non si muove. Se rallentando finirebbe sul
     * vicino passa nella prima traccia più in alto dov'è libero, anche nuova.
     */
    fun speed(p: VideoProject, id: String, speed: Float): VideoProject {
        val o = find(p, id)?.takeIf { !it.still } ?: return p
        val changed = o.copy(speed = minOf(Speed.of(speed), Speed.fastest(o)))
        if (changed.speed == o.speed) return p
        val track = generateSequence(o.track) { it + 1 }.first { t -> taken(p, t, id).none { (a, b) -> a < changed.until && b > changed.at } }
        return change(p, id) { changed.copy(track = track) }
    }

    /** [p] con [overlays], ognuno il più vicino possibile al suo posto: se nella sua traccia non ce n'è più, in una nuova. */
    internal fun placed(p: VideoProject, overlays: List<Overlay>): VideoProject = overlays.sortedBy { it.at }.fold(p.copy(overlays = emptyList())) { q, o ->
        val at = room(q, o.length, o.at, track = o.track)
        q.copy(overlays = (q.overlays + if (at != null) o.copy(at = at) else o.copy(at = minOf(o.at, q.length - SHORTEST), track = maxOf(Tracks.last(q), overlays.maxOf { it.track }) + 1)).sortedBy { it.at })
    }

    /** Mette l'effetto [kind] sul pezzo [id] da [a] a [b], o con [on] falso lo toglie. */
    fun effect(p: VideoProject, id: String, a: Long, b: Long, kind: EffectKind, on: Boolean = true) =
        if (on) effect(p, id, a, b, Effect(kind, 0, 0)) else removeEffect(p, id, a, b, kind)

    /** Come [Edits.effect], sul pezzo [id]. */
    fun effect(p: VideoProject, id: String, a: Long, b: Long, effect: Effect) = effects(p, id, a, b) { on, from, to -> Edits.merge(on.without(effect.kind, from, to) + effect.during(from, to)) }

    fun removeEffect(p: VideoProject, id: String, a: Long, b: Long, kind: EffectKind) = effects(p, id, a, b) { on, from, to -> on.without(kind, from, to) }

    /** Come [Edits.choose], sul pezzo [id]. */
    fun choose(p: VideoProject, id: String, a: Long, b: Long, effect: Effect): VideoProject {
        val others = if (effect.kind in EffectKind.PRESETS) EffectKind.PRESETS - effect.kind else emptyList()
        return effect(others.fold(p) { q, kind -> removeEffect(q, id, a, b, kind) }, id, a, b, effect)
    }

    /** L'effetto [kind] che copre tutto il tratto da [a] a [b] del pezzo [id], sempre uguale; null se non c'è. */
    fun effectOver(p: VideoProject, id: String, a: Long, b: Long, kind: EffectKind): Effect? = find(p, id)?.let { o ->
        o.effects.find { it.kind == kind && it.start <= o.fileAt(a - o.at) + Speed.SLACK && it.end >= o.fileAt(b - o.at) - Speed.SLACK }?.during(0, 0)
    }

    /** Gli effetti dei pezzi di B, coi tempi del montaggio, fin dove si vedono. */
    fun effectRuns(p: VideoProject): List<Edits.EffectRun> = p.overlays.flatMap { o ->
        o.effects.map { Edits.EffectRun(it.kind, o.at + o.elapsedAt(it.start), minOf(o.at + o.elapsedAt(it.end), p.length), it.during(0, 0), o.id) }
    }.filter { it.end > it.start }.sortedBy { it.start }

    private fun effects(p: VideoProject, id: String, a: Long, b: Long, change: (List<Effect>, Long, Long) -> List<Effect>) = change(p, id) { o ->
        val from = o.fileAt((minOf(a, b) - o.at).coerceIn(0, o.length))
        val to = o.fileAt((maxOf(a, b) - o.at).coerceIn(0, o.length))
        if (to <= from) o else o.copy(effects = change(o.effects, from, to))
    }

    /** Il pezzo di A passa sopra, nella traccia [track]: è lo stesso, con la sua inquadratura. */
    private fun Clip.over(at: Long, track: Int): Overlay {
        val look = PairLook(other = framing?.initial ?: Framing())
        return Overlay(id, file, at, start, end, still, look, framing?.moves.orEmpty().map { PairMove(it.at, look.copy(other = it.framing)) }, sound, effects, track, made, pose, speed, zones, patches, keep)
    }

    /** Tornando su A tiene l'inquadratura; dove stava sopra l'altra non serve più, né il colore tolto: sotto non c'è più niente. */
    private fun Overlay.clip(): Clip {
        val track = moves.map { FramingMove(it.at, it.look.other) }
        return Clip(id, file, start, end, still, null, effects.filter { it.kind != EffectKind.KEY }, null, sound,
            if (look.other == Framing() && track.all { it.framing == look.other }) null else FramingTrack(look.other, track), made, pose, speed, zones, patches, keep)
    }

    /** A senza un pezzo, e che cosa stava tutto sopra di lui: scritte e audio che lo seguono dove va. */
    private class Lifted(val clip: Clip, val from: Long, val rest: VideoProject, val titles: List<Title>, val sounds: List<Sound>) {
        /** Dove finisce [at] dopo che A si è richiusa. */
        fun closed(at: Long) = if (at >= from + clip.length) at - clip.length else minOf(at, from)

        fun land(p: VideoProject, at: Long) = Edits.fit(p.copy(titles = p.titles + titles.map { it.copy(start = it.start + at - from, end = it.end + at - from) },
            sounds = p.sounds + sounds.map { it.copy(at = it.at + at - from) }))
    }

    private fun lift(p: VideoProject, index: Int): Lifted? {
        val clip = p.clips.getOrNull(index) ?: return null
        val from = p.starts[index]
        val to = from + clip.length
        val titles = p.titles.filter { it.start >= from && it.end <= to }
        val sounds = p.sounds.filter { it.at >= from && it.until <= to }
        var rest = Edits.delete(p.copy(titles = p.titles - titles.toSet(), sounds = p.sounds - sounds.toSet(), overlays = emptyList()), from, to) ?: return null
        // i pezzi sopra non se ne vanno con quello che avevano sotto: si stringono in quello che resta
        for (o in p.overlays) {
            val at = room(rest, o.length, if (o.at >= to) o.at - clip.length else o.at, track = o.track) ?: return null
            rest = rest.copy(overlays = (rest.overlays + o.copy(at = at)).sortedBy { it.at })
        }
        return Lifted(clip, from, rest, titles, sounds)
    }

    /** Se il pezzo [index] di A può passare sopra gli altri: non è una ripresa a due camere e su A ne resta almeno un altro. */
    fun movable(p: VideoProject, index: Int) = p.clips.size > 1 && p.clips.getOrNull(index)?.let { it.second == null } == true

    /**
     * Il pezzo [index] di A passa nella traccia [track], anche nuova, dove si vedeva o ad [at]. Se lì sotto non c'è più abbastanza video torna
     * indietro finché ci sta tutto; se è più lungo di A parte da zero. Null se non può, o se lì non c'è posto.
     */
    fun toSecond(p: VideoProject, index: Int, at: Long? = null, track: Int = Tracks.SECOND): VideoProject? {
        if (!movable(p, index)) return null
        val up = lift(p, index) ?: return null
        val want = minOf(up.closed(at ?: up.from), maxOf(0, up.rest.length - up.clip.length)).coerceAtLeast(0)
        val place = room(up.rest, up.clip.length, want, track = track) ?: return null
        return up.land(up.rest.copy(overlays = (up.rest.overlays + up.clip.over(place, track)).sortedBy { it.at }), place)
    }

    /** Il pezzo [id] torna su A, al taglio più vicino a dov'è, o ad [at]. */
    fun toFirst(p: VideoProject, id: String, at: Long? = null): VideoProject {
        val o = find(p, id) ?: return p
        return Edits.paste(remove(p, id), (at ?: o.at).coerceIn(0, p.length), listOf(o.clip())) { id }
    }

    /** Il pezzo [index] di A va al taglio più vicino ad [at]. */
    fun reorder(p: VideoProject, index: Int, at: Long): VideoProject {
        if (p.clips.size < 2) return p
        val up = lift(p, index) ?: return p
        val next = Edits.paste(up.rest, up.closed(at.coerceIn(0, p.length)), listOf(up.clip)) { up.clip.id }
        val place = next.clips.indexOfFirst { it.id == up.clip.id }
        return if (place == index) p else up.land(next, next.starts[place])
    }

    /** Dove finirebbe un pezzo che si sta spostando: su A l'istante del taglio, sulle altre tracce il suo tratto. */
    data class Landing(val from: Long, val to: Long)

    /** Dove cade il pezzo di A [index], o quello sopra [id], lasciandolo sulla striscia [track] (0 è A) ad [at]; coi tempi di adesso. Null se lì non può andare. */
    fun landing(p: VideoProject, index: Int, id: String?, track: Int, at: Long): Landing? {
        if (track == 0) {
            val cut = (p.starts + p.length).minBy { abs(it - at) }
            return Landing(cut, cut)
        }
        val o = find(p, id)
        if (o != null) return room(p, o.length, at, id, track)?.let { Landing(it, it + o.length) }
        val clip = p.clips.getOrNull(index) ?: return null
        val made = toSecond(p, index, at, track)?.let { find(it, clip.id) } ?: return null
        // A si richiuderà: finché non si lascia, il posto si mostra sopra la stessa immagine
        val shown = if (made.at >= p.starts[index]) made.at + clip.length else made.at
        return Landing(shown, shown + made.length)
    }

    // Quello che succede sopra quando cambia A

    /**
     * Da A è sparito il tratto da [from] a [to]: sopra se ne va quello che gli stava sopra, e il resto segue la sua immagine. In fondo ad A ([tail])
     * un pezzo non si accorcia: quello che avanza non si vede e basta.
     */
    internal fun List<Overlay>.withoutSpan(from: Long, to: Long, tail: Boolean): List<Overlay> = flatMap { o ->
        when {
            o.until <= from -> listOf(o)
            o.at >= to -> listOf(o.copy(at = o.at - (to - from)))
            tail -> if (o.at < from) listOf(o) else emptyList()
            else -> listOfNotNull(if (o.at < from) o.before(from) else null,
                if (o.until > to) o.after(to, if (o.at < from) VideoProjects.newId() else o.id).copy(at = from) else null)
        }
    }.filter { it.length >= SHORTEST }

    /** In A a [where] è entrato un pezzo lungo [length]. Con [apart], se è a due camere, un pezzo di B che stava a cavallo si divide lì. */
    internal fun List<Overlay>.pushed(where: Long, length: Long, apart: Boolean = false): List<Overlay> = flatMap { o ->
        when {
            o.at >= where -> listOf(o.copy(at = o.at + length))
            apart && o.track == Tracks.SECOND && o.until > where -> listOf(o.before(where), o.after(where, VideoProjects.newId()).let { it.copy(at = it.at + length) }).filter { it.length >= SHORTEST }
            else -> listOf(o)
        }
    }

    /** Le tracce come devono essere: in ordine, ogni pezzo sopra un po' di A, nessuno su un altro della sua né, in B, su una ripresa a due camere. */
    fun settle(p: VideoProject): VideoProject = SoundEdits.settle(settleOver(p))

    private fun settleOver(p: VideoProject): VideoProject {
        if (p.overlays.isEmpty()) return p
        val last = p.length - SHORTEST
        var free = p.overlays
        for ((a, b) in pairs(p)) free = free.flatMap { o ->
            if (o.track != Tracks.SECOND || o.until <= a || o.at >= b) listOf(o)
            else listOfNotNull(if (o.at < a) o.before(a) else null, if (o.until > b) o.after(b, if (o.at < a) VideoProjects.newId() else o.id) else null)
        }
        val until = HashMap<Int, Long>()
        val kept = free.sortedBy { it.at }.filter { o -> (o.at in (until[o.track] ?: 0)..last && o.length >= SHORTEST).also { if (it) until[o.track] = o.until } }
        return if (kept == p.overlays) p else p.copy(overlays = kept)
    }
}

internal fun List<Effect>.within(a: Long, b: Long) = mapNotNull { x ->
    val s = maxOf(x.start, a)
    val e = minOf(x.end, b)
    if (e - s > 0) x.copy(start = s, end = e) else null
}

/** Senza l'effetto [kind] da [a] a [b]: quello che resta prima e dopo si divide. */
internal fun List<Effect>.without(kind: EffectKind, a: Long, b: Long) = flatMap { x ->
    if (x.kind != kind || x.end <= a || x.start >= b) listOf(x)
    else listOfNotNull(x.copy(end = a).takeIf { it.end > it.start }, x.copy(start = b).takeIf { it.end > it.start })
}

/**
 * Un tratto di A che si disegna in una volta: [clip] è il pezzo [index] del montaggio, o la sua parte sotto [overs], dalla traccia più bassa. Ognuno di
 * loro si vede solo nel suo tratto: un ritaglio troppo corto per stare da solo può averne un po' in più. Se è uno solo, e va alla stessa velocità, [clip]
 * lo ha già come seconda ripresa.
 */
class FlatClip(val clip: Clip, val index: Int, val overs: List<Overlay> = emptyList()) {
    val over get() = overs.singleOrNull()
}

/** Quello che si vede e si sente: senza le tracce nascoste, e con quelle mute senza audio. */
fun VideoProject.visible(): VideoProject {
    if (!hiddenFirst && !hiddenSecond && !mutedFirst && hiddenTracks.isEmpty() && mutedTracks.isEmpty() && mutedSounds.isEmpty()) return this
    /** Con [alone] sotto non c'è altro che A. */
    fun shown(look: PairLook, track: Int, alone: Boolean) = when {
        hidden(track) -> look.copy(layout = PairLayout.FIRST)
        // il riquadro di una ripresa nascosta non lascia il suo buco nell'altra
        hiddenFirst && alone && look.inset(0) -> look.copy(layout = PairLayout.SECOND)
        else -> look
    }
    fun moves(of: PairTrack, track: Int, alone: Boolean) = of.moves.map { it.copy(look = shown(it.look, track, alone)) }
    return copy(
        clips = clips.map { c -> c.copy(second = c.second?.let { it.copy(look = shown(it.look, Tracks.SECOND, true), moves = moves(it, Tracks.SECOND, true)) },
            sound = if (mutedFirst) c.sound.copy(muted = true) else c.sound) },
        overlays = overlays.map { o ->
            val alone = Tracks.restsOnFirst(this, o)
            o.copy(look = shown(o.look, o.track, alone), moves = moves(o, o.track, alone), sound = if (o.track in mutedTracks) o.sound.copy(muted = true) else o.sound)
        },
        sounds = sounds.filter { it.track !in mutedSounds },
    )
}

/**
 * Il montaggio ridotto a una striscia sola: i pezzi di A si tagliano ai bordi di quello che hanno sopra. I pezzi sopra che si toccano nel tempo stanno
 * nello stesso ritaglio, ognuno acceso nel suo tratto; dove non c'è niente quelli di A restano com'erano. Un ritaglio più corto di [Edits.SHORTEST] non
 * si fa: potrebbe non avere nemmeno un fotogramma.
 */
fun VideoProject.flattened(): List<FlatClip> {
    val starts = starts
    return clips.flatMapIndexed { i, c ->
        val from = starts[i]
        val to = from + c.length
        val above = overlays.filter { it.at < to && it.until > from && !hidden(it.track) }.sortedBy { it.at }
        if (above.isEmpty()) return@flatMapIndexed listOf(FlatClip(c, i))
        // un gruppo finisce dove nessuno dei suoi continua
        val groups = ArrayList<MutableList<Overlay>>()
        for (o in above) if (groups.isEmpty() || o.at >= groups.last().maxOf { it.until }) groups += mutableListOf(o) else groups.last() += o
        fun part(a: Long, b: Long, overs: List<Overlay>): FlatClip {
            val piece = if (a == from && b == to) c else c.fileAt(a - from).let { s -> c.fileAt(b - from).let { e -> c.copy(start = s, end = e, effects = c.effects.within(s, e)) } }
            // sotto un altro pezzo il colore si toglie a lui, non ad A
            val single = overs.singleOrNull()?.takeIf { c.second == null }
            // come seconda ripresa va alla velocità del pezzo: se la sua è un'altra resta solo fra [FlatClip.overs]
            val under = single?.takeIf { it.speed == c.speed }?.under(c, from)?.let { if (it.pose == c.pose) it.copy(pose = null) else it }
            return FlatClip(if (single == null) piece else piece.copy(second = under, effects = piece.effects.filter { it.kind != EffectKind.KEY }), i, overs.sortedBy { it.track })
        }
        buildList {
            var done = from
            groups.forEachIndexed { k, group ->
                var a = maxOf(group.first().at, done)
                var b = minOf(group.maxOf { it.until }, to)
                if (a - done < Edits.SHORTEST) a = done
                if (to - b < Edits.SHORTEST) b = to
                val next = groups.getOrNull(k + 1)?.first()?.at?.coerceAtMost(to) ?: to
                if (b - a < Edits.SHORTEST) b = minOf(a + Edits.SHORTEST, maxOf(b, next))
                if (b - a < Edits.SHORTEST) a = maxOf(done, b - Edits.SHORTEST)
                if (b - a < Edits.SHORTEST) return@forEachIndexed
                if (a > done) add(part(done, a, emptyList()))
                add(part(a, b, group))
                done = b
            }
            if (done < to) add(part(done, to, emptyList()))
        }
    }
}

/** Come seconda ripresa del pezzo [c], che va alla stessa velocità e comincia a [from] nel montaggio. */
internal fun Overlay.under(c: FileSpan, from: Long): SecondView {
    val offset = fileAt(from - at) - c.start
    return SecondView(file, offset, look, moves.map { it.copy(at = it.at - offset) }, effects.map { it.copy(start = it.start - offset, end = it.end - offset) }, pose, zones.map { it.later(-offset) },
        patches.map { it.later(-offset) }, keep?.later(-offset))
}
