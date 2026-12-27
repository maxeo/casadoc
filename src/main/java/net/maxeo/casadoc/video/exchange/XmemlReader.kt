package net.maxeo.casadoc.video.exchange

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.video.exchange.Rational.Companion.sane
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.ooxml.XmlNode
import kotlin.math.abs
import kotlin.math.log10

/** Final Cut Pro 7 XML, come lo scrivono Premiere Pro, DaVinci Resolve e gli altri. */
internal class XmemlReader(private val root: XmlNode) {
    private val notes = Tally<NoteKind>()
    private val files = HashMap<String, XmlNode>()
    private val media = HashMap<String, InMedia>()
    private var width = 0
    private var height = 0

    fun read(): InTimeline {
        val sequences = ArrayList<XmlNode>()
        // il contenuto di un file si scrive solo la prima volta, dovunque capiti
        for (n in root.descendants()) if (n.name == "file") n["id"]?.let { if (n.children.isNotEmpty()) files.putIfAbsent(it, n) }
        fun find(n: XmlNode) {
            for (c in n.children) if (c.name == "sequence") sequences += c else if (c.name in FOLDERS) find(c)
        }
        find(root)
        val s = sequences.firstOrNull { it.child("media")?.descendants()?.any { c -> c.name == "clipitem" } == true } ?: sequences.firstOrNull() ?: throw UnreadableException(tr(R.string.common_unreadable_way))
        notes.add(NoteKind.MORE_TIMELINES, sequences.size - 1)
        notes.add(NoteKind.MARKERS, s.children("marker").size)
        val rate = rate(s) ?: rate(s.path("media", "video", "format", "samplecharacteristics")) ?: FrameRate.DEFAULT.exact
        val picture = s.path("media", "video", "format", "samplecharacteristics")
        width = size(picture?.child("width"))
        height = size(picture?.child("height"))
        val titles = ArrayList<InTitle>()
        val transitions = ArrayList<InTransition>()
        val video = s.path("media", "video")?.children("track").orEmpty().map { track(it, rate, true, titles, transitions) }
        val sound = s.path("media", "audio")
        val audio = sound?.children("track").orEmpty().map { track(it, rate, false, titles, transitions) }
        val (whole, rest) = InTimeline.joined(video, audio, silent = !sound?.children("track").isNullOrEmpty())
        return InTimeline(s.child("name")?.text.orEmpty().trim(), width, height, whole.filter { it.items.isNotEmpty() }, rest, titles, transitions, notes)
    }

    private fun size(n: XmlNode?) = n?.text?.trim()?.toIntOrNull()?.takeIf { it in 1..65_536 } ?: 0

    /** `timebase` è il numero intero, `ntsc` dice che è quello un po' più lento. */
    private fun rate(n: XmlNode?): Rational? {
        val r = n?.child("rate") ?: return null
        val base = Rational.number(r.child("timebase")?.text)?.takeIf { it > Rational.ZERO } ?: return null
        return FrameRate.exactly(if (yes(r.child("ntsc"))) base * Rational.of(1000, 1001) else base)
    }

    private fun yes(n: XmlNode?, fallback: Boolean = false) = n?.text?.trim()?.let { it.equals("TRUE", true) || it == "1" } ?: fallback

    private fun number(n: XmlNode?, name: String) = Rational.number(n?.child(name)?.text)

    private fun track(n: XmlNode, rate: Rational, video: Boolean, titles: MutableList<InTitle>, transitions: MutableList<InTransition>): InTrack {
        val on = yes(n.child("enabled"), true)
        val all = n.children.filter { it.name in ITEMS }
        val items = ArrayList<InItem>()
        for ((k, i) in all.withIndex()) {
            val before = all.getOrNull(k - 1)?.takeIf { it.name == "transitionitem" }
            val after = all.getOrNull(k + 1)?.takeIf { it.name == "transitionitem" }
            if (i.name == "transitionitem") {
                val pair = all.getOrNull(k - 1)?.name == "clipitem" && all.getOrNull(k + 1)?.name == "clipitem"
                val from = number(i, "start") ?: continue
                val to = number(i, "end") ?: continue
                if (!video) notes.add(NoteKind.AUDIO_FADES)
                else if (!pair || to <= from) notes.add(NoteKind.TRANSITIONS)
                else {
                    if (!i.path("effect", "effectid")?.text.orEmpty().contains("dissolve", true)) notes.add(NoteKind.TRANSITIONS)
                    transitions += InTransition((cut(i) / rate).sane().micros, ((to - from) / rate).sane().micros)
                }
                continue
            }
            // -1: il bordo è quello del passaggio accanto, e quello vero è il taglio
            val start = number(i, "start")
            val end = number(i, "end")
            val at = if (start != null && start >= Rational.ZERO) start else before?.let(::cut)
            val length = number(i, "in")?.let { a -> number(i, "out")?.let { b -> (b - a) } }
            val own = rate(i) ?: rate
            val until = if (end != null && end >= Rational.ZERO) end else after?.let(::cut) ?: length?.let { l -> at?.let { it + l / own * rate } }
            if (at == null || until == null || until <= at) {
                notes.add(NoteKind.UNKNOWN)
                continue
            }
            val skipped = if (start != null && start < Rational.ZERO && before != null) (at - (number(before, "start") ?: at)) / rate else Rational.ZERO
            val from = (at / rate).sane().micros
            val to = (until / rate).sane().micros
            if (i.name == "generatoritem") {
                val text = parameter(i.child("effect"), "str")?.child("value")?.text?.trim()
                if (text.isNullOrEmpty()) notes.add(NoteKind.GENERATORS)
                else if (on && yes(i.child("enabled"), true)) {
                    val origin = parameter(i.child("effect"), "origin")?.child("value")
                    titles += InTitle(text.replace("\r\n", "\n").replace('\r', '\n'), from, to, .5 + decimal(origin?.child("horiz"), 0.0, -1.0, 1.0), .5 + decimal(origin?.child("vert"), 0.0, -1.0, 1.0))
                }
                continue
            }
            notes.add(NoteKind.MARKERS, i.children("marker").size)
            val file = i.child("file")?.let(::media)
            if (file == null) {
                notes.add(if (i.child("sequence") != null || i.child("multiclip") != null) NoteKind.COMPOUND else NoteKind.GENERATORS)
                if (!video) continue
            }
            var item = InItem(file, from, to, (((number(i, "in") ?: Rational.ZERO) / own + skipped).sane().micros).coerceAtLeast(0), id = i["id"], links = i.children("link").mapNotNull { it.child("linkclipref")?.text?.trim() }.toSet())
            val shown = yes(i.child("enabled"), true)
            item = if (video) item.copy(place = place(i), hidden = !shown) else item.copy(gain = gain(i), muted = !shown)
            items += item
        }
        return InTrack(items, video && !on, !video && !on)
    }

