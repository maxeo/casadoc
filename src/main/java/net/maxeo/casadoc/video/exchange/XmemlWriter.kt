package net.maxeo.casadoc.video.exchange

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/** Final Cut Pro 7 XML, versione 5: lo aprono DaVinci Resolve e Premiere Pro. */
internal class XmemlWriter(private val t: OutTimeline) {
    private val x = SafeXml.Writer("xmeml")
    private val written = HashSet<Int>()

    /** Un pezzo in una traccia del file: gli altri programmi legano audio e video dicendo in che traccia e in che posto stanno. */
    private class Spot(val item: OutItem, val id: String, val track: Int, val place: Int, val channel: Int)

    private class Row(val items: List<Spot>, val on: Boolean)

    private val video = ArrayList<Row>()
    private val audio = ArrayList<Row>()
    private val linked = HashMap<OutItem, List<Spot>>()

    init {
        var n = 0
        for (row in t.video) video += Row(row.items.mapIndexed { i, item -> Spot(item, "clipitem-${++n}", video.size + 1, i + 1, 0) }, !row.hidden)
        fun sounds(row: OutTrack) {
            val heard = row.items.filter { it.sound != OutSound.NONE }
            // qui ogni traccia audio è di un canale solo: lo stereo ne vuole due
            for (channel in 1..minOf(2, heard.maxOfOrNull { it.media.channels } ?: 0))
                audio += Row(heard.filter { it.media.channels >= channel }.mapIndexed { i, item -> Spot(item, "clipitem-${++n}", audio.size + 1, i + 1, channel) }, !row.muted)
        }
        t.video.forEach(::sounds)
        t.audio.forEach(::sounds)
        for (s in video.flatMap { it.items }) linked[s.item] = listOf(s)
        for (s in audio.flatMap { it.items }) linked[s.item] = linked[s.item].orEmpty() + s
    }

    fun write(): String {
        x.node("xmeml", "version" to 5) {
            x.node("sequence", "id" to "sequence-1") {
                x.text("name", t.name)
                x.text("duration", t.length)
                rate(t.rate)
                timecode(t.rate)
                x.node("media") {
                    x.node("video") {
                        x.node("format") { picture(t.rate, t.width, t.height) }
                        for (row in video) x.node("track") {
                            row.items.forEachIndexed { i, s ->
                                s.item.transition?.let { transition(s.item.at, it) }
                                clip(s, row.items.getOrNull(i + 1)?.item?.transition)
                            }
                            flag("enabled", row.on)
                            flag("locked", false)
                        }
                        for (row in t.titles) x.node("track") {
                            row.forEach(::title)
                            flag("enabled", true)
                            flag("locked", false)
                        }
                    }
                    x.node("audio") {
                        x.text("numOutputChannels", 2)
                        x.node("format") { sound(48_000) }
                        for (row in audio) x.node("track") {
                            row.items.forEach { clip(it, null) }
                            flag("enabled", row.on)
                            flag("locked", false)
                            x.text("outputchannelindex", row.items.first().channel)
                        }
                    }
                }
            }
        }
        return x.toString()
    }

    private fun clip(s: Spot, next: OutTransition?) {
        val i = s.item
        val m = i.media
        val visual = s.channel == 0
        // accanto a un passaggio il bordo si scrive -1, e il pezzo arriva fino in fondo al passaggio
        val before = if (visual) i.transition?.before else null
        val source = if (m.still) before ?: 0 else i.source
        x.node("clipitem", "id" to s.id) {
            x.text("name", m.name)
            flag("enabled", if (visual) !i.hidden else i.sound == OutSound.ON)
            x.text("duration", m.length ?: (source + i.length + (next?.after ?: 0)))
            rate(t.rate)
            x.text("start", if (before != null) -1 else i.at)
            x.text("end", if (next != null) -1 else i.end)
            x.text("in", source - (before ?: 0))
            x.text("out", source + i.length + (next?.after ?: 0))
            if (visual && m.still) flag("stillframe", true)
            file(m)
            if (visual) place(i) else {
                x.node("sourcetrack") {
                    x.text("mediatype", "audio")
                    x.text("trackindex", s.channel)
                }
                if (abs(i.gain) > .005f) effect("Audio Levels", "audiolevels", "audiolevels", "audiolevels", "audio") { parameter("level", "Level", 10.0.pow(i.gain / 20.0), 0, "3.98109") }
            }
            val links = linked.getValue(i)
            if (links.size > 1) for (l in links) x.node("link") {
                x.text("linkclipref", l.id)
                x.text("mediatype", if (l.channel == 0) "video" else "audio")
                x.text("trackindex", l.track)
                x.text("clipindex", l.place)
            }
        }
    }

