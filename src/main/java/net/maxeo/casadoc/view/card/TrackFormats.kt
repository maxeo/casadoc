package net.maxeo.casadoc.view.card

import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonException
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.time.DateTimeException
import java.time.OffsetDateTime

/** Legge man mano GPX, TCX e KML, che si riconoscono dagli elementi che hanno dentro. */
internal class TrackXml(private val out: TrackFile) : DefaultHandler() {
    private val path = ArrayList<String>()
    private val text = StringBuilder()

    // il punto o il luogo che si sta leggendo
    private var latitude = Double.NaN
    private var longitude = Double.NaN
    private var height = Double.NaN
    private var time = Points.NO_TIME
    private var name = ""
    private var note = ""

    private var track: Track? = null
    private var piece: Points? = null
    private val pieces = ArrayList<Points>()
    private var trackName = ""
    private var trackNote = ""
    private var area = false
    private var meters = 0.0
    private var seconds = 0.0

    // KML: le ore di gx:Track stanno in un elenco a parte
    private val moments = ArrayList<Long>()
    private val coordinates = ArrayList<DoubleArray>()

    override fun startElement(uri: String, localName: String, qName: String, a: Attributes) {
        val tag = localName.ifEmpty { qName.substringAfter(':') }
        path += tag
        text.setLength(0)
        when (tag) {
            "trkpt", "rtept", "wpt" -> {
                point()
                latitude = a.getValue("lat")?.trim()?.toDoubleOrNull() ?: Double.NaN
                longitude = a.getValue("lon")?.trim()?.toDoubleOrNull() ?: Double.NaN
            }
            "Trackpoint", "CoursePoint" -> point()
            "trk", "rte", "Activity", "Course" -> begin()
            "trkseg" -> piece = null
            "Placemark" -> {
                point()
                begin()
            }
            "Track" -> {
                piece = null
                moments.clear()
                coordinates.clear()
            }
        }
    }

    override fun characters(ch: CharArray, start: Int, length: Int) {
        if (text.length < MAX_TEXT) text.append(ch, start, length)
    }

    override fun endElement(uri: String, localName: String, qName: String) {
        val tag = path.removeAt(path.size - 1)
        val parent = path.lastOrNull().orEmpty()
        val value = text.toString().trim()
        when (tag) {
            "ele", "AltitudeMeters" -> height = value.toDoubleOrNull() ?: Double.NaN
            "time", "Time" -> time = millis(value)
            "LatitudeDegrees" -> latitude = value.toDoubleOrNull() ?: Double.NaN
            "LongitudeDegrees" -> longitude = value.toDoubleOrNull() ?: Double.NaN
            "name", "Name" -> when (parent) {
                "wpt", "rtept", "trkpt", "CoursePoint" -> name = value
                "trk", "rte", "Course" -> trackName = value
                "Placemark" -> trackName = value
                "metadata", "gpx", "Document" -> if (out.name.isEmpty()) out.name = value
            }
            "desc", "description", "cmt", "Notes" -> when (parent) {
                "wpt", "rtept", "trkpt", "CoursePoint" -> if (note.isEmpty()) note = value
                "trk", "rte", "Course", "Activity", "Placemark" -> if (trackNote.isEmpty()) trackNote = value
                "metadata", "gpx", "Document" -> if (out.note.isEmpty()) out.note = value
            }
            "TotalTimeSeconds" -> seconds += value.toDoubleOrNull() ?: 0.0
            "DistanceMeters" -> if (parent == "Lap") meters += value.toDoubleOrNull() ?: 0.0
            "trkpt", "rtept", "Trackpoint" -> {
                if (Points.valid(latitude, longitude)) add(latitude, longitude, height, time)
                if (tag == "rtept" && name.isNotEmpty()) place(name, note)
            }
            "wpt", "CoursePoint" -> place(name, note)
            "trk", "rte", "Activity", "Course", "Placemark" -> finish()
            "coordinates" -> kml(value)
            "when" -> moments += millis(value)
            "coord" -> value.split(' ').mapNotNull { it.toDoubleOrNull() }.takeIf { it.size >= 2 && out.room() }?.let { coordinates += it.toDoubleArray() }
            "Track" -> {
                coordinates.forEachIndexed { i, c -> if (Points.valid(c[1], c[0])) add(c[1], c[0], c.getOrElse(2) { Double.NaN }, moments.getOrElse(i) { Points.NO_TIME }, counted = true) }
                coordinates.clear()
                piece = null
            }
        }
        text.setLength(0)
    }

    private fun point() {
        latitude = Double.NaN
        longitude = Double.NaN
        height = Double.NaN
        time = Points.NO_TIME
        name = ""
        note = ""
    }

    private fun begin() {
        pieces.clear()
        piece = null
        trackName = ""
        trackNote = ""
        area = false
        meters = 0.0
        seconds = 0.0
    }

    private fun add(lat: Double, lon: Double, h: Double, t: Long, counted: Boolean = false) {
        if (!counted && !out.room()) return
        (piece ?: Points().also {
            piece = it
            pieces += it
        }).add(lat, lon, h, t)
    }

    private fun place(name: String, note: String) {
        if (Points.valid(latitude, longitude)) out.place(Place(name, Cards.plain(note), latitude, longitude, height))
    }