    /** Dove cade il taglio di un passaggio, in fotogrammi. */
    private fun cut(t: XmlNode): Rational {
        val from = number(t, "start") ?: Rational.ZERO
        val to = number(t, "end") ?: from
        return when (t.child("alignment")?.text?.trim()?.lowercase()) {
            "start", "start-black" -> from
            "end", "end-black" -> to
            else -> (from + to) / Rational.of(2)
        }
    }

    private fun media(n: XmlNode): InMedia? {
        val id = n["id"]
        val key = id ?: n.child("pathurl")?.text ?: return null
        media[key]?.let { return it }
        val whole = (if (n.children.isEmpty()) files[id] else n) ?: return null
        val path = InTimeline.path(whole.child("pathurl")?.text.orEmpty())
        val name = InTimeline.fileName(path).ifBlank { whole.child("name")?.text.orEmpty().trim() }
        if (name.isBlank()) return null
        val picture = whole.path("media", "video", "samplecharacteristics")
        return InMedia(key, path, name, size(picture?.child("width")), size(picture?.child("height")), InTimeline.photo(name), whole.child("media")?.let { it.child("audio") != null }).also { media[key] = it }
    }

    private fun parameter(effect: XmlNode?, id: String) = effect?.children("parameter").orEmpty().find { p -> p.child("parameterid")?.text?.trim().equals(id, true) }?.also {
        if (it.child("keyframe") != null) notes.add(NoteKind.ANIMATION)
    }

    /** Il valore, o quello del primo dei suoi istanti se cambia. */
    private fun value(effect: XmlNode?, id: String) = parameter(effect, id)?.let { it.child("keyframe")?.child("value") ?: it.child("value") }

    private fun effects(clip: XmlNode) = clip.children("filter").filter { yes(it.child("enabled"), true) }.mapNotNull { it.child("effect") }

    private fun place(clip: XmlNode): InPlace {
        var scale = 1.0
        var x = 0.0
        var y = 0.0
        var opacity = 1.0
        var crop = listOf(0.0, 0.0, 0.0, 0.0)
        for (e in effects(clip)) when (e.child("effectid")?.text?.trim()?.lowercase()) {
            "basic" -> {
                scale = decimal(value(e, "scale"), 100.0, -100_000.0, 100_000.0) / 100
                val center = value(e, "center")
                x = decimal(center?.child("horiz"), 0.0, -100.0, 100.0)
                y = decimal(center?.child("vert"), 0.0, -100.0, 100.0)
                if (abs(decimal(value(e, "rotation"), 0.0, -1e6, 1e6)) > .05) notes.add(NoteKind.POSITION)
            }
            "crop" -> crop = listOf("left", "top", "right", "bottom").map { decimal(value(e, it), 0.0, 0.0, 100.0) / 100 }
            "opacity" -> opacity = decimal(value(e, "opacity"), 100.0, 0.0, 100.0) / 100
            "timeremap" -> if (abs(decimal(value(e, "speed"), 100.0, -1e6, 1e6) - 100) > .01 || yes(value(e, "reverse"))) notes.add(NoteKind.SPEED)
            else -> notes.add(NoteKind.EFFECTS)
        }
        return InPlace.Other(InPlace.Unit.PIXELS, scale, .5 + x, .5 + y, crop, false, opacity)
    }

    /** Il volume è un numero per cui si moltiplica; qui sono decibel. */
    private fun gain(clip: XmlNode): Double {
        var gain = 0.0
        for (e in effects(clip)) when (e.child("effectid")?.text?.trim()?.lowercase()) {
            "audiolevels" -> gain += decimal(value(e, "level"), 1.0, 0.0, 1000.0).let { if (it <= 1e-5) -100.0 else 20 * log10(it) }
            "audiopan", "timeremap" -> {}
            else -> notes.add(NoteKind.EFFECTS)
        }
        return gain
    }

    private fun decimal(n: XmlNode?, fallback: Double, least: Double, most: Double) = decimal(n?.text, fallback, least, most)

    private companion object {
        val ITEMS = setOf("clipitem", "generatoritem", "transitionitem")
        val FOLDERS = setOf("project", "children", "bin")
    }
}

/** Un numero di un file altrui, che non esce mai dai limiti. */
internal fun decimal(text: String?, fallback: Double, least: Double, most: Double) = Rational.number(text)?.double?.coerceIn(least, most) ?: fallback
