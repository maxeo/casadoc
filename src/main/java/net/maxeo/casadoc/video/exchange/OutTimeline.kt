package net.maxeo.casadoc.video.exchange

import net.maxeo.casadoc.video.ClipLooks
import net.maxeo.casadoc.video.ClipSound
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.ExportPlan
import net.maxeo.casadoc.video.Framing
import net.maxeo.casadoc.video.KeepEdits
import net.maxeo.casadoc.video.OverlayEdits
import net.maxeo.casadoc.video.PairGeometry
import net.maxeo.casadoc.video.PairRect
import net.maxeo.casadoc.video.PairBorder
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairShape
import net.maxeo.casadoc.video.PairTrack
import net.maxeo.casadoc.video.SourceInfo
import net.maxeo.casadoc.video.TransitionKind
import net.maxeo.casadoc.video.Tracks
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.lookAt
import java.io.File
import kotlin.math.roundToInt

/** Un file del montaggio. [length] sono i fotogrammi del montaggio che può dare; null se non si sa, o se è una foto. */
internal class OutMedia(val id: Int, val file: File, val name: String, val info: MediaInfo?, val still: Boolean, val rate: FrameRate, val length: Long?, val width: Int, val height: Int) {
    /** Di un file che non c'è si suppone che si sentisse. */
    val channels = if (still) 0 else info?.channels ?: 2
    val video get() = info?.kind != MediaKind.AUDIO
    val sampleRate get() = info?.sampleRate?.takeIf { it > 0 } ?: 48_000
    val aspect get() = width.toDouble() / height
}

/** Se un pezzo ha il suo audio: non ne ha, è spento, si sente. */
internal enum class OutSound { NONE, MUTED, ON }

/** Attorno al taglio: [before] fotogrammi prima e [after] dopo. O sono uguali, o uno è zero. */
internal class OutTransition(val before: Long, val after: Long)

/** Un pezzo nella sua traccia, tutto in fotogrammi del montaggio. [transition] è il passaggio dal pezzo prima. */
internal class OutItem(val media: OutMedia, val at: Long, val source: Long, val length: Long, val place: Placement, val hidden: Boolean, val sound: OutSound, val gain: Float, val transition: OutTransition? = null) {
    val end get() = at + length
}

internal class OutTrack(val items: List<OutItem>, val hidden: Boolean, val muted: Boolean)

internal class OutTitle(val text: String, val at: Long, val end: Long, val x: Double, val y: Double)

