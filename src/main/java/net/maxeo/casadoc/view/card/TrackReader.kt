package net.maxeo.casadoc.view.card

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.ooxml.OfficePackage
import net.maxeo.casadoc.view.ooxml.Xml
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** Percorsi e luoghi: GPX, KML, KMZ, GeoJSON e TCX. */
object TrackReader {
    private const val MAX_XML = 200L shl 20
    private const val MAX_JSON = 12L shl 20
    private const val MAX_LISTED = 500

    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource = open(file, name, ZoneId.systemDefault())

    internal fun open(file: File, name: String, home: ZoneId): PageSource = open(file.content(), name, home)

    internal fun open(file: Content, name: String, home: ZoneId): PageSource {
        val out = read(file, name)
        if (out.tracks.isEmpty() && out.places.isEmpty()) throw UnreadableException(tr(R.string.card_no_tracks_or_places))
        val warnings = if (out.cut) listOf(tr(R.string.card_track_cut)) else emptyList()
        return CardPage(Cards.title(name), page(out, name, home), warnings)
    }

    private fun read(file: Content, name: String): TrackFile {
        if (file.size == 0L) throw UnreadableException(tr(R.string.common_file_empty))
        val out = TrackFile()
        when (FileTypes.extensionOf(name)) {
            "geojson" -> TrackJson(out).read(Cards.decode(Cards.bytes(file, MAX_JSON)))
            "kmz" -> OfficePackage.open(file).use { zip ->
                val kml = zip.names.filter { it.endsWith(".kml", true) }.minByOrNull { if (it.equals("doc.kml", true)) 0 else 1 + it.count { c -> c == '/' } } ?: throw UnreadableException(tr(R.string.card_no_track))
                zip.open(kml)!!.use { Xml.read(it, TrackXml(out)) }
            }
            else -> {
                if (file.size > MAX_XML) throw UnreadableException(tr(R.string.common_file_too_large_here))
                file.stream().buffered().use { Xml.read(it, TrackXml(out)) }
            }
        }
        return out
    }

    private fun page(file: TrackFile, name: String, home: ZoneId) = buildString {
        val sums = file.tracks.map(::TrackSums)
        val title = file.name.ifBlank { file.tracks.singleOrNull()?.name.orEmpty() }.ifBlank { Cards.title(name) }
        val lines = file.tracks.zip(sums).filter { !it.first.area }
        val single = lines.singleOrNull()
        val start = file.tracks.firstNotNullOfOrNull { t -> t.pieces.firstOrNull()?.takeIf { it.time(0) != Points.NO_TIME }?.time(0) }
        val numbers = if (single != null) numbers(single.second) else if (lines.isEmpty()) emptyList() else listOf(tr(R.string.card_tracks) to "${lines.size}", tr(R.string.card_total_distance) to TrackDrawing.distance(lines.sumOf { it.second.meters }))
        append(Cards.card(title, start?.let { Cards.moment(local(it, home)) }.orEmpty(),
            TrackDrawing.map(file) + grid(numbers) + (single?.let { TrackDrawing.profile(it.second) }.orEmpty()) + Cards.long(Cards.plain(file.note)) + single?.let { Cards.long(it.first.note) }.orEmpty()))
        if (single == null || file.tracks.size > 1) file.tracks.zip(sums).forEachIndexed { i, (t, s) ->
            append(Cards.card(t.name.ifBlank { tr(if (t.area) R.string.card_zone_number else R.string.card_track_number, "${i + 1}") }, "", (if (t.area) Cards.rows(tr(R.string.card_outline) to TrackDrawing.distance(s.meters)) else grid(numbers(s)) + TrackDrawing.profile(s)) + Cards.long(t.note)))
        }
        val ends = single?.first?.takeIf { it.size > 0 }?.let { t ->
            val last = t.pieces.last()
            listOf(place(tr(R.string.card_start), t.pieces[0], 0), place(tr(R.string.card_finish), last, last.size - 1)) + listOfNotNull(highest(t))
        }.orEmpty()
        if (ends.isNotEmpty() || file.places.isNotEmpty()) append(Cards.heading(tr(R.string.card_points))).append(Cards.card("", "", (ends + file.places).joinToString("", "<ol class=\"places\">", "</ol>", transform = ::item)))
        val total = file.tracks.sumOf { it.size }
        if (total > 0) append(Cards.card("", "", every(file, total, home)))
    }

    private fun numbers(s: TrackSums): List<Pair<String, String?>> = listOf(
        tr(R.string.card_distance) to TrackDrawing.distance(s.meters),
        tr(R.string.card_duration) to Formats.duration(s.seconds).takeIf { s.seconds > 0 },
        tr(R.string.card_average_speed) to "${Cards.number(s.meters / s.seconds * 3.6, 1)} km/h".takeIf { s.seconds > 0 && s.meters > 0 },
        tr(R.string.card_climb) to "${Cards.number(s.up, 0)} m".takeIf { s.heights.size > 1 },
        tr(R.string.card_descent) to "${Cards.number(s.down, 0)} m".takeIf { s.heights.size > 1 },
        tr(R.string.card_elevation) to tr(R.string.card_elevation_range, Cards.number(s.lowest, 0), Cards.number(s.highest, 0)).takeIf { s.heights.size > 1 },
    )

    private fun grid(rows: List<Pair<String, String?>>) = Cards.rows(rows).replace("<dl>", "<dl class=\"grid\">")

    private fun place(name: String, p: Points, i: Int) = Place(name, "", p.latitude(i), p.longitude(i), p.height(i))

    private fun highest(t: Track): Place? {
        val name = tr(R.string.card_highest_point)
        var best: Place? = null
        for (p in t.pieces) for (i in 0 until p.size) if (!p.height(i).isNaN() && p.height(i) > (best?.height ?: -1e9)) best = place(name, p, i)
        return best
    }

    private fun item(p: Place): String {
        val where = coordinates(p.latitude, p.longitude) + if (p.height.isNaN()) "" else " · ${Cards.number(p.height, 0)} m"
        return "<li><b>${Html.text(p.name.ifBlank { tr(R.string.common_unnamed) })}</b>${if (p.note.isBlank()) "" else "<div class=\"note-text\">${Cards.prose(p.note.take(2000))}</div>"}<div>$where</div>${Cards.map(p.latitude, p.longitude)}</li>"
    }

    private fun coordinates(lat: Double, lon: Double) = "${Cards.degrees(lat)}, ${Cards.degrees(lon)}"

    // tutti i punti del tracciato, chiusi finché non si toccano; di quelli lunghissimi uno ogni tanto
    private fun every(file: TrackFile, total: Int, home: ZoneId): String {
        val each = (total + MAX_LISTED - 1) / MAX_LISTED
        val out = StringBuilder("<details><summary>").append(if (each == 1) tr(R.string.card_all_points, "$total") else tr(R.string.card_some_points, "$each", Formats.number(total.toLong()))).append("</summary><ol class=\"places\">")
        var n = 0
        for (t in file.tracks) for (p in t.pieces) for (i in 0 until p.size) if (n++ % each == 0) {
            out.append("<li value=\"$n\">").append(coordinates(p.latitude(i), p.longitude(i)))
            if (!p.height(i).isNaN()) out.append(" · ${Cards.number(p.height(i), 0)} m")
            if (p.time(i) != Points.NO_TIME) out.append(" · ${Formats.time(local(p.time(i), home).toLocalTime())}")
            out.append("<br>").append(Cards.map(p.latitude(i), p.longitude(i))).append("</li>")
        }
        return out.append("</ol></details>").toString()
    }

    private fun local(millis: Long, home: ZoneId) = LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), home)
}
