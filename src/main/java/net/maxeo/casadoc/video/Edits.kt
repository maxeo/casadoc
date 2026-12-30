package net.maxeo.casadoc.video

import net.maxeo.casadoc.video.OverlayEdits.pushed
import net.maxeo.casadoc.video.OverlayEdits.withoutSpan
import kotlin.math.abs

/**
 * Le modifiche al montaggio, senza Android: ognuna prende un progetto e ne dà uno nuovo. I tempi sono quelli del montaggio, in microsecondi,
 * salvo dove è scritto «del file».
 */
object Edits {
    /** Un pezzo più corto di così non si crea: dividendo, tagliando o accorciando. */
    const val SHORTEST = 100_000L

    /** Quanto resta una foto, se non la si cambia. */
    const val PHOTO = 3_000_000L

    /** Quanto dura una transizione, se non la si cambia. */
    const val TRANSITION = 1_000_000L

    /** Il pezzo che si vede all'istante [at]; in fondo, l'ultimo. -1 se non ce ne sono. */
    fun clipAt(p: VideoProject, at: Long): Int {
        val starts = p.starts
        if (starts.isEmpty()) return -1
        var i = starts.size - 1
        while (i > 0 && at < starts[i]) i--
        return i
    }

    /** Divide il pezzo sotto [at]: ognuna delle due parti tiene i suoi effetti. Null se si è troppo vicini a un bordo. */
    fun split(p: VideoProject, at: Long, newId: () -> String): VideoProject? {
        val i = clipAt(p, at)
        if (i < 0) return null
        val c = p.clips[i]
        // le due parti insieme durano quanto il pezzo, o un milionesimo di secondo meno
        val cut = c.fileAt(at - p.starts[i])
        val first = c.copy(end = cut, effects = c.effects.within(c.start, cut))
        val second = c.copy(id = newId(), start = cut, effects = c.effects.within(cut, c.end), transition = null)
        if (first.length < SHORTEST || second.length < SHORTEST) return null
        return p.copy(clips = p.clips.toMutableList().apply { set(i, first); add(i + 1, second) })
    }

    /** Divide i pezzi ai due bordi di [a]..[b], se cadono dentro un pezzo; i bordi troppo vicini a un taglio restano dove sono. */
    private fun splitAround(p: VideoProject, a: Long, b: Long, newId: () -> String): VideoProject {
        var q = split(p, a, newId) ?: p
        q = split(q, b, newId) ?: q
        return q
    }

    /** I pezzi che stanno dentro [a]..[b], dopo [splitAround]. */
    private fun inside(p: VideoProject, a: Long, b: Long): List<Int> {
        val starts = p.starts
        return p.clips.indices.filter { starts[it] + p.clips[it].length / 2 in a..b }
    }

