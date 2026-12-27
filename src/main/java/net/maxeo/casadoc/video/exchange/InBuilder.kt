package net.maxeo.casadoc.video.exchange

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.ClipSound
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.Framing
import net.maxeo.casadoc.video.Overlay
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.Title
import net.maxeo.casadoc.video.Tracks
import net.maxeo.casadoc.video.Transition
import net.maxeo.casadoc.video.TransitionKind
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.view.UnreadableException
import java.io.File
import kotlin.math.abs

/**
 * Da un progetto altrui a un montaggio nostro. La traccia video più bassa diventa la striscia A, che non può avere buchi: dove non c'è niente ci va una
 * foto nera. Le altre stanno sopra, ognuna nella sua; dove due pezzi della stessa si toccano ne nasce un'altra.
 */
internal class InBuilder(private val t: InTimeline, private val files: Map<InMedia, File>, private val infos: Map<File, MediaInfo?>, private val blank: File, private val newId: () -> String) {
    private val notes = Tally<NoteKind>()
    private val sounds = ArrayList<Sound>()
    private val first = t.video.firstOrNull()?.items.orEmpty().sortedBy { it.at }
    private val size: Pair<Int, Int> = if (t.width > 0 && t.height > 0) t.width to t.height
        else t.video.flatMap { it.items }.firstNotNullOfOrNull { i -> i.media?.let(::shape) } ?: (1920 to 1080)
    private val aspect = size.first.toDouble() / size.second

    /** Se il montaggio usa la foto nera, e con che misure. */
    var usesBlank = false
        private set
    val frame: Pair<Int, Int> get() = size
    val found: List<Note> get() = notes.list(::Note)

    private fun info(m: InMedia) = infos[files.getValue(m)]

    /** Le misure vere del file, o quelle dette dal progetto. */
    private fun shape(m: InMedia): Pair<Int, Int>? = info(m)?.shown?.takeIf { it.first > 0 && it.second > 0 } ?: if (m.width > 0 && m.height > 0) m.width to m.height else null

    private fun aspect(m: InMedia) = shape(m)?.let { it.first.toDouble() / it.second } ?: aspect

    private fun still(m: InMedia) = info(m)?.let { it.kind == MediaKind.PHOTO } ?: m.still
    private fun sound(m: InMedia) = info(m)?.let { it.kind == MediaKind.AUDIO } ?: m.sound
    private fun audible(m: InMedia) = !still(m) && info(m)?.audio != false

    private fun place(i: InItem): Placement = when (val p = i.place) {
        null -> Placement()
        is InPlace.Own -> p.place
        is InPlace.Other -> {
            val (w, h) = shape(i.media!!) ?: size
            val fit = minOf(size.first.toDouble() / w, size.second.toDouble() / h)
            if (p.scale < 0) notes.add(NoteKind.POSITION)
            val scale = abs(p.scale) * when (p.unit) {
                InPlace.Unit.PIXELS -> if (t.width > 0) 1 / fit else 1.0
                InPlace.Unit.FIT -> 1.0
                InPlace.Unit.FILL -> maxOf(size.first.toDouble() / w, size.second.toDouble() / h) / fit
            }
            fun cut(k: Int) = (if (p.byHeight && k % 2 == 0) p.crop[k] * h / w else p.crop[k]).coerceIn(0.0, 1.0)
            Placement(scale, p.x, p.y, cut(0), cut(1), cut(2), cut(3), p.opacity)
        }
    }

