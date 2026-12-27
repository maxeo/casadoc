package net.maxeo.casadoc.video.exchange

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.video.exchange.Rational.Companion.sane
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.ooxml.XmlNode
import kotlin.math.abs

/** FCPXML, dalle versioni vecchie alle nuove: i pezzi stanno in fila nello `spine`, e gli altri agganciati a loro. */
internal class FcpxmlReader(private val root: XmlNode) {
    private val notes = Tally<NoteKind>()
    private val resources = root.child("resources")?.children.orEmpty().filter { it["id"] != null }.associateBy { it["id"]!! }
    private val media = HashMap<String, InMedia?>()
    /** I pezzi e gli audio di ogni livello: 0 è lo `spine`. */
    private val lanes = sortedMapOf<Int, MutableList<InItem>>()
    private val sounds = sortedMapOf<Int, MutableList<InItem>>()
    private val titles = ArrayList<InTitle>()
    private val transitions = ArrayList<InTransition>()
    private var width = 0
    private var height = 0

    fun read(): InTimeline {
        val projects = ArrayList<XmlNode>()
        fun find(n: XmlNode) {
            for (c in n.children) if (c.name == "project") projects += c else if (c.name == "library" || c.name == "event") find(c)
        }
        find(root)
        val project = projects.firstOrNull { it.child("sequence") != null } ?: throw UnreadableException(tr(R.string.common_unreadable_way))
        notes.add(NoteKind.MORE_TIMELINES, projects.size - 1)
        val s = checkNotNull(project.child("sequence"))
        resources[s["format"]]?.let {
            width = size(it["width"])
            height = size(it["height"])
        }
        // i nomi dei formati di Apple dicono la misura quando non è scritta
        if (width == 0 || height == 0) resources[s["format"]]?.get("name")?.let { name ->
            Regex("(\\d{3,5})x(\\d{3,5})").find(name)?.let {
                width = size(it.groupValues[1])
                height = size(it.groupValues[2])
            }
                ?: Regex("(\\d{3,4})[pi]").find(name)?.let {
                    height = size(it.groupValues[1])
                    width = height * 16 / 9
                }
        }
        s.child("spine")?.let { spine(it, Rational.ZERO, Rational.seconds(s["tcStart"]) ?: Rational.ZERO, 0, true) }
        // qui le tracce non ci sono: una è nascosta se lo sono tutti i suoi pezzi
        val video = lanes.values.map { all -> if (all.all { it.hidden }) InTrack(all.map { it.copy(hidden = false) }, hidden = true) else InTrack(all) }
        val audio = sounds.entries.sortedByDescending { it.key }.map { InTrack(it.value) }
        InTimeline.limit(video + audio)
        return InTimeline(project["name"].orEmpty().trim(), width, height, video, audio, titles, transitions, notes)
    }

    private fun size(text: String?) = text?.trim()?.toIntOrNull()?.takeIf { it in 1..65_536 } ?: 0

    /** I pezzi in fila: l'istante [origin] dei loro tempi cade ad [at] nel montaggio. */
    private fun spine(n: XmlNode, at: Rational, origin: Rational, lane: Int, base: Boolean) {
        var next = at
        n.children.forEachIndexed { k, c ->
            val length = Rational.seconds(c["duration"])
            if (c.name == "transition") {
                val from = Rational.seconds(c["offset"])?.let { at + it - origin }
                val between = n.children.getOrNull(k - 1)?.name in CLIPS && n.children.getOrNull(k + 1)?.name in CLIPS
                if (!base || !between || from == null || length == null || length <= Rational.ZERO) notes.add(NoteKind.TRANSITIONS)
                else {
                    val name = c.child("filter-video")?.get("name") ?: c["name"].orEmpty()
                    if (!name.contains("dissolve", true)) notes.add(NoteKind.TRANSITIONS)
                    // il taglio è la fine del pezzo prima
                    transitions += InTransition(next.sane().micros, length.sane().micros)
                }
                return@forEachIndexed
            }
            if (c.name !in CLIPS && c.name != "gap") {
                other(c)
                return@forEachIndexed
            }
            val start = Rational.seconds(c["offset"])?.let { at + it - origin } ?: next
            clip(c, start.sane(), lane)
            next = start + (length ?: Rational.ZERO)
        }
    }