    /**
     * Toglie il tratto da [a] a [b]. Quello che c'è dopo (testi e audio di sottofondo) si sposta indietro; una transizione resta solo dove il suo
     * taglio resta. Null se si toglierebbe tutto.
     */
    fun delete(p: VideoProject, a: Long, b: Long): VideoProject? {
        val (from, to) = minOf(a, b).coerceAtLeast(0) to maxOf(a, b).coerceAtMost(p.length)
        if (to - from <= 0) return p
        if (p.length - (to - from) < SHORTEST) return null
        val starts = p.starts
        val kept = ArrayList<Clip>()
        // l'indice del pezzo di prima a cui ognuno era attaccato: la transizione resta se lo è ancora
        val before = ArrayList<Triple<String?, Long, Long>>()
        p.clips.forEachIndexed { i, c ->
            val s = starts[i]
            val e = s + c.length
            if (e <= from || s >= to) {
                kept += c
                before += Triple(p.clips.getOrNull(i - 1)?.id, c.start, p.clips.getOrNull(i - 1)?.end ?: 0)
                return@forEachIndexed
            }
            if (s < from) {
                val end = c.fileAt(from - s)
                kept += c.copy(end = end, effects = c.effects.within(c.start, end))
                before += Triple(p.clips.getOrNull(i - 1)?.id, c.start, p.clips.getOrNull(i - 1)?.end ?: 0)
            }
            if (e > to) {
                val start = c.fileAt(to - s)
                kept += c.copy(id = if (s < from) "${c.id}+" else c.id, start = start, effects = c.effects.within(start, c.end))
                before += Triple(null, start, 0)
            }
        }
        val gone = to - from
        // i resti troppo corti si lasciano andare
        val clips = kept.mapIndexed { i, c ->
            val (prev, start, prevEnd) = before[i]
            val last = kept.getOrNull(i - 1)
            val keep = c.transition != null && start == c.start && prev != null && last?.id == prev && last.end == prevEnd
            if (keep) c else c.copy(transition = null)
        }.filter { it.length >= SHORTEST }.let(::uniqueIds)
        if (clips.isEmpty()) return null
        fun move(t: Long) = if (t <= from) t else if (t >= to) t - gone else from
        val titles = p.titles.map { it.copy(start = move(it.start), end = move(it.end)) }.filter { it.end - it.start >= SHORTEST }
        val sounds = p.sounds.mapNotNull { s ->
            val end = s.until
            when {
                end <= from -> s
                s.at >= to -> s.copy(at = s.at - gone)
                // il tratto tolto taglia anche la musica: resta la parte prima, poi quella dopo
                // anche quando comincia proprio lì: togliendo il primo pezzo la canzone tiene il suo attacco
                s.at <= from && end > to -> s.copy(end = s.end - gone)
                s.at < from -> s.copy(end = s.start + (from - s.at))
                else -> s.copy(at = from, start = s.start + (to - s.at))
            }
        }.filter { it.end - it.start >= SHORTEST }
        return fit(p.copy(clips = clips, titles = titles, sounds = sounds, overlays = p.overlays.withoutSpan(from, to, to >= p.length)))
    }

    /** I pezzi del tratto da [a] a [b], con i loro effetti e il loro audio; restano le transizioni dei tagli copiati. */
    fun copy(p: VideoProject, a: Long, b: Long): List<Clip> {
        val (from, to) = minOf(a, b) to maxOf(a, b)
        val starts = p.starts
        val out = ArrayList<Clip>()
        p.clips.forEachIndexed { i, c ->
            val s = starts[i]
            val e = s + c.length
            if (e <= from || s >= to) return@forEachIndexed
            val start = c.fileAt(maxOf(from, s) - s)
            val end = c.fileAt(minOf(to, e) - s)
            val part = c.copy(start = start, end = end, effects = c.effects.within(start, end), transition = if (out.isEmpty() || start != c.start) null else c.transition)
            if (part.length >= SHORTEST) out += part
        }
        return out
    }

    /**
     * Mette [clips] al taglio più vicino ad [at]: prima del pezzo sotto [at] se si è nella sua prima metà, se no dopo. Testi e audio che vengono dopo
     * si spostano avanti. Il taglio dove si incolla perde la sua transizione.
     */
    fun paste(p: VideoProject, at: Long, clips: List<Clip>, newId: () -> String): VideoProject {
        if (clips.isEmpty()) return p
        val i = clipAt(p, at)
        val place = if (i < 0) 0 else if (at - p.starts[i] < p.clips[i].length / 2) i else i + 1
        return insert(p, place, clips.mapIndexed { k, c -> c.copy(id = newId(), transition = if (k == 0) null else c.transition) })
    }