    fun build(id: String, name: String): VideoProject {
        val end = (t.video + t.audio).flatMap { r -> r.items.map { it.end } }.plus(t.titles.map { it.end }).maxOrNull() ?: 0
        if (end <= 0 || end > LONGEST || t.titles.size > InTimeline.MAX_ITEMS) throw UnreadableException(tr(R.string.common_unreadable_way))
        val clips = base(end)
        val overlays = above()
        val hidden = overlays.withIndex().filter { it.value.hidden }.map { it.index + 1 }.toSet()
        val made = VideoProject(id, name, clips, t.titles.map { Title(newId(), it.text.take(MAX_TEXT), it.at, it.end, it.x.coerceIn(0.0, 1.0).toFloat(), it.y.coerceIn(0.0, 1.0).toFloat()) }, emptyList(),
            overlays = overlays.flatMap { it.items }.sortedBy { it.at }, hiddenFirst = t.video.firstOrNull()?.hidden == true, hiddenSecond = Tracks.SECOND in hidden, mutedFirst = t.video.firstOrNull()?.muted == true,
            hiddenTracks = hidden - Tracks.SECOND, mutedTracks = overlays.withIndex().filter { it.value.muted }.map { it.index + 1 }.toSet())
        val muted = HashSet<Int>()
        // gli audio rimasti senza la loro immagine vanno sotto quelli delle tracce
        var track = 0
        val all = ArrayList<Sound>()
        for (row in t.audio) for (lane in apart(row.items.filter { i -> (i.media != null && !still(i.media) && !i.muted).also { if (!it && i.media?.let(::still) == true) notes.add(NoteKind.UNKNOWN) } })) {
            track++
            if (row.muted) muted += track
            all += lane.map { sound(it, track) }
        }
        all += sounds.map { it.copy(track = track + 1) }
        val whole = made.copy(sounds = all, mutedSounds = muted)
        val fitted = Tracks.compact(Edits.fit(whole))
        notes.add(NoteKind.TOO_SHORT, whole.titles.size - fitted.titles.size + whole.sounds.size - fitted.sounds.size + maxOf(0, whole.overlays.size - fitted.overlays.size))
        clips.firstOrNull()?.takeIf { it.file != blank }?.let { c -> infos[c.file]?.shown?.takeIf { it.first > 0 && it.second > 0 }?.let { (w, h) -> if (abs(w.toDouble() / h / aspect - 1) > .02) notes.add(NoteKind.FRAME_SHAPE) } }
        return fitted
    }

    private fun gain(i: InItem) = i.gain.coerceIn(-60.0, 24.0).toFloat()

    private fun sound(i: InItem, track: Int) = Sound(newId(), files.getValue(i.media!!), i.at, i.source, i.source + i.length, gain(i), duck = false, track = track)

    private fun clipSound(i: InItem) = if (audible(i.media!!)) ClipSound(gain(i), i.muted) else ClipSound()

    private fun black(clips: MutableList<Clip>, length: Long) {
        var left = length
        usesBlank = true
        while (left > 0) {
            // l'ultima non resta troppo corta per poterla toccare
            val n = if (left < Edits.MAX_STILL + Edits.SHORTEST) left else Edits.MAX_STILL
            clips += Clip(newId(), blank, 0, n, still = true)
            left -= n
        }
    }

    private fun base(end: Long): List<Clip> {
        val clips = ArrayList<Clip>()
        val cuts = t.transitions.sortedBy { it.cut }
        var done = 0L
        var next = 0
        for (i in first) {
            // un vuoto più corto di un fotogramma è solo un arrotondamento
            if (i.at - done > GAP) {
                black(clips, i.at - done)
                done = i.at
            }
            val at = done
            if (i.end - at < 1000) {
                notes.add(NoteKind.TOO_SHORT)
                continue
            }
            val m = i.media
            while (next < cuts.size && cuts[next].cut < at - GAP) next++
            val transition = cuts.getOrNull(next)?.takeIf { abs(it.cut - at) <= GAP && clips.isNotEmpty() }?.let { Transition(TransitionKind.DISSOLVE, it.length) }
            if (m == null || i.hidden || sound(m)) {
                black(clips, i.end - at)
                if (m != null && !i.muted && audible(m)) sounds += sound(i, 1)
            } else {
                val still = still(m)
                val start = if (still) 0 else maxOf(0, i.source + at - i.at)
                val placed = Placement.base(place(i), aspect(m), aspect)
                if (!placed.exact) notes.add(NoteKind.POSITION)
                clips += Clip(newId(), files.getValue(m), start, start + i.end - at, still, transition = transition, sound = clipSound(i), framing = placed.framing)
            }
            done = i.end
        }
        if (end - done > GAP || clips.isEmpty()) black(clips, end - done)
        return clips
    }

    private class Above(val items: List<Overlay>, val hidden: Boolean, val muted: Boolean)

    /** Divide una traccia in più tracce dove i pezzi si sovrappongono. */
    private fun apart(items: List<InItem>): List<List<InItem>> {
        val lanes = ArrayList<MutableList<InItem>>()
        for (i in items.sortedBy { it.at }) (lanes.find { it.last().end <= i.at + 1 } ?: ArrayList<InItem>().also { lanes += it }) += i
        return lanes
    }

