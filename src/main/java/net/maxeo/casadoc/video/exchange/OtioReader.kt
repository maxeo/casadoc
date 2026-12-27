package net.maxeo.casadoc.video.exchange

import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonException
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.video.exchange.Rational.Companion.sane
import net.maxeo.casadoc.view.UnreadableException

/** OpenTimelineIO in JSON. */
internal class OtioReader(private val root: JsonObject) {
    private val notes = Tally<NoteKind>()
    private val media = HashMap<String, InMedia>()
    private val titles = ArrayList<InTitle>()
    private val transitions = ArrayList<InTransition>()

    fun read(): InTimeline {
        val all = when (root.schema) {
            "Timeline" -> listOf(root)
            "SerializableCollection" -> root.list("children").filter { it.schema == "Timeline" }
            else -> emptyList()
        }
        val t = all.firstOrNull() ?: throw UnreadableException(tr(R.string.common_unreadable_way))
        notes.add(NoteKind.MORE_TIMELINES, all.size - 1)
        val stack = t["tracks"] as? JsonObject ?: throw UnreadableException(tr(R.string.common_file_damaged))
        markers(stack)
        val (video, audio) = stack.list("children").filter { c -> (c.schema == "Track").also { if (!it) notes.add(NoteKind.COMPOUND) } }.partition { it["kind"].text != "Audio" }
        val sounds = audio.map { track(it, false) }
        val (whole, rest) = InTimeline.joined(video.map { track(it, true) }, sounds, silent = sounds.isNotEmpty())
        val own = t.own
        return InTimeline(t["name"].text.orEmpty().trim(), size(own?.get("width")), size(own?.get("height")), whole.filter { it.items.isNotEmpty() }, rest, titles, transitions, notes)
    }

    private fun size(v: JsonValue?) = (v as? JsonNumber)?.raw?.toIntOrNull()?.takeIf { it in 1..65_536 } ?: 0

    private fun track(n: JsonObject, video: Boolean): InTrack {
        val on = n.on
        if (n["source_range"] != null) notes.add(NoteKind.UNKNOWN)
        markers(n)
        val children = n.list("children")
        val items = ArrayList<InItem>()
        var at = Rational.ZERO
        children.forEachIndexed { k, c ->
            if (c.schema == "Transition") {
                val length = (c["in_offset"].time ?: Rational.ZERO) + (c["out_offset"].time ?: Rational.ZERO)
                if (!video) notes.add(NoteKind.AUDIO_FADES)
                else if (children.getOrNull(k - 1)?.schema != "Clip" || children.getOrNull(k + 1)?.schema != "Clip" || length <= Rational.ZERO) notes.add(NoteKind.TRANSITIONS)
                else {
                    if (c["transition_type"].text != "SMPTE_Dissolve") notes.add(NoteKind.TRANSITIONS)
                    transitions += InTransition(at.micros, length.sane().micros)
                }
                return@forEachIndexed
            }
            val reference = reference(c)
            val available = reference?.get("available_range") as? JsonObject
            val range = c["source_range"] as? JsonObject ?: available
            val length = range?.get("duration").time
            if (length == null || length < Rational.ZERO) {
                notes.add(NoteKind.UNKNOWN)
                return@forEachIndexed
            }
            val from = at.micros
            at = (at + length).sane()
            if (c.schema != "Gap") markers(c)
            when (c.schema) {
                "Gap" -> {}
                "Clip" -> {
                    for (e in c.list("effects")) notes.add(if (e.schema == "LinearTimeWarp" || e.schema == "FreezeFrame" || e.schema == "TimeEffect") NoteKind.SPEED else NoteKind.EFFECTS)
                    val file = reference?.let { media(it, c["name"].text.orEmpty()) }
                    if (file == null) notes.add(NoteKind.GENERATORS)
                    if (file != null || video) {
                        // il tempo di un file può cominciare dal suo codice temporale
                        val source = (range?.get("start_time").time ?: Rational.ZERO) - (available?.get("start_time").time ?: Rational.ZERO)
                        val item = InItem(file, from, at.micros, if (file?.still == true) 0 else source.sane().micros.coerceAtLeast(0))
                        items += if (video) item.copy(place = place(c.own), hidden = !c.on) else item.copy(gain = c.own?.get("gain").number(0.0, -100.0, 100.0), muted = !c.on)
                    }
                }
                else -> {
                    notes.add(NoteKind.COMPOUND)
                    if (video) items += InItem(null, from, at.micros, 0)
                }
            }
        }
        return InTrack(items, video && !on, !video && !on)
    }