    /** [added] davanti al pezzo [place] di A (in fondo, se è quanti ce ne sono): quello che viene dopo si sposta avanti, e il taglio perde la sua transizione. */
    internal fun insert(p: VideoProject, place: Int, added: List<Clip>): VideoProject {
        val where = p.starts.getOrElse(place) { p.length }
        val length = added.sumOf { it.length }
        val list = p.clips.toMutableList()
        if (place < list.size) list[place] = list[place].copy(transition = null)
        list.addAll(place, added)
        return fit(p.copy(clips = list, titles = p.titles.map { if (it.start >= where) it.copy(start = it.start + length, end = it.end + length) else it },
            sounds = p.sounds.map { if (it.at >= where) it.copy(at = it.at + length) else it },
            overlays = p.overlays.pushed(where, length, added.any { it.second != null })))
    }

    /** Aggiunge in fondo, come fa la fotocamera. */
    fun append(p: VideoProject, clip: Clip): VideoProject = fit(p.plus(clip))

    fun effect(p: VideoProject, a: Long, b: Long, kind: EffectKind) = effect(p, a, b, Effect(kind, 0, 0))

    /** Mette [effect] da [a] a [b], in ogni pezzo che il tratto tocca; i suoi tempi non contano. Dove c'era già lo stesso tipo prende il suo posto. */
    fun effect(p: VideoProject, a: Long, b: Long, effect: Effect): VideoProject {
        val (from, to) = minOf(a, b) to maxOf(a, b)
        val clean = removeEffect(p, from, to, effect.kind)
        val starts = p.starts
        return clean.copy(clips = clean.clips.mapIndexed { i, c ->
            val s = starts[i]
            val e = s + c.length
            if (e <= from || s >= to) return@mapIndexed c
            val start = c.fileAt(maxOf(from, s) - s)
            val end = c.fileAt(minOf(to, e) - s)
            if (end <= start) c else c.copy(effects = merge(c.effects + effect.during(start, end)))
        })
    }

    /** L'effetto [kind] che copre tutto il tratto da [a] a [b], sempre uguale; null se non c'è. */
    fun effectOver(p: VideoProject, a: Long, b: Long, kind: EffectKind): Effect? =
        effectRuns(p).find { it.kind == kind && it.start <= a + Speed.SLACK && it.end >= b - Speed.SLACK }?.style

    /** Come [effect]; se è un aspetto già pronto, gli altri nel tratto se ne vanno. */
    fun choose(p: VideoProject, a: Long, b: Long, effect: Effect): VideoProject {
        val others = if (effect.kind in EffectKind.PRESETS) EffectKind.PRESETS - effect.kind else emptyList()
        return effect(others.fold(p) { q, kind -> removeEffect(q, a, b, kind) }, a, b, effect)
    }

    /** Toglie l'effetto [kind] da [a] a [b]. */
    fun removeEffect(p: VideoProject, a: Long, b: Long, kind: EffectKind): VideoProject {
        val (from, to) = minOf(a, b) to maxOf(a, b)
        val starts = p.starts
        return p.copy(clips = p.clips.mapIndexed { i, c ->
            val s = starts[i]
            val cutFrom = c.fileAt(from - s)
            val cutTo = c.fileAt(to - s)
            c.copy(effects = c.effects.without(kind, cutFrom, cutTo))
        })
    }

    /** Un effetto visto nel montaggio: un tratto continuo, anche se passa da un pezzo all'altro. */
    data class EffectRun(val kind: EffectKind, val start: Long, val end: Long, val style: Effect = Effect(kind, 0, 0),
        /** Il pezzo sopra a cui appartiene; null se è di A. */
        val over: String? = null)

    /** Gli effetti nel montaggio, uniti dove passano da un pezzo al seguente senza interrompersi. */
    fun effectRuns(p: VideoProject): List<EffectRun> {
        val starts = p.starts
        val runs = ArrayList<EffectRun>()
        p.clips.forEachIndexed { i, c ->
            for (x in c.effects.sortedBy { it.start }) {
                val a = starts[i] + c.elapsedAt(x.start).coerceAtLeast(0)
                val b = starts[i] + c.elapsedAt(x.end).coerceAtMost(c.length)
                if (b <= a) continue
                val joined = runs.indexOfLast { abs(it.end - a) <= Speed.SLACK && it.style.sameStyle(x) }
                if (joined >= 0) runs[joined] = runs[joined].copy(end = b) else runs += EffectRun(x.kind, a, b, x.during(0, 0))
            }
        }
        return runs.sortedBy { it.start }
    }