    private fun file(m: OutMedia) {
        if (!written.add(m.id)) return x.node("file", "id" to "file-${m.id}")
        x.node("file", "id" to "file-${m.id}") {
            x.text("name", m.name)
            // il formato vorrebbe un percorso intero, che qui non c'è: chi lo apre cerca il nome accanto al progetto, o lo chiede
            x.text("pathurl", "media/" + MediaNames.encode(m.name))
            rate(m.rate)
            m.info?.length?.takeIf { it > 0 }?.let { x.text("duration", m.rate.frame(it)) }
            timecode(m.rate)
            x.node("media") {
                if (m.video) x.node("video") { picture(m.rate, m.width, m.height) }
                if (m.channels > 0) x.node("audio") {
                    sound(m.sampleRate)
                    x.text("channelcount", m.channels)
                }
            }
        }
    }

    /** La grandezza qui è quella dei punti del file: 100 non vuol dire adattato al video. */
    private fun place(i: OutItem) {
        val p = i.place
        val fit = minOf(t.width.toDouble() / i.media.width, t.height.toDouble() / i.media.height)
        val scale = p.scale * fit * 100
        if (abs(scale - 100) > .01 || !p.centered) effect("Basic Motion", "basic", "motion", "motion", "video") {
            parameter("scale", "Scale", scale, 0, "1000")
            parameter("rotation", "Rotation", 0.0, -8640, "8640")
            x.node("parameter") {
                x.text("parameterid", "center")
                x.text("name", "Center")
                x.node("value") {
                    x.text("horiz", plain(p.x - .5))
                    x.text("vert", plain(p.y - .5))
                }
            }
        }
        if (p.cropped) effect("Crop", "crop", "motion", "motion", "video") {
            parameter("left", "left", p.left * 100, 0, "100")
            parameter("right", "right", p.right * 100, 0, "100")
            parameter("top", "top", p.top * 100, 0, "100")
            parameter("bottom", "bottom", p.bottom * 100, 0, "100")
        }
        if (p.opacity < .999) effect("Opacity", "opacity", "motion", "motion", "video") { parameter("opacity", "opacity", p.opacity * 100, 0, "100") }
    }

    private fun transition(cut: Long, m: OutTransition) = x.node("transitionitem") {
        rate(t.rate)
        x.text("start", cut - m.before)
        x.text("end", cut + m.after)
        x.text("alignment", if (m.before == 0L) "start" else if (m.after == 0L) "end" else "center")
        x.node("effect") {
            x.text("name", "Cross Dissolve")
            x.text("effectid", "Cross Dissolve")
            x.text("effectcategory", "Dissolve")
            x.text("effecttype", "transition")
            x.text("mediatype", "video")
        }
    }

    private fun title(i: OutTitle) = x.node("generatoritem") {
        x.text("name", i.text.lineSequence().first().take(60))
        flag("enabled", true)
        x.text("duration", i.end - i.at)
        rate(t.rate)
        x.text("start", i.at)
        x.text("end", i.end)
        x.text("in", 0)
        x.text("out", i.end - i.at)
        x.node("effect") {
            x.text("name", "Text")
            x.text("effectid", "Text")
            x.text("effectcategory", "Text")
            x.text("effecttype", "generator")
            x.text("mediatype", "video")
            fun value(id: String, name: String, value: Any) = x.node("parameter") {
                x.text("parameterid", id)
                x.text("name", name)
                x.text("value", value)
            }
            value("str", "Text", i.text)
            value("fontname", "Font", "Arial")
            value("fontsize", "Size", (minOf(t.width, t.height) * .075).roundToInt())
            value("fontstyle", "Style", 2)
            value("fontalign", "Alignment", 2)
            x.node("parameter") {
                x.text("parameterid", "origin")
                x.text("name", "Origin")
                x.node("value") {
                    x.text("horiz", plain(i.x - .5))
                    x.text("vert", plain(i.y - .5))
                }
            }
        }
    }

    private fun effect(name: String, id: String, category: String, type: String, media: String, inside: () -> Unit) = x.node("filter") {
        x.node("effect") {
            x.text("name", name)
            x.text("effectid", id)
            x.text("effectcategory", category)
            x.text("effecttype", type)
            x.text("mediatype", media)
            inside()
        }
    }

    private fun parameter(id: String, name: String, value: Double, least: Int, most: String) = x.node("parameter") {
        x.text("parameterid", id)
        x.text("name", name)
        x.text("valuemin", least)
        x.text("valuemax", most)
        x.text("value", plain(value))
    }

    private fun picture(rate: FrameRate, width: Int, height: Int) = x.node("samplecharacteristics") {
        rate(rate)
        x.text("width", width)
        x.text("height", height)
        flag("anamorphic", false)
        x.text("pixelaspectratio", "square")
        x.text("fielddominance", "none")
    }

    private fun sound(rate: Int) = x.node("samplecharacteristics") {
        x.text("depth", 16)
        x.text("samplerate", rate)
    }

    private fun rate(r: FrameRate) = x.node("rate") {
        x.text("timebase", r.timebase)
        flag("ntsc", r.ntsc)
    }

    private fun timecode(r: FrameRate) = x.node("timecode") {
        rate(r)
        x.text("string", "00:00:00:00")
        x.text("frame", 0)
        x.text("displayformat", "NDF")
    }

    private fun flag(name: String, on: Boolean) = x.text(name, if (on) "TRUE" else "FALSE")
}