    private fun reference(clip: JsonObject) = clip["media_reference"] as? JsonObject
        ?: (clip["media_references"] as? JsonObject)?.let { all -> all[clip["active_media_reference_key"].text ?: "DEFAULT_MEDIA"] as? JsonObject }

    private fun media(n: JsonObject, clip: String): InMedia? {
        if (n.schema == "GeneratorReference") return null
        val url = n["target_url"].text ?: n["target_url_base"].text ?: ""
        val path = InTimeline.path(url)
        val name = InTimeline.fileName(path).ifBlank { n["name"].text.orEmpty() }.ifBlank { clip }.ifBlank { return null }
        return media.getOrPut(url.ifEmpty { "?$name" }) { InMedia(url.ifEmpty { "?$name" }, path, name, 0, 0, InTimeline.photo(name), null) }
    }

    private fun markers(n: JsonObject) {
        for (m in n.list("markers")) {
            val own = m.own
            val text = own?.get("title").text
            val range = m["marked_range"] as? JsonObject
            val from = range?.get("start_time").time
            val length = range?.get("duration").time
            if (text == null || from == null || length == null || from < Rational.ZERO || length < Rational.ZERO) notes.add(NoteKind.MARKERS)
            else titles += InTitle(text, from.sane().micros, (from + length).sane().micros, own?.get("x").number(.5, 0.0, 1.0), own?.get("y").number(.5, 0.0, 1.0))
        }
    }

    private fun place(own: JsonObject?): InPlace {
        if (own?.get("scale") == null) return InPlace.Own(Placement())
        val crop = (own["crop"] as? JsonArray)?.items.orEmpty().map { it.number(0.0, 0.0, 1.0) }
        return InPlace.Own(Placement(own["scale"].number(1.0, 0.0, 1000.0), own["x"].number(.5, -100.0, 100.0), own["y"].number(.5, -100.0, 100.0),
            crop.getOrElse(0) { 0.0 }, crop.getOrElse(1) { 0.0 }, crop.getOrElse(2) { 0.0 }, crop.getOrElse(3) { 0.0 }, own["opacity"].number(1.0, 0.0, 1.0)))
    }

    /** `Clip.2` e `Clip.1` si leggono allo stesso modo. */
    private val JsonObject.schema get() = this["OTIO_SCHEMA"].text?.substringBefore('.')
    private val JsonObject.own get() = (this["metadata"] as? JsonObject)?.get("casadoc") as? JsonObject
    private val JsonObject.on get() = (this["enabled"] as? JsonBool)?.value ?: true
    private fun JsonObject.list(name: String) = (this[name] as? JsonArray)?.items.orEmpty().filterIsInstance<JsonObject>()
    private fun JsonValue?.number(fallback: Double, least: Double, most: Double) = decimal((this as? JsonNumber)?.raw, fallback, least, most)

    /** Un `RationalTime`: un numero di fotogrammi e quanti ce ne sono in un secondo. */
    private val JsonValue?.time: Rational? get() {
        val o = this as? JsonObject ?: return null
        val value = Rational.number((o["value"] as? JsonNumber)?.raw) ?: throw UnreadableException(tr(R.string.common_file_damaged))
        val rate = Rational.number((o["rate"] as? JsonNumber)?.raw) ?: throw UnreadableException(tr(R.string.common_file_damaged))
        return value / rates.getOrPut(rate) { FrameRate.exactly(rate) }
    }

    private val rates = HashMap<Rational, Rational>()

    companion object {
        private const val MAX_PARTS = 3_000_000

        fun parse(data: ByteArray): JsonObject {
            // quanti pezzi avrà si conta prima, senza costruirli
            if (data.count { it == ','.code.toByte() || it == '{'.code.toByte() || it == '['.code.toByte() } > MAX_PARTS) throw UnreadableException(tr(R.string.office_too_many_parts))
            return try {
                Json.parse(net.maxeo.casadoc.format.CasadocFormat.utf8(data, "otio")) as? JsonObject
            } catch (e: JsonException) {
                throw UnreadableException(tr(R.string.common_file_damaged), e)
            } catch (e: CasadocException) {
                throw UnreadableException(tr(R.string.common_file_damaged), e)
            } ?: throw UnreadableException(tr(R.string.common_unreadable_way))
        }
    }
}