    /** La transizione del taglio prima del pezzo [index]: lunga al massimo metà del più corto dei due. Null la toglie. */
    fun transition(p: VideoProject, index: Int, kind: TransitionKind?, length: Long = TRANSITION): VideoProject {
        if (index !in 1 until p.clips.size) return p
        return fit(p.copy(clips = p.clips.toMutableList().apply { set(index, get(index).copy(transition = kind?.let { Transition(it, length) })) }))
    }

    /** Quanto può durare la transizione del taglio prima del pezzo [index]. */
    fun longestTransition(p: VideoProject, index: Int): Long = if (index !in 1 until p.clips.size) 0 else minOf(p.clips[index - 1].length, p.clips[index].length) / 2

    /** Transizioni, testi e audio rientrano nei limiti dopo una modifica: la musica finisce col video. */
    fun fit(p: VideoProject): VideoProject {
        val clips = p.clips.mapIndexed { i, c ->
            val t = c.transition ?: return@mapIndexed c
            val most = if (i == 0) 0 else minOf(p.clips[i - 1].length, c.length) / 2
            if (most < SHORTEST) c.copy(transition = null) else if (t.length > most) c.copy(transition = t.copy(length = most)) else c
        }
        val length = clips.sumOf { it.length }
        val titles = p.titles.map { it.copy(start = it.start.coerceIn(0, length), end = it.end.coerceIn(0, length)) }.filter { it.end - it.start >= SHORTEST }
        val sounds = p.sounds.mapNotNull { s ->
            val most = length - s.at
            if (most < SHORTEST) null else if (s.end - s.start > most) s.copy(end = s.start + most) else s
        }
        return OverlayEdits.settle(p.copy(clips = clips, titles = titles, sounds = sounds))
    }

    /** Un testo nuovo da [at]; in fondo al video, dove resterebbe meno di un secondo, comincia prima per potersi leggere. */
    fun addTitle(p: VideoProject, id: String, text: String, at: Long, length: Long): VideoProject {
        val start = if (p.length - at < 1_000_000) maxOf(0, p.length - length) else maxOf(0, at)
        return p.copy(titles = p.titles + Title(id, text, start, minOf(p.length, start + length)))
    }

    fun changeTitle(p: VideoProject, id: String, change: (Title) -> Title): VideoProject = fit(p.copy(titles = p.titles.map { if (it.id == id) change(it) else it }))

    /** Corregge un testo; la durata [length] cambia solo se la si è scelta: se no uno molto corto, arrotondato ai secondi, sparirebbe. */
    fun editTitle(p: VideoProject, id: String, text: String, length: Long?): VideoProject =
        changeTitle(p, id) { it.copy(text = text, end = if (length == null) it.end else minOf(p.length, it.start + length)) }

    fun removeTitle(p: VideoProject, id: String) = p.copy(titles = p.titles.filter { it.id != id })

    /** Cambia l'audio del tratto da [a] a [b]: i pezzi si dividono ai bordi, se serve. */
    fun sound(p: VideoProject, a: Long, b: Long, newId: () -> String, change: (ClipSound) -> ClipSound): VideoProject {
        val q = splitAround(p, minOf(a, b), maxOf(a, b), newId)
        val chosen = inside(q, minOf(a, b), maxOf(a, b)).toSet()
        return q.copy(clips = q.clips.mapIndexed { i, c -> if (i in chosen) c.copy(sound = change(c.sound)) else c })
    }