    private fun clip(n: XmlNode, at: Rational, lane: Int) {
        if (n.name == "audition") {
            // fra le alternative vale la prima, quella scelta
            n.children.firstOrNull { it.name in CLIPS }?.let { clip(it, at, lane) }
            return
        }
        val asset = resources[n["ref"]]?.takeIf { it.name == "asset" }
        val zero = Rational.seconds(asset?.get("start")) ?: Rational.ZERO
        val local = Rational.seconds(n["start"]) ?: if (asset != null && n.name != "title") zero else Rational.ZERO
        val length = Rational.seconds(n["duration"]) ?: Rational.seconds(asset?.get("duration")) ?: Rational.ZERO
        if (length < Rational.ZERO || at < Rational.ZERO) throw UnreadableException(tr(R.string.common_file_damaged))
        val from = at.micros
        val to = (at + length).sane().micros
        val inside = n.children.filter { it.name in HUNG }
        when (n.name) {
            "gap" -> {}
            "title" -> title(n, from, to)
            "asset-clip", "video", "audio" ->
                if (asset != null) item(n, file(n["ref"]!!, asset), from, to, local - zero, lane, n.name == "video", n.name == "audio")
                else {
                    notes.add(NoteKind.GENERATORS)
                    if (n.name != "audio") lanes.getOrPut(lane) { ArrayList() } += InItem(null, from, to, 0)
                }
            "clip", "sync-clip" -> {
                val seen = generateSequence(inside.firstOrNull { it["lane"] == null }) { v -> if (v.name == "spine") v.children.firstOrNull { it.name in CLIPS } else null }.lastOrNull()
                val own = resources[seen?.get("ref")]?.takeIf { it.name == "asset" }
                if (n.name == "sync-clip") notes.add(NoteKind.COMPOUND)
                if (seen == null || own == null) {
                    notes.add(NoteKind.COMPOUND)
                    lanes.getOrPut(lane) { ArrayList() } += InItem(null, from, to, 0)
                } else {
                    val first = Rational.seconds(own["start"]) ?: Rational.ZERO
                    val source = (Rational.seconds(seen["start"]) ?: first) + local - (Rational.seconds(seen["offset"]) ?: Rational.ZERO) - first
                    // senza un audio agganciato al video, il pezzo è muto
                    val heard = seen.name != "video" || seen.children.any { it.name == "audio" } || inside.any { it.name == "audio" }
                    item(n, file(seen["ref"]!!, own), from, to, source, lane, seen.name == "video" && heard.not(), seen.name == "audio")
                }
            }
            else -> {
                notes.add(NoteKind.COMPOUND)
                lanes.getOrPut(lane) { ArrayList() } += InItem(null, from, to, 0)
            }
        }
        for (c in n.children) {
            if (c.name in HUNG && c["lane"] != null) {
                val level = (c["lane"]!!.trim().toIntOrNull()?.takeIf { it in -1000..1000 } ?: 1).let { if (it == 0) 1 else it }
                val start = at + (Rational.seconds(c["offset"]) ?: local) - local
                // quello che comincia prima dell'inizio del montaggio non si può tenere
                if (start < Rational.ZERO) notes.add(NoteKind.UNKNOWN)
                else if (c.name == "spine") spine(c, start, Rational.ZERO, (lane + level).coerceIn(-1000, 1000), false)
                else clip(c, start.sane(), (lane + level).coerceIn(-1000, 1000))
            } else if (c.name !in HUNG) other(c)
        }
    }

    private fun other(n: XmlNode) {
        when (n.name) {
            in KNOWN -> {}
            "marker", "chapter-marker", "analysis-marker" -> notes.add(NoteKind.MARKERS)
            "timeMap" -> notes.add(NoteKind.SPEED)
            "filter-video", "filter-audio", "filter-video-mask", "adjust-stabilization", "adjust-rollingShutter", "adjust-corners", "adjust-colorConform", "adjust-360-transform", "adjust-reorient", "adjust-orientation", "adjust-cinematic",
            "adjust-loudness", "adjust-noiseReduction", "adjust-humReduction", "adjust-EQ", "adjust-matchEQ", "adjust-voiceIsolation" -> notes.add(NoteKind.EFFECTS)
            else -> notes.add(NoteKind.UNKNOWN)
        }
    }

    private fun item(n: XmlNode, file: InMedia?, from: Long, to: Long, source: Rational, lane: Int, silent: Boolean, sound: Boolean) {
        val on = n["enabled"] != "0"
        val only = n["srcEnable"]
        val seen = on && only != "audio"
        val heard = on && only != "video" && !silent
        val still = file?.still == true
        val i = InItem(file, from, to, if (still) 0 else source.sane().micros.coerceAtLeast(0), null, gain(n), !heard)
        // un audio nella striscia di base tiene il suo posto, col nero
        if (lane == 0 || !sound && file?.sound != true && !(only == "audio" && lane < 0)) lanes.getOrPut(lane) { ArrayList() } += i.copy(place = place(n, file), hidden = !seen)
        else sounds.getOrPut(lane) { ArrayList() } += i
    }