    private fun above(): List<Above> {
        class Row(val items: List<InItem>, val from: InTrack)
        val rows = t.video.drop(1).flatMap { r ->
            val (heard, seen) = r.items.partition { it.media != null && sound(it.media) }
            sounds += heard.filter { !it.muted && !r.muted }.map { sound(it, 1) }
            apart(seen.filter { it.media != null && it.length >= 1000 }).map { Row(it, r) }
        }.toMutableList()
        val out = ArrayList<Above>()
        var k = 0
        while (k < rows.size) {
            val row = rows[k]
            val next = rows.getOrNull(k + 1)
            var rest = next?.items.orEmpty()
            val made = row.items.map { i ->
                val copies = if (next == null || next.from.hidden != row.from.hidden) null else copies(i, rest)
                if (copies != null) rest = rest - copies.toSet()
                val base = first.lastOrNull { it.at <= i.at + GAP && it.end > i.at + GAP && it.media != null }
                val look = copies?.let { pair(i, it.first()) } ?: run {
                    val under = base?.takeIf { k == 0 }
                    val over = Placement.over(place(i), aspect(i.media!!), aspect, under?.let(::place), under?.let { aspect(it.media!!) } ?: aspect)
                    if (!over.exact) notes.add(NoteKind.POSITION)
                    over.look
                }
                val still = still(i.media!!)
                val start = if (still) 0 else i.source
                Overlay(newId(), files.getValue(i.media), i.at, start, start + i.length, still, if (i.hidden) look.copy(layout = PairLayout.FIRST) else look, sound = clipSound(i), track = out.size + 1)
            }
            out += Above(made, row.from.hidden, row.from.muted)
            if (rest.size < next?.items.orEmpty().size) {
                if (rest.isEmpty()) rows.removeAt(k + 1) else rows[k + 1] = Row(rest, next!!.from)
            }
            k++
        }
        return out
    }

    /** Dove le due riprese si scambiano il posto, sopra c'è una copia muta di A (la mettiamo noi esportando): i pezzi che la fanno, sotto a tutto [i]; null se non è così. */
    private fun copies(i: InItem, above: List<InItem>): List<InItem>? {
        val here = above.filter { it.at >= i.at - GAP && it.end <= i.end + GAP }.sortedBy { it.at }
        if (here.isEmpty() || i.hidden || abs(here.first().at - i.at) > GAP || abs(here.last().end - i.end) > GAP) return null
        if (here.zipWithNext().any { (a, b) -> abs(b.at - a.end) > GAP }) return null
        val same = here.all { c -> c.muted && !c.hidden && first.any { a -> !a.hidden && a.media != null && a.media == c.media && c.at >= a.at - GAP && c.end <= a.end + GAP && (still(a.media) || abs(c.source - a.source - (c.at - a.at)) <= GAP) } || c.media != null && still(c.media) && first.any { a -> a.media == c.media && c.at >= a.at - GAP && c.end <= a.end + GAP } }
        return here.takeIf { same }
    }

    /** Come stanno insieme il pezzo [i] e la copia di A [copy]; null se non è una disposizione delle nostre. */
    private fun pair(i: InItem, copy: InItem): PairLook? {
        val second = place(i)
        val mine = place(copy)
        val over = Placement.over(second, aspect(i.media!!), aspect, mine, aspect(copy.media!!))
        if (over.look.layout == PairLayout.HALVES) return over.look
        if (over.look.layout != PairLayout.SECOND) return null
        val inset = Placement.over(mine, aspect(copy.media), aspect)
        if (inset.look.layout != PairLayout.INSET) return null
        if (!inset.exact) notes.add(NoteKind.POSITION)
        return inset.look.copy(swapped = true, first = inset.look.other, other = if (second.plain) Framing() else over.look.other)
    }

    companion object {
        /** Più di un giorno non è un montaggio da telefono. */
        const val LONGEST = 24 * 3_600_000_000L
        private const val MAX_TEXT = 20_000
        /** Meno di un fotogramma, anche a 50 al secondo. */
        private const val GAP = 12_000L
    }
}