    /** L'audio del tratto: quello del primo pezzo che tocca. */
    fun soundOf(p: VideoProject, a: Long, b: Long): ClipSound {
        val i = clipAt(p, (minOf(a, b) + maxOf(a, b)) / 2)
        return p.clips.getOrNull(i)?.sound ?: ClipSound()
    }

    fun second(p: VideoProject, index: Int, change: (SecondView) -> SecondView): VideoProject =
        p.copy(clips = p.clips.mapIndexed { i, c -> if (i == index && c.second != null) c.copy(second = change(c.second)) else c })

    /** Le due riprese diventano due pezzi: la seconda, muta, subito dopo, e solo per quanto dura il suo file ([fileLength], 0 se non si sa). */
    fun separate(p: VideoProject, index: Int, fileLength: Long = 0, newId: () -> String): VideoProject {
        val c = p.clips.getOrNull(index) ?: return p
        val s = c.second ?: return p
        val span = SecondSpan.of(c, fileLength) ?: return p
        if (span.shown == 0L) return p
        // senza un'altra ripresa sotto non c'è più niente da far vedere al posto del colore tolto
        val plain = c.effects.filter { it.kind != EffectKind.KEY }
        val other = Clip(newId(), s.file, span.from, span.to, still = c.still, sound = ClipSound(muted = true), framing = s.framingTrack(1, s.offset), pose = s.pose ?: c.pose, speed = c.speed,
            effects = (s.effects?.filter { it.kind != EffectKind.KEY } ?: plain).map { it.copy(start = it.start + s.offset, end = it.end + s.offset) }.within(span.from, span.to), zones = s.zones.map { it.later(s.offset) }, keep = s.keep?.later(s.offset))
        val length = other.length
        val where = p.starts[index] + c.length
        return fit(p.copy(clips = p.clips.toMutableList().apply { set(index, c.copy(second = null, framing = s.framingTrack(0, 0), effects = plain)); add(index + 1, other) },
            titles = p.titles.map { if (it.start >= where) it.copy(start = it.start + length, end = it.end + length) else it },
            sounds = p.sounds.map { if (it.at >= where) it.copy(at = it.at + length) else it }, overlays = p.overlays.pushed(where, length)))
    }

    private fun SecondView.framingTrack(index: Int, offset: Long): FramingTrack? {
        val initial = look.framing(index)
        val track = moves.map { FramingMove(it.at + offset, it.look.framing(index)) }
        return if (initial == Framing() && track.all { it.framing == initial }) null else FramingTrack(initial, track)
    }

    /**
     * Sposta un bordo del pezzo [index] a [fileTime], coi tempi del suo file: accorcia o riallunga fin dove il file arriva ([fileLength]; per una
     * foto non c'è limite). I testi e gli audio che vengono dopo il bordo restano sulla loro immagine; quelli sul tratto tolto se ne vanno con lui.
     * Una musica che arrivava in fondo al video ci arriva ancora, finché il suo file dura ([soundLength], 0 se non si sa).
     */
    fun trim(p: VideoProject, index: Int, end: Boolean, fileTime: Long, fileLength: Long, soundLength: (java.io.File) -> Long = { 0 }): VideoProject {
        val c = p.clips.getOrNull(index) ?: return p
        val changed = if (c.still) {
            if (!end) return p
            c.copy(end = fileTime.coerceIn(c.fileAt(SHORTEST), c.start + MAX_STILL))
        } else if (end) c.copy(end = fileTime.coerceIn(c.fileAt(SHORTEST), maxOf(c.fileAt(SHORTEST), fileLength)))
        else c.copy(start = fileTime.coerceIn(0, maxOf(0, c.end - c.covers(SHORTEST))))
        val moved = changed.length - c.length
        if (moved == 0L) return p
        fun reaching(zones: List<HiddenZone>) = ZoneEdits.stretched(zones, c.start, c.end, changed.start, changed.end)
        val clip = changed.copy(effects = changed.effects.within(changed.start, changed.end), zones = reaching(changed.zones), second = changed.second?.let { it.copy(zones = reaching(it.zones)) })
        // dove si toglie o si aggiunge: in fondo al pezzo, o al suo inizio
        val from = p.starts[index] + if (end) minOf(c.length, changed.length) else 0
        fun move(t: Long) = if (t <= from) t else maxOf(from, t + moved)
        return fit(p.copy(clips = p.clips.toMutableList().apply { set(index, clip) },
            titles = p.titles.map {
                if (moved < 0) it.copy(start = move(it.start), end = move(it.end))
                else if (it.start >= from) it.copy(start = it.start + moved, end = it.end + moved) else it
            },
            // una musica che comincia col pezzo resta lì anche se il pezzo comincia da un altro punto
            sounds = p.sounds.map {
                if (it.at > from || end && it.at == from) it.copy(at = maxOf(from, it.at + moved))
                else if (moved > 0 && it.until == p.length) it.copy(end = maxOf(it.end, minOf(it.end + moved, soundLength(it.file))))
                else it
            },
            overlays = if (moved < 0) p.overlays.withoutSpan(from, from - moved, from - moved >= p.length) else p.overlays.pushed(from, moved)))
    }

