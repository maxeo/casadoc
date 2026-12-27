package net.maxeo.casadoc.video.exchange

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNull
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import kotlin.math.abs

/**
 * OpenTimelineIO: tagli, tracce, passaggi e file. Posizioni, volumi e testi il formato non li ha: stanno in `metadata.casadoc`, dove li ritrova CasaDoc, e i testi
 * anche come segni sul tempo, così negli altri programmi si legge dov'erano.
 */
internal class OtioWriter(private val t: OutTimeline) {
    fun write(): String = Json.write(node("Timeline.1", t.name, JsonObject("version" to JsonNumber(1L), "width" to JsonNumber(t.width.toLong()), "height" to JsonNumber(t.height.toLong())),
        "global_start_time" to JsonNull,
        "tracks" to node("Stack.1", "tracks", null, "source_range" to JsonNull, "effects" to EMPTY, "markers" to JsonArray(t.titles.flatten().sortedBy { it.at }.map(::title)), "enabled" to TRUE,
            "children" to JsonArray(t.video.mapIndexed { i, row -> track("Video", "V${i + 1}", row, !row.hidden, row.items) } + (t.video + t.audio).map { row -> row to row.items.filter { it.sound != OutSound.NONE } }
                .filter { it.second.isNotEmpty() }.mapIndexed { i, (row, items) -> track("Audio", "A${i + 1}", row, !row.muted, items) }))))

    private fun track(kind: String, name: String, row: OutTrack, on: Boolean, items: List<OutItem>): JsonObject {
        val children = ArrayList<JsonValue>()
        var done = 0L
        for (i in items) {
            if (i.at > done) children += node("Gap.1", "", null, "source_range" to range(0, i.at - done), "effects" to EMPTY, "markers" to EMPTY, "enabled" to TRUE)
            if (kind == "Video") i.transition?.let {
                children += node("Transition.1", "Cross Dissolve", null, "transition_type" to JsonText("SMPTE_Dissolve"), "in_offset" to time(it.before), "out_offset" to time(it.after))
            }
            children += clip(i, kind == "Video")
            done = i.end
        }
        return node("Track.1", name, null, "kind" to JsonText(kind), "source_range" to JsonNull, "effects" to EMPTY, "markers" to EMPTY, "enabled" to JsonBool(on), "children" to JsonArray(children))
    }

    private fun clip(i: OutItem, video: Boolean): JsonObject {
        val own = if (video) i.place.takeIf { !it.plain }?.let { p ->
            JsonObject("scale" to number(p.scale), "x" to number(p.x), "y" to number(p.y), "crop" to JsonArray(listOf(p.left, p.top, p.right, p.bottom).map(::number)), "opacity" to number(p.opacity))
        } else i.gain.takeIf { abs(it) > .005f }?.let { JsonObject("gain" to number(it.toDouble())) }
        val m = i.media
        val media = node("ExternalReference.1", m.name, null, "target_url" to JsonText("media/" + MediaNames.encode(m.name)), "available_image_bounds" to JsonNull,
            "available_range" to if (m.still || m.length == null) JsonNull else range(0, m.length))
        return node("Clip.2", m.name, own, "source_range" to range(i.source, i.length), "effects" to EMPTY, "markers" to EMPTY, "enabled" to JsonBool(if (video) !i.hidden else i.sound == OutSound.ON),
            "media_references" to JsonObject("DEFAULT_MEDIA" to media), "active_media_reference_key" to JsonText("DEFAULT_MEDIA"))
    }

    private fun title(i: OutTitle) = node("Marker.2", i.text, JsonObject("title" to JsonText(i.text), "x" to number(i.x), "y" to number(i.y)), "color" to JsonText("WHITE"), "marked_range" to range(i.at, i.end - i.at))

    private fun range(from: Long, length: Long) = JsonObject("OTIO_SCHEMA" to JsonText("TimeRange.1"), "start_time" to time(from), "duration" to time(length))

    private fun time(frames: Long) = JsonObject("OTIO_SCHEMA" to JsonText("RationalTime.1"), "rate" to JsonNumber(rate), "value" to JsonNumber("$frames.0"))

    private val rate = t.rate.double.toString()

    /** I nulli qui si scrivono: per OpenTimelineIO un campo vuoto non è un campo che manca. */
    private fun node(schema: String, name: String, own: JsonObject?, vararg fields: Pair<String, JsonValue>) = JsonObject(
        linkedMapOf<String, JsonValue>("OTIO_SCHEMA" to JsonText(schema), "name" to JsonText(name), "metadata" to if (own == null) JsonObject() else JsonObject("casadoc" to own)).apply { putAll(fields) })

    private fun number(value: Double) = JsonNumber(plain(value))

    private companion object {
        val EMPTY = JsonArray(emptyList())
        val TRUE = JsonBool(true)
    }
}