    private fun finish() {
        if (pieces.isEmpty() && meters == 0.0 && seconds == 0.0) return
        if (out.tracks.size >= MAX_TRACKS) {
            out.cut = true
            return
        }
        out.tracks += Track(trackName, Cards.plain(trackNote), area).also {
            it.pieces += pieces
            it.saidMeters = meters
            it.saidSeconds = seconds
        }
        pieces.clear()
    }

    // «lon,lat,quota lon,lat,quota …»: un punto solo è un luogo, di più una linea o il contorno di una zona
    private fun kml(s: String) {
        val inPoint = path.lastOrNull() == "Point"
        piece = null
        for (part in s.splitToSequence(' ', '\n', '\t', '\r')) {
            if (part.isEmpty()) continue
            val n = part.split(',').map { it.toDoubleOrNull() ?: Double.NaN }
            if (n.size < 2 || !Points.valid(n[1], n[0])) continue
            // in KML la quota 0 vuol dire «sul terreno»
            val h = n.getOrElse(2) { Double.NaN }.let { if (it == 0.0) Double.NaN else it }
            if (inPoint) {
                latitude = n[1]
                longitude = n[0]
                height = h
                place(trackName, trackNote)
            } else add(n[1], n[0], h, Points.NO_TIME)
        }
        if ("Polygon" in path) area = true
        piece = null
    }

    companion object {
        const val MAX_TRACKS = 500

        // le coordinate di un KML stanno tutte in un elemento solo
        const val MAX_TEXT = 16 shl 20

        fun millis(s: String): Long = try {
            OffsetDateTime.parse(if (s.endsWith("Z") || OFFSET.containsMatchIn(s)) s else s + "Z").toInstant().toEpochMilli()
        } catch (e: DateTimeException) {
            Points.NO_TIME
        }

        private val OFFSET = Regex("""[+-]\d\d:\d\d$""")
    }
}

/** GeoJSON: punti, linee e zone, con le loro proprietà. */
internal class TrackJson(private val out: TrackFile) {
    fun read(text: String) {
        val root = try {
            Json.parse(text)
        } catch (e: JsonException) {
            throw UnreadableException(tr(R.string.common_file_damaged), e)
        }
        visit(root as? JsonObject ?: throw UnreadableException(tr(R.string.card_no_tracks)), "", "")
    }

    private fun visit(o: JsonObject, name: String, note: String) {
        val points = o["coordinates"] as? JsonArray
        when (o["type"].text) {
            "FeatureCollection" -> {
                out.name = o["name"].text.orEmpty()
                for (f in objects(o["features"])) visit(f, "", "")
            }
            "Feature" -> {
                val p = o["properties"] as? JsonObject
                val label = NAMES.firstNotNullOfOrNull { plain(p?.get(it)) }.orEmpty()
                val details = p?.fields?.entries.orEmpty().filter { it.key !in NAMES && it.key !in STYLES }.take(12).mapNotNull { (k, v) -> plain(v)?.let { if (k == "description" || k == "desc") it else "$k: $it" } }
                (o["geometry"] as? JsonObject)?.let { visit(it, label, details.joinToString("\n")) }
            }
            "GeometryCollection" -> for (g in objects(o["geometries"])) visit(g, name, note)
            "Point" -> position(points)?.let { place(it, name, note) }
            "MultiPoint" -> points?.items?.forEach { x -> position(x)?.let { place(it, name, note) } }
            "LineString" -> track(name, note, false, listOfNotNull(points))
            "MultiLineString" -> track(name, note, false, arrays(points))
            "Polygon" -> track(name, note, true, arrays(points))
            "MultiPolygon" -> track(name, note, true, arrays(points).flatMap(::arrays))
        }
    }

    private fun objects(v: JsonValue?) = (v as? JsonArray)?.items.orEmpty().filterIsInstance<JsonObject>()

    private fun arrays(v: JsonArray?) = v?.items.orEmpty().filterIsInstance<JsonArray>()

    private fun plain(v: JsonValue?) = ((v as? JsonText)?.value ?: (v as? JsonNumber)?.raw)?.ifBlank { null }

    private fun position(v: JsonValue?): DoubleArray? {
        val n = (v as? JsonArray)?.items?.take(3)?.map { (it as? JsonNumber)?.double ?: Double.NaN } ?: return null
        return if (n.size >= 2 && Points.valid(n[1], n[0])) n.toDoubleArray() else null
    }

    private fun place(p: DoubleArray, name: String, note: String) = out.place(Place(name, note, p[1], p[0], p.getOrElse(2) { Double.NaN }))

    private fun track(name: String, note: String, area: Boolean, lines: List<JsonArray>) {
        if (out.tracks.size >= TrackXml.MAX_TRACKS) {
            out.cut = true
            return
        }
        val track = Track(name, note, area)
        for (line in lines) {
            val points = Points()
            for (x in line.items) position(x)?.let { if (out.room()) points.add(it[1], it[0], it.getOrElse(2) { Double.NaN }) }
            if (points.size > 0) track.pieces += points
        }
        if (track.pieces.isNotEmpty()) out.tracks += track
    }

    private companion object {
        val NAMES = listOf("name", "title", "nome", "Name", "NAME")
        val STYLES = setOf("stroke", "stroke-width", "stroke-opacity", "fill", "fill-opacity", "marker-color", "marker-size", "marker-symbol", "styleUrl", "styleHash", "id")
    }
}