    /**
     * Il pezzo [index] di A va a [speed], o il più vicino possibile senza diventare troppo corto. Effetti e movimenti restano sul loro punto della ripresa, e quello
     * che le sta sopra anche: scritte, audio e pezzi delle altre tracce si spostano con l'immagine su cui cominciano, e quelli che vengono dopo seguono il montaggio.
     * Una scritta si stringe o si allunga con lei; un audio e un pezzo di un'altra traccia durano quanto prima. Per la musica in fondo vedi [trim].
     */
    fun speed(p: VideoProject, index: Int, speed: Float, soundLength: (java.io.File) -> Long = { 0 }): VideoProject {
        val c = p.clips.getOrNull(index)?.takeIf { !it.still } ?: return p
        val changed = c.copy(speed = minOf(Speed.of(speed), Speed.fastest(c)))
        if (changed.speed == c.speed) return p
        val from = p.starts[index]
        val moved = changed.length - c.length
        fun move(t: Long) = if (t <= from) t else if (t >= from + c.length) t + moved else from + changed.elapsedAt(c.fileAt(t - from))
        // accelerando, una scritta diventata troppo corta o un audio finito proprio in fondo sparirebbero
        val last = p.length + moved - SHORTEST
        val next = p.copy(clips = p.clips.toMutableList().apply { set(index, changed) },
            titles = p.titles.map { t -> minOf(move(t.start), last).let { t.copy(start = it, end = maxOf(move(t.end), it + SHORTEST)) } },
            sounds = p.sounds.map {
                if (it.at > from) it.copy(at = minOf(move(it.at), last))
                else if (moved > 0 && it.until == p.length) it.copy(end = maxOf(it.end, minOf(it.end + moved, soundLength(it.file))))
                else it
            }, overlays = emptyList())
        return fit(OverlayEdits.placed(next, p.overlays.map { it.copy(at = move(it.at)) }))
    }

    /** Una foto ferma al massimo per così tanto. */
    const val MAX_STILL = 60_000_000L

    /** Se [to] può prendere il posto di [file]: è della stessa specie e arriva fin dove serve. [length] è la sua durata. */
    fun replaces(p: VideoProject, file: java.io.File, info: SourceInfo?, length: Long, photo: Boolean): Boolean {
        if (info == null) return false
        fun covers(end: Long) = length + SHORTEST >= end
        return p.clips.filter { it.file == file }.all { if (it.still) photo else !photo && info.width > 0 && covers(it.end) } &&
            // la seconda ripresa può essere più corta: dove finisce resta la prima
            // l'altra ripresa di un fermo immagine è una foto
            (photo || p.clips.none { c -> c.patches.any { it.file == file } } && p.overlays.none { o -> o.patches.any { it.file == file } }) &&
            p.clips.none { it.second?.file == file && (if (it.still) !photo else photo || info.width <= 0) } &&
            p.overlays.filter { it.file == file }.all { if (it.still) photo else !photo && info.width > 0 && covers(it.end) } &&
            p.sounds.filter { it.file == file }.all { info.audio && covers(it.end) }
    }

