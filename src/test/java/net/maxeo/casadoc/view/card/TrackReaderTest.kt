package net.maxeo.casadoc.view.card

import net.maxeo.casadoc.view.card.CardFiles.all
import net.maxeo.casadoc.view.card.CardFiles.file
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class TrackReaderTest {
    private val rome = ZoneId.of("Europe/Rome")

    private fun open(name: String, bytes: ByteArray) = TrackReader.open(file(name, bytes), name, rome).use { it.all() }

    private fun open(name: String, text: String) = open(name, text.toByteArray())

    private fun has(html: String, vararg texts: String) {
        for (x in texts) assertTrue(x, x in html)
    }

    private fun hike(points: Int) = buildString {
        append("""<?xml version="1.0"?><gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1"><metadata><name>Giro inventato</name></metadata><wpt lat="44.012" lon="12.018"><ele>310</ele><name>Fontana &lt;fresca&gt;</name><desc>Acqua buona</desc></wpt><trk><name>Anello</name><trkseg>""")
        for (i in 0 until points) {
            val a = i * 1.7 * Math.PI / points
            val lat = 44.0 + 0.015 * Math.sin(a) + 0.002 * Math.sin(a * 7)
            val lon = 12.0 + 0.03 * Math.cos(a) + 0.002 * Math.cos(a * 5)
            append("<trkpt lat=\"$lat\" lon=\"$lon\"><ele>${200 + 120 * Math.sin(a) * Math.sin(a) + 8 * Math.sin(a * 9)}</ele><time>${Instant.ofEpochSecond(1_780_000_000L + i * 10L)}</time></trkpt>")
        }
        append("</trkseg></trk></gpx>")
    }

    @Test fun gpx() {
        val html = open("Escursione.gpx", hike(900))
        has(html, "Giro inventato", "Partenza", "Arrivo", "Profilo", "2 h 29 min", "Velocità media", "Fontana &lt;fresca&gt;", "Acqua buona", "44.012000, 12.018000 · 310 m",
            "href=\"https://www.google.com/maps/search/?api=1&amp;query=44.012000,12.018000\"", "uno ogni 2, di 900", "giovedì 28 maggio 2026, 22:26")
        CardFiles.survives("Escursione.gpx", hike(60).toByteArray()) { f, n -> TrackReader.open(f, n) }
    }

    @Test fun sums() {
        val t = Track("", "")
        val p = Points()
        // un grado di latitudine: 111,2 km; la quota balla di un metro, poi sale di 50 e scende di 20
        for ((i, h) in listOf(100.0, 101.0, 100.0, 150.0, 130.0).withIndex()) p.add(45.0 + i / 4.0, 9.0, h, i * 900_000L)
        t.pieces += p
        val s = TrackSums(t)
        assertEquals(111_195.0, s.meters, 5.0)
        assertEquals(3600L, s.seconds)
        assertEquals(50.0, s.up, 0.01)
        assertEquals(20.0, s.down, 0.01)
    }

    @Test fun proportions() {
        // a 60 gradi un grado di longitudine è lungo metà di uno di latitudine: due gradi per uno fanno un quadrato
        val square = """{"type":"Polygon","coordinates":[[[10,59.5],[12,59.5],[12,60.5],[10,60.5],[10,59.5]]]}"""
        val d = Regex("d=\"(M[^\"]*Z)\"").find(open("quadrato.geojson", square))!!.groupValues[1]
        val n = Regex("[\\d.]+").findAll(d).map { it.value.toDouble() }.toList()
        assertEquals(n[2] - n[0], n[1] - n[5], 0.3)
    }

    private val kml = """<?xml version="1.0"?><kml xmlns="http://www.opengis.net/kml/2.2" xmlns:gx="http://www.google.com/kml/ext/2.2"><Document><name>Luoghi</name>
        <Placemark><name>Casa finta</name><description><![CDATA[<b>Portone</b> verde<br>secondo piano]]></description><Point><coordinates>12.5,44.05,0</coordinates></Point></Placemark>
        <Placemark><name>Passeggiata</name><LineString><coordinates>12.5,44.05,10 12.51,44.055,20
        12.52,44.05,30</coordinates></LineString></Placemark>
        <Placemark><name>Corsa</name><gx:Track><when>2026-05-01T08:00:00Z</when><when>2026-05-01T09:00:00Z</when><gx:coord>12.5 44.05 5</gx:coord><gx:coord>12.6 44.05 5</gx:coord></gx:Track></Placemark>
        <Placemark><name>Parco</name><Polygon><outerBoundaryIs><LinearRing><coordinates>12.5,44.06 12.51,44.06 12.51,44.07 12.5,44.06</coordinates></LinearRing></outerBoundaryIs></Polygon></Placemark>
        </Document></kml>"""

    @Test fun kml() {
        has(open("Luoghi.kml", kml), "Luoghi", "Casa finta", "Portone verde\nsecondo piano", "Passeggiata", "Corsa", "1 h", "8,0 km/h", "Parco", "Contorno", "44.050000, 12.500000")
        val two = "<kml><Placemark><name>Fermate</name><MultiGeometry><Point><coordinates>12,44</coordinates></Point><Point><coordinates>13,45</coordinates></Point></MultiGeometry></Placemark></kml>"
        has(open("due.kml", two), "44.000000, 12.000000", "45.000000, 13.000000")
        val zip = ByteArrayOutputStream().also { out -> ZipOutputStream(out).use { it.putNextEntry(ZipEntry("doc.kml")); it.write(kml.toByteArray()) } }.toByteArray()
        has(open("Luoghi.kmz", zip), "Passeggiata")
        CardFiles.survives("Luoghi.kmz", zip) { f, n -> TrackReader.open(f, n) }
    }

    @Test fun geojson() {
        val text = """{"type":"FeatureCollection","features":[{"type":"Feature","properties":{"name":"Sentiero 3","difficoltà":"media"},"geometry":{"type":"LineString","coordinates":[[179.99,-17],[-179.99,-17.01]]}},
            {"type":"Feature","properties":{"title":"Rifugio"},"geometry":{"type":"Point","coordinates":[179.995,-17.005,900]}}]}"""
        // attraverso i 180 gradi la linea resta corta
        has(open("Sentieri.geojson", text), "Sentiero 3", "difficoltà: media", "2,4 km", "Rifugio", "900 m")
        CardFiles.survives("Sentieri.geojson", text.toByteArray()) { f, n -> TrackReader.open(f, n) }
    }

    @Test fun tcx() {
        fun lap(points: String) = """<TrainingCenterDatabase xmlns="http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2"><Activities><Activity Sport="Running"><Lap><TotalTimeSeconds>1800</TotalTimeSeconds><DistanceMeters>5000</DistanceMeters><Track>$points</Track></Lap><Notes>Tapis roulant</Notes></Activity></Activities></TrainingCenterDatabase>"""
        has(open("Palestra.tcx", lap("")), "5 km", "30 min", "10,0 km/h", "Tapis roulant")
        has(open("Corsa.tcx", lap("""<Trackpoint><Time>2026-05-01T08:00:00Z</Time><Position><LatitudeDegrees>44.0</LatitudeDegrees><LongitudeDegrees>12.0</LongitudeDegrees></Position><AltitudeMeters>3</AltitudeMeters><DistanceMeters>0</DistanceMeters></Trackpoint><Trackpoint><Time>2026-05-01T08:10:00Z</Time><Position><LatitudeDegrees>44.01</LatitudeDegrees><LongitudeDegrees>12.0</LongitudeDegrees></Position></Trackpoint>""")), "1,1 km", "10 min", "44.010000, 12.000000")
    }

    @Test fun broken() {
        CardFiles.unreadable { TrackReader.open(file("vuoto.gpx", "<gpx/>"), "vuoto.gpx") }
        CardFiles.unreadable { TrackReader.open(file("altro.geojson", "[1,2"), "altro.geojson") }
        CardFiles.unreadable { TrackReader.open(file("altro.kmz", "ciao"), "altro.kmz") }
    }
}
