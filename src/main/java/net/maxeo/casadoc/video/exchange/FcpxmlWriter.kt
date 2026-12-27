package net.maxeo.casadoc.video.exchange

import kotlin.math.abs
import kotlin.math.roundToInt

/** FCPXML 1.9: la prima versione in cui il file di un `asset` sta in `media-rep`, e la capiscono tutte quelle dopo. */
internal class FcpxmlWriter(private val t: OutTimeline) {
    private val x = SafeXml.Writer("fcpxml")
    private val formats = LinkedHashMap<Triple<FrameRate?, Int, Int>, String>()

    /** Foto e testi non hanno un tempo loro: come fa Final Cut, partono da un'ora. */
    private val hour = 3600L * t.rate.timebase

    fun write(): String {
        fun format(m: OutMedia) = formats.getOrPut(Triple(if (m.still) null else m.rate, m.width, m.height)) { "f${formats.size + 1}" }
        val main = formats.getOrPut(Triple(t.rate, t.width, t.height)) { "f1" }
        for (m in t.media) if (m.video) format(m)
        x.node("fcpxml", "version" to "1.9") {
            x.node("resources") {
                for ((f, id) in formats) f.first.let { r ->
                    x.node("format", "id" to id, "name" to if (r == null) "FFVideoFormatRateUndefined" else null, "frameDuration" to r?.let { "${it.den}/${it.num}s" }, "width" to f.second, "height" to f.third)
                }
                for (m in t.media) x.node("asset", "id" to "m${m.id}", "name" to m.name, "start" to "0s", "duration" to if (m.still) "0s" else length(m), "hasVideo" to if (m.video) 1 else null,
                    "format" to if (m.video) format(m) else null, "hasAudio" to if (m.channels > 0) 1 else null, "videoSources" to if (m.video) 1 else null,
                    "audioSources" to if (m.channels > 0) 1 else null, "audioChannels" to m.channels.takeIf { it > 0 }, "audioRate" to m.sampleRate.takeIf { m.channels > 0 }) {
                    x.node("media-rep", "kind" to "original-media", "src" to "./media/" + MediaNames.encode(m.name))
                }
                if (t.video[0].items.any { it.transition != null }) x.node("effect", "id" to "dissolve", "name" to "Cross Dissolve", "uid" to "FxPlug:4731E73A-8DAC-4113-9A30-AE85B1761265")
                if (t.titles.isNotEmpty()) x.node("effect", "id" to "title", "name" to "Basic Title", "uid" to ".../Titles.localized/Bumper:Opener.localized/Basic Title.localized/Basic Title.moti")
            }
            x.node("library") {
                x.node("event", "name" to t.name) {
                    x.node("project", "name" to t.name) {
                        x.node("sequence", "format" to main, "duration" to time(t.length), "tcStart" to "0s", "tcFormat" to "NDF", "audioLayout" to "stereo", "audioRate" to "48k") {
                            x.node("spine") { spine() }
                        }
                    }
                }
            }
        }
        return x.toString()
    }

    private fun length(m: OutMedia): String {
        val known = m.info?.length ?: 0
        // di un file che manca basta che ci stiano i pezzi
        return if (known > 0) m.rate.frame(known).let { "${it * m.rate.den}/${m.rate.num}s" }
        else time((t.video + t.audio).flatMap { it.items }.filter { it.media === m }.maxOfOrNull { it.source + it.length } ?: 1)
    }

    private fun spine() {
        val first = t.video[0]
        // ogni cosa sopra o sotto si aggancia al pezzo della striscia di base che c'è quando comincia
        val hung = HashMap<OutItem, MutableList<() -> Unit>>()
        fun hang(at: Long, write: (Long) -> Unit) {
            val base = first.items.last { it.at <= at }
            hung.getOrPut(base) { ArrayList() } += { write(start(base) + at - base.at) }
        }
        t.video.drop(1).forEachIndexed { i, row -> for (o in row.items) hang(o.at) { clip(o, row, i + 1, it) {} } }
        t.titles.forEachIndexed { i, row -> for (o in row) hang(o.at) { title(o, t.video.size + i, it) } }
        t.audio.forEachIndexed { i, row -> for (o in row.items) hang(o.at) { clip(o, row, -1 - i, it) {} } }
        for (item in first.items) {
            item.transition?.let { m ->
                x.node("transition", "name" to "Cross Dissolve", "offset" to time(item.at - m.before), "duration" to time(m.before + m.after)) { x.node("filter-video", "ref" to "dissolve", "name" to "Cross Dissolve") }
            }
            clip(item, first, null, item.at) { hung[item]?.forEach { it() } }
        }
    }

    private fun start(i: OutItem) = if (i.media.still) hour else i.source

    private fun clip(i: OutItem, row: OutTrack, lane: Int?, offset: Long, hung: () -> Unit) {
        val m = i.media
        val seen = !row.hidden && !i.hidden && m.video
        val heard = !row.muted && i.sound == OutSound.ON
        val sound = m.video && m.channels > 0
        val attributes = arrayOf("ref" to "m${m.id}", "lane" to lane, "offset" to time(offset), "name" to m.name, "start" to time(start(i)), "duration" to time(i.length),
            "enabled" to if (seen || heard) null else 0)
        val inside = {
            if (m.video) place(i.place, m)
            // un audio spento e un pezzo che non si vede tengono il loro volume
            if (i.sound != OutSound.NONE && abs(i.gain) > .005f) x.node("adjust-volume", "amount" to plain(i.gain.toDouble()) + "dB")
            hung()
        }
        if (m.still) x.node("video", *attributes, inside = inside)
        else x.node("asset-clip", *attributes, "srcEnable" to if (!sound || seen == heard) null else if (seen) "video" else "audio", inside = inside)
    }

    /** Le misure sono in centesimi dell'altezza del video, dal centro, e in su sono positive. Senza dire altro l'immagine si adatta al video. */
    private fun place(p: Placement, m: OutMedia) {
        if (p.cropped) x.node("adjust-crop", "mode" to "trim") {
            x.node("trim-rect", "left" to plain(p.left * m.aspect * 100), "top" to plain(p.top * 100), "right" to plain(p.right * m.aspect * 100), "bottom" to plain(p.bottom * 100))
        }
        if (abs(p.scale - 1) > .0001 || !p.centered) x.node("adjust-transform", "position" to position(p.x, p.y), "scale" to plain(p.scale).let { "$it $it" })
        if (p.opacity < .999) x.node("adjust-blend", "amount" to plain(p.opacity))
    }

    private fun position(px: Double, py: Double) = plain((px - .5) * t.aspect * 100) + " " + plain((.5 - py) * 100)

    private fun title(i: OutTitle, lane: Int, offset: Long) {
        val style = "ts${++styles}"
        x.node("title", "ref" to "title", "lane" to lane, "offset" to time(offset), "name" to i.text.lineSequence().first().take(60), "start" to time(hour), "duration" to time(i.end - i.at)) {
            x.node("text") { x.text("text-style", i.text, "ref" to style) }
            x.node("text-style-def", "id" to style) {
                x.node("text-style", "font" to "Helvetica", "fontSize" to (minOf(t.width, t.height) * .075).roundToInt(), "fontFace" to "Bold", "fontColor" to "1 1 1 1", "alignment" to "center")
            }
            x.node("adjust-transform", "position" to position(i.x, i.y))
        }
    }

    private var styles = 0

    private fun time(frames: Long) = if (frames % t.rate.num == 0L) "${frames / t.rate.num * t.rate.den}s" else "${frames * t.rate.den}/${t.rate.num}s"
}