    /** Il primo istante dove si vede o si sente uno dei file che mancano; null se il montaggio non li usa. */
    fun firstMissing(p: VideoProject, missing: Set<java.io.File>): Long? {
        val starts = p.starts
        return (p.clips.indices.filter { p.clips[it].file in missing || p.clips[it].second?.file in missing || p.clips[it].patches.any { x -> x.file in missing } }.map { starts[it] } +
            p.overlays.filter { o -> o.file in missing || o.patches.any { it.file in missing } }.map { it.at } + p.sounds.filter { it.file in missing }.map { it.at }).minOrNull()
    }

    /** Il file che manca all'istante [at]: del pezzo, della sua seconda ripresa o della musica. */
    fun missingAt(p: VideoProject, at: Long, missing: Set<java.io.File>): java.io.File? {
        val c = p.clips.getOrNull(clipAt(p, at))
        val overlays = OverlayEdits.all(p, at)
        return c?.file?.takeIf { it in missing } ?: c?.second?.file?.takeIf { it in missing }
            ?: overlays.firstOrNull { it.file in missing }?.file
            ?: (c?.patches.orEmpty() + overlays.flatMap { it.patches }).firstOrNull { it.file in missing }?.file
            ?: p.sounds.firstOrNull { it.file in missing && at >= it.at && at < it.until }?.file
    }

    /** Toglie quello che manca all'istante [at]: il pezzo, la sola seconda ripresa, il ritocco o la musica. */
    fun removeMissing(p: VideoProject, at: Long, file: java.io.File): VideoProject? {
        val i = clipAt(p, at)
        val c = p.clips.getOrNull(i)
        return when (file) {
            c?.file -> removeClip(p, i)
            c?.second?.file -> p.copy(clips = p.clips.map { if (it.second?.file == file) it.copy(second = null) else it })
            else -> p.copy(clips = p.clips.map { c -> c.copy(patches = c.patches.filter { it.file != file }) }, sounds = p.sounds.filter { it.file != file },
                overlays = p.overlays.filter { it.file != file }.map { o -> o.copy(patches = o.patches.filter { it.file != file }) })
        }
    }

    /** [file] diventa [to], che dura [length]: se è un filo più corto (vedi [replaces]) i pezzi finiscono dove finisce lui. */
    fun relink(p: VideoProject, file: java.io.File, to: java.io.File, length: Long = Long.MAX_VALUE): VideoProject {
        fun again(all: List<FramePatch>) = all.map { if (it.file == file) it.copy(file = to) else it }
        return fit(p.copy(
            clips = p.clips.map { c ->
                val own = if (c.file == file) c.copy(file = to, made = null, end = if (c.still) c.end else maxOf(c.start + 1, minOf(c.end, length))) else c
                own.copy(effects = own.effects.within(own.start, own.end), second = c.second?.let { if (it.file == file) it.copy(file = to) else it }, patches = again(own.patches))
            },
            sounds = p.sounds.map { if (it.file == file) it.copy(file = to, end = maxOf(it.start + 1, minOf(it.end, length))) else it },
            overlays = p.overlays.map { if (it.file == file) it.copy(file = to, made = null, end = if (it.still) it.end else maxOf(it.start + 1, minOf(it.end, length))) else it }.map { it.copy(patches = again(it.patches)) },
        ))
    }

    fun removeClip(p: VideoProject, index: Int): VideoProject? {
        if (index !in p.clips.indices) return p
        val s = p.starts[index]
        return delete(p, s, s + p.clips[index].length)
    }