    private fun file(id: String, asset: XmlNode): InMedia? = media.getOrPut(id) {
        val url = asset.child("media-rep")?.get("src") ?: asset["src"] ?: ""
        val path = InTimeline.path(url)
        val name = InTimeline.fileName(path).ifBlank { asset["name"].orEmpty() }.ifBlank { id }
        val format = resources[asset["format"]]
        InMedia(id, path, name, size(format?.get("width")), size(format?.get("height")), InTimeline.photo(name), asset["hasAudio"] == "1", InTimeline.sound(name) || asset["hasVideo"] != "1" && asset["hasAudio"] == "1")
    }

    private fun title(n: XmlNode, from: Long, to: Long) {
        val text = n.children("text").joinToString("\n") { t -> t.text.trim('\n', ' ', '\t') + t.children("text-style").joinToString("") { it.text } }.trim()
        if (n["enabled"] == "0") return
        if (text.isEmpty()) return notes.add(NoteKind.GENERATORS)
        val (x, y) = pair(n.child("adjust-transform")?.get("position"), 0.0)
        val own = n.children("param").find { it["name"] == "Position" }?.get("value")?.let { pair(it, 0.0) } ?: (0.0 to 0.0)
        // il parametro del titolo è in punti, l'altro in centesimi dell'altezza
        val h = if (height > 0) height.toDouble() else 1080.0
        titles += InTitle(text, from, to, .5 + (x / 100 + own.first / h) / aspect, .5 - (y / 100 + own.second / h))
    }

    private val aspect get() = if (width > 0 && height > 0) width.toDouble() / height else 16.0 / 9

    private fun pair(text: String?, fallback: Double): Pair<Double, Double> {
        val p = text?.trim()?.split(' ', limit = 3).orEmpty()
        return decimal(p.getOrNull(0), fallback, -10_000.0, 10_000.0) to decimal(p.getOrNull(1), fallback, -10_000.0, 10_000.0)
    }

    private fun animated(n: XmlNode?) {
        if (n != null && n.descendants().any { it.name == "keyframe" }) notes.add(NoteKind.ANIMATION)
    }

    private fun place(n: XmlNode, file: InMedia?): InPlace {
        val unit = when (n.child("adjust-conform")?.get("type")) {
            "none" -> InPlace.Unit.PIXELS
            "fill" -> InPlace.Unit.FILL
            else -> InPlace.Unit.FIT
        }
        val move = n.child("adjust-transform")
        val crop = n.child("adjust-crop")
        val blend = n.child("adjust-blend")
        listOf(move, crop, blend).forEach(::animated)
        val (px, py) = pair(move?.get("position"), 0.0)
        val (sx, sy) = pair(move?.get("scale"), 1.0)
        var (ax, ay) = pair(move?.get("anchor"), 0.0)
        // FilmCraft conta il perno dal centro del montaggio e non da quello del file: quello di un pezzo mai toccato è questo
        if (file != null && height > 0 && file.width > 0 && abs(ax - (file.width - width) * 50.0 / height) < .01 && abs(ay - (height - file.height) * 50.0 / height) < .01) {
            ax = 0.0
            ay = 0.0
        }
        if (abs(decimal(move?.get("rotation"), 0.0, -1e6, 1e6)) > .05 || abs(sx - sy) > .01) notes.add(NoteKind.POSITION)
        val rect = crop?.children?.find { it.name == (if (crop["mode"] == "trim") "trim-rect" else "crop-rect") }
        if (crop != null && crop["mode"] != "trim") notes.add(NoteKind.POSITION)
        val cut = if (crop?.get("mode") == "trim") listOf("left", "top", "right", "bottom").map { decimal(rect?.get(it), 0.0, 0.0, 10_000.0) / 100 } else listOf(0.0, 0.0, 0.0, 0.0)
        return InPlace.Other(unit, sx, .5 + (px - ax * sx) / 100 / aspect, .5 - (py - ay * sy) / 100, cut, true, decimal(blend?.get("amount"), 1.0, 0.0, 1.0))
    }

    private fun gain(n: XmlNode): Double {
        val volume = n.child("adjust-volume") ?: return 0.0
        animated(volume)
        if (volume.descendants().any { it.name == "fadeIn" || it.name == "fadeOut" }) notes.add(NoteKind.AUDIO_FADES)
        return decimal(volume["amount"]?.trim()?.removeSuffix("dB"), 0.0, -100.0, 100.0)
    }

    private companion object {
        val CLIPS = setOf("asset-clip", "video", "audio", "clip", "title", "sync-clip", "mc-clip", "ref-clip", "audition")
        val HUNG = CLIPS + "spine" + "gap"
        val KNOWN = setOf("text", "text-style-def", "param", "note", "adjust-conform", "adjust-transform", "adjust-crop", "adjust-blend", "adjust-volume", "adjust-panner", "conform-rate", "audio-channel-source", "audio-role-source", "metadata",
            "keyword", "rating", "caption", "object-tracker", "sync-source", "mc-source")
    }
}