/** Il montaggio com'è per gli altri programmi: tracce di pezzi coi tempi in fotogrammi esatti. La prima traccia video è la striscia A, senza buchi. */
internal class OutTimeline(
    val name: String, val rate: FrameRate, val width: Int, val height: Int, val length: Long, val media: List<OutMedia>, val video: List<OutTrack>, val audio: List<OutTrack>,
    /** Su più tracce se due si vedono insieme. */
    val titles: List<List<OutTitle>>,
) {
    val aspect get() = width.toDouble() / height

    companion object {
        /** Quanto alzano al massimo gli altri programmi. */
        const val MAX_GAIN = 12f

        fun of(p: VideoProject, info: (File) -> MediaInfo?, losses: Tally<LossKind>, name: String = p.name): OutTimeline {
            require(p.clips.isNotEmpty())
            losses.add(LossKind.SPEED, p.clips.count { it.speed != 1f } + p.overlays.count { it.speed != 1f })
            losses.add(LossKind.KEEP, KeepEdits.all(p).size)
            losses.add(LossKind.FADES, listOf(p.fadeIn, p.fadeOut).count { it > 0 } + p.sounds.count { it.fadeIn > 0 || it.fadeOut > 0 })
            losses.add(LossKind.FRAME_EDITS, p.clips.sumOf { it.patches.size } + p.overlays.sumOf { it.patches.size })
            return Builder(plain(bare(p)), info, losses, name).build()
        }

        /** Senza i ritocchi: anche i loro file, che altrove non servono a niente. */
        private fun bare(p: VideoProject) = p.copy(clips = p.clips.map { it.copy(patches = emptyList()) }, overlays = p.overlays.map { it.copy(patches = emptyList()) })

        /** Tutto a velocità normale: così ogni pezzo sta ancora dentro il suo file. */
        private fun plain(p: VideoProject): VideoProject {
            val first = p.clips.indices.fold(p) { q, i -> Edits.speed(q, i, 1f) }
            return p.overlays.fold(first) { q, o -> OverlayEdits.speed(q, o.id, 1f) }
        }
    }

    private class Builder(val p: VideoProject, info: (File) -> MediaInfo?, val losses: Tally<LossKind>, val name: String) {
        private val infos = p.media.associateWith(info)
        private val stills = (p.clips.filter { it.still }.flatMap { listOfNotNull(it.file, it.second?.file) } + p.overlays.filter { it.still }.map { it.file }).toSet()
        private val rate = (p.clips.filter { !it.still }.map { it.file } + p.overlays.map { it.file }).firstNotNullOfOrNull { f -> infos[f]?.let { FrameRate.timeline(it.fps) } } ?: FrameRate.DEFAULT
        private val plan = ExportPlan.of(p, { f -> infos[f]?.takeIf { it.width > 0 && it.height > 0 }?.let { SourceInfo(it.width, it.height, it.rotation, 0, false, it.audio) } }, false)
        private val width = plan?.width ?: 1920
        private val height = plan?.height ?: 1080
        private val aspect = width.toDouble() / height
        private val length = rate.frame(p.length)
        private val names = MediaNames()
        private val media = p.media.withIndex().associate { (i, f) ->
            val known = infos[f]
            val still = known?.let { it.kind == MediaKind.PHOTO } ?: (f in stills)
            val (w, h) = known?.shown?.takeIf { it.first > 0 && it.second > 0 } ?: (width to height)
            // l'ultimo fotogramma intero: chiederne uno in più lascerebbe un buco
            val frames = known?.length?.takeIf { it > 0 && !still }?.let { rate.frame(it) - if (rate.micros(rate.frame(it)) > it + 1000) 1 else 0 }
            f to OutMedia(i + 1, f, names.name(f.name), known, still, known?.let { FrameRate.near(it.fps) } ?: rate, frames, w, h)
        }

        fun build(): OutTimeline {
            for (f in p.media) {
                val known = infos[f]
                if (known == null) losses.add(LossKind.MISSING_FILES) else if (known.variable && known.kind == MediaKind.VIDEO) losses.add(LossKind.VARIABLE_RATE)
            }
            val first = first()
            val video = ArrayList<OutTrack>()
            video += OutTrack(first, p.hiddenFirst, p.mutedFirst)
            for (t in Tracks.SECOND..Tracks.last(p)) {
                val main = ArrayList<OutItem>()
                val copies = ArrayList<OutItem>()
                if (t == Tracks.SECOND) for ((i, c) in p.clips.withIndex()) {
                    val s = c.second ?: continue
                    effects(s.effects.orEmpty())
                    val base = first[i]
                    // la seconda ripresa può cominciare dopo la prima, o finire prima
                    val media = media.getValue(s.file)
                    val shift = rate.frame(c.start + s.offset)
                    val from = maxOf(base.at, base.at - shift)
                    val to = minOf(base.end, media.length?.let { base.at + it - shift } ?: base.end)
                    pair(s, media, p.starts[i] - c.start, from, to, shift - base.at, OutSound.NONE to 0f, true, first, main, copies)
                }
                for (o in p.overlays.filter { it.track == t }.sortedBy { it.at }) {
                    effects(o.effects)
                    sound(o.sound)
                    if (o.pose.changes) losses.add(LossKind.TURN)
                    val at = rate.frame(o.at)
                    val media = media.getValue(o.file)
                    val to = minOf(rate.frame(o.until), length)
                    pair(o, media, o.at - o.start, at, to, source(media, o.start, to - at) - at, soundOf(media, o.sound), Tracks.restsOnFirst(p, o), first, main, copies)
                }
                if (main.isNotEmpty()) video += OutTrack(main.sortedBy { it.at }, p.hidden(t), t in p.mutedTracks)
                if (copies.isNotEmpty()) video += OutTrack(copies.sortedBy { it.at }, p.hidden(t), false)
            }
            val audio = (1..Tracks.lastSound(p)).mapNotNull { t ->
                val items = p.sounds.filter { it.track == t }.sortedBy { it.at }.mapNotNull { s ->
                    if (s.ducks) losses.add(LossKind.DUCKING)
                    if (s.clean || s.voice) losses.add(LossKind.VOICE)
                    val at = rate.frame(s.at)
                    val to = minOf(rate.frame(s.until), length)
                    val media = media.getValue(s.file)
                    if (to <= at) null else OutItem(media, at, source(media, s.start, to - at), to - at, Placement(), true, OutSound.ON, gain(s.gain))
                }
                if (items.isEmpty()) null else OutTrack(items, false, t in p.mutedSounds)
            }
            return OutTimeline(SafeXml.clean(name), rate, width, height, length, media.values.toList(), video, audio, titles())
        }

        /** Da dove si parte nel file: se arrotondando si andrebbe oltre la fine, un fotogramma prima. */
        private fun source(media: OutMedia, start: Long, length: Long): Long {
            if (media.still) return 0
            val at = maxOf(0, rate.frame(start))
            return media.length?.let { minOf(at, maxOf(0, it - length)).takeIf { s -> at - s <= 2 } } ?: at
        }

        private fun first(): List<OutItem> {
            val starts = p.starts
            val items = ArrayList<OutItem>()
            p.clips.forEachIndexed { i, c ->
                effects(c.effects)
                sound(c.sound)
                if (c.pose.changes) losses.add(LossKind.TURN)
                val at = rate.frame(starts[i])
                val media = media.getValue(c.file)
                val length = maxOf(1, rate.frame(starts[i] + c.length) - at)
                val source = source(media, c.start, length)
                val place = c.framing?.let { f ->
                    if (f.moves.any { m -> m.at < c.end && !same(m.framing.zoom - f.at(c.start).zoom, m.framing.x - f.at(c.start).x, m.framing.y - f.at(c.start).y) }) losses.add(LossKind.MOVES)
                    Placement.of(f.at(c.start), media.aspect, aspect)
                } ?: if (p.fill) Placement.of(Framing(), media.aspect, aspect) else Placement()
                val (on, gain) = soundOf(media, c.sound)
                items += OutItem(media, at, source, length, place, false, on, gain, items.lastOrNull()?.let { transition(i, it, media, source) })
            }
            return items
        }

        private fun same(vararg differences: Float) = differences.all { it > -.01f && it < .01f }

        /** Gli altri programmi non fermano l'immagine: durante il passaggio serve altro video oltre il taglio, da tutte e due le parti. */
        private fun transition(i: Int, before: OutItem, media: OutMedia, source: Long): OutTransition? {
            val t = p.clips[i].transition ?: return null
            val half = rate.frame(ClipLooks.half(p, i, t))
            if (half < 1) return null
            val most = 2 * half
            val head = if (media.still) most else minOf(most, source)
            val tail = if (before.media.still) most else before.media.length?.let { minOf(most, maxOf(0, it - before.source - before.length)) } ?: most
            val even = minOf(half, head, tail)
            val made = if (2 * even >= maxOf(head, tail)) OutTransition(even, even) else if (head >= tail) OutTransition(head, 0) else OutTransition(0, tail)
            if (made.before + made.after < 2) {
                losses.add(LossKind.TRANSITION_DROPPED)
                return null
            }
            if (made.before + made.after < most) losses.add(LossKind.TRANSITION_SHORTENED)
            if (t.kind != TransitionKind.DISSOLVE) losses.add(LossKind.TRANSITION_KIND)
            return made
        }

        /**
         * Una ripresa sopra le altre, da [from] a [to]; il suo tempo t è t + [shift] nel montaggio, e il fotogramma f è f + [source] nel file. Dove cambia la disposizione
         * si divide. Quando anche A cambia posto (le due metà, o A nel riquadro) sopra ci va una sua copia muta: sotto A resta intera, coi suoi passaggi.
         */
        private fun pair(track: PairTrack, media: OutMedia, shift: Long, from: Long, to: Long, source: Long, sound: Pair<OutSound, Float>, onFirst: Boolean, first: List<OutItem>, main: MutableList<OutItem>, copies: MutableList<OutItem>) {
            if (to <= from) return
            val begin = rate.micros(from) - shift
            val end = rate.micros(to) - shift
            var look = track.lookAt(begin)
            val cuts = arrayListOf(from to look)
            var moved = false
            for (m in track.moves) {
                if (m.at <= begin || m.at >= end) {
                    if (m.at >= end && track.lookAt(end).distance(look) > .01f) moved = true
                    continue
                }
                if (m.look.sameChoices(look)) {
                    if (m.look.distance(look) > .01f) moved = true
                    continue
                }
                look = m.look
                val at = rate.frame(m.at + shift).coerceIn(from, to)
                if (at == cuts.last().first) cuts[cuts.size - 1] = at to look else if (at < to) cuts += at to look
            }
            if (moved) losses.add(LossKind.MOVES)
            if (cuts.any { (_, l) -> l.layout == PairLayout.HALVES && turned(l) != l.tilt }) losses.add(LossKind.SLANTED_SPLIT)
            if (cuts.any { (_, l) -> l.layout == PairLayout.INSET && (l.border != PairBorder.NONE || l.shape == PairShape.CIRCLE || l.corner > 0 || l.feather > 0) || l.layout == PairLayout.HALVES && l.feather > 0 }) losses.add(LossKind.FRAME_STYLE)
            if (!onFirst && cuts.any { (_, l) -> changesFirst(l) }) losses.add(LossKind.COMPOSITE)
            cuts.forEachIndexed { k, (a, made) ->
                val b = cuts.getOrNull(k + 1)?.first ?: to
                val l = made.copy(tilt = if (made.layout == PairLayout.HALVES) turned(made) else made.tilt)
                val place = placed(l, 1, media.aspect)
                main += OutItem(media, a, if (media.still) 0 else maxOf(0, a + source), b - a, place ?: Placement(), place == null, sound.first, sound.second)
                if (onFirst && !p.hiddenFirst && changesFirst(l)) for (c in first) {
                    val s = maxOf(a, c.at)
                    val e = minOf(b, c.end)
                    if (e > s) copies += OutItem(c.media, s, if (c.media.still) 0 else c.source + s - c.at, e - s, checkNotNull(placed(l, 0, c.media.aspect)), false, OutSound.NONE, 0f)
                }
            }
        }

        /** Con «Riempi», a tutto schermo e senza un'inquadratura fatta a mano, l'immagine copre il fotogramma. */
        private fun placed(l: PairLook, index: Int, source: Double) =
            if (p.fill && l.layout != PairLayout.HALVES && PairGeometry(aspect.toFloat()).slot(l, index) == PairRect.FULL && l.framing(index) == Framing()) Placement.of(Framing(), source, aspect)
                .copy(opacity = if (l.inset(index)) l.opacity.toDouble() else 1.0)
            else Placement.of(l, index, source, aspect)

        private fun changesFirst(l: PairLook) = l.layout == PairLayout.HALVES || l.inset(0)

        private fun turned(l: PairLook) = (l.tilt / 90).roundToInt() * 90f

        private fun effects(all: List<Effect>) {
            val on = all.filter { it.amount > 0 }.map { it.kind }
            if (EffectKind.KEY in on) losses.add(LossKind.GREEN_SCREEN)
            if (on.any { it == EffectKind.COLOR || it == EffectKind.GRADE || it in EffectKind.PRESETS }) losses.add(LossKind.COLORS)
            if (on.any { it != EffectKind.KEY && it != EffectKind.COLOR && it != EffectKind.GRADE && it !in EffectKind.PRESETS }) losses.add(LossKind.EFFECTS)
        }

        private fun sound(s: ClipSound) {
            if (!s.muted && (s.clean || s.voice)) losses.add(LossKind.VOICE)
        }

        private fun soundOf(media: OutMedia, s: ClipSound) = if (media.channels == 0) OutSound.NONE to 0f else (if (s.muted) OutSound.MUTED else OutSound.ON) to gain(s.gain)

        private fun gain(value: Float): Float {
            if (value > MAX_GAIN) losses.add(LossKind.VOLUME_LIMITED)
            return value.coerceIn(-96f, MAX_GAIN)
        }

        private fun titles(): List<List<OutTitle>> {
            val tracks = ArrayList<MutableList<OutTitle>>()
            for (t in p.titles.sortedBy { it.start }) {
                val at = rate.frame(maxOf(0, t.start))
                val end = minOf(rate.frame(t.end), length)
                if (end <= at || t.text.isBlank()) continue
                if (t.style != null) losses.add(LossKind.TEXT_STYLE)
                val title = OutTitle(SafeXml.clean(t.text), at, end, t.x.toDouble(), t.y.toDouble())
                (tracks.find { it.last().end <= at } ?: ArrayList<OutTitle>().also { tracks += it }) += title
            }
            return tracks
        }
    }
}