    /** Gli istanti dove cambia qualcosa: tagli, inizi e fini di effetti e testi. Per saltare da una modifica all'altra e per l'aggancio. */
    fun points(p: VideoProject): List<Long> = (listOf(0L, p.length) + p.starts + (effectRuns(p) + OverlayEdits.effectRuns(p)).flatMap { listOf(it.start, it.end) } +
        p.titles.flatMap { listOf(it.start, it.end) } + p.sounds.flatMap { listOf(it.at, it.until) } +
        p.overlays.flatMap { listOf(it.at, it.until) }).filter { it in 0..p.length }.distinct().sorted()

    /** La modifica prima di [at]; 0 se non ce ne sono. */
    fun previous(p: VideoProject, at: Long): Long = points(p).lastOrNull { it < at - STEP } ?: 0

    /** La modifica dopo [at]; la fine se non ce ne sono. */
    fun next(p: VideoProject, at: Long): Long = points(p).firstOrNull { it > at + STEP } ?: p.length

    private const val STEP = 50_000L

    /** Il punto di modifica entro [reach] da [at], se c'è: il più vicino. */
    fun snap(p: VideoProject, at: Long, reach: Long): Long? = points(p).minByOrNull { abs(it - at) }?.takeIf { abs(it - at) <= reach }

    /** Che cosa c'è all'istante [at], per la riga sotto la striscia. */
    sealed interface Here {
        data class Pair(val clip: Int) : Here
        data class Over(val overlay: Overlay) : Here
        data class Cut(val clip: Int, val transition: Transition?) : Here
        data class Look(val run: EffectRun) : Here
        data class Text(val title: Title) : Here
        data class Music(val sound: Sound) : Here
    }

    /** Vicino a un taglio, quanto. */
    const val NEAR_CUT = 350_000L

    fun here(p: VideoProject, at: Long): List<Here> = buildList {
        val i = clipAt(p, at)
        if (i < 0) return@buildList
        if (p.clips[i].second != null) add(Here.Pair(i))
        for (o in OverlayEdits.all(p, at).asReversed()) add(Here.Over(o))
        val starts = p.starts
        val cut = (1 until p.clips.size).minByOrNull { abs(starts[it] - at) }
        if (cut != null) {
            val t = p.clips[cut].transition
            if (abs(starts[cut] - at) < maxOf(NEAR_CUT, (t?.length ?: 0) / 2)) add(Here.Cut(cut, t))
        }
        for (r in effectRuns(p) + OverlayEdits.effectRuns(p)) if (at >= r.start && at < r.end) add(Here.Look(r))
        for (t in p.titles) if (at >= t.start && at < t.end) add(Here.Text(t))
        for (s in p.sounds) if (at >= s.at && at < s.until) add(Here.Music(s))
    }

    /** L'istante del file del pezzo [index] che si vede all'istante [at] del montaggio. */
    fun fileTime(p: VideoProject, index: Int, at: Long): Long = p.clips[index].let { it.fileAt((at - p.starts[index]).coerceIn(0, it.length)) }

    /** Gli effetti uguali che si toccano diventano uno. */
    internal fun merge(effects: List<Effect>): List<Effect> = effects.groupBy { it.during(0, 0) }.flatMap { (_, same) ->
        same.sortedBy { it.start }.fold(mutableListOf<Effect>()) { out, x ->
            val last = out.lastOrNull()
            if (last != null && x.start <= last.end) out[out.size - 1] = last.copy(end = maxOf(last.end, x.end)) else out += x
            out
        }
    }.sortedBy { it.start }

    private fun uniqueIds(clips: List<Clip>): List<Clip> {
        val seen = HashSet<String>()
        return clips.map { c -> if (seen.add(c.id)) c else c.copy(id = VideoProjects.newId()).also { seen += it.id } }
    }
}
