package net.maxeo.casadoc.video

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonException
import net.maxeo.casadoc.format.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Le zone nascoste: dove sono a ogni istante, che cosa ne resta montando, e che cosa succede quando nel file ce n'è una che non si capisce. */
class VideoZonesTest {
    @get:Rule val temp = TemporaryFolder()
    private val s = 1_000_000L
    private val file = File("a.mp4")
    private val other = File("b.mp4")
    private val half = listOf(PairPoint(.1f, .2f))
    private val round = List(32) { i -> (2 * PI * i / 32).let { PairPoint(ZonePoints.tidy(.2f * cos(it).toFloat()), ZonePoints.tidy(.1f * sin(it).toFloat())) } }

    private fun zone(id: String = "z", start: Long = 0, end: Long = 4 * s, vararg keys: ZoneKey = arrayOf(ZoneKey(s, .2f, .4f), ZoneKey(3 * s, .6f, .8f, 2f, 90f)), kind: ZoneKind = ZoneKind.BLUR) =
        HiddenZone(id, start, end, kind, ZoneShape.OVAL, half, keys.toList())

    private fun project(vararg zones: HiddenZone, clip: Clip = Clip("c", file, 0, 4 * s)) = VideoProject("0a", "Mare", listOf(clip.copy(zones = zones.toList())))
    private var made = 0
    private fun id() = "n${made++}"
    private fun near(a: Float, b: Float) = assertEquals(a, b, 1e-4f)

    @Test fun halfwayIsInTheMiddleAndOutsideStaysStill() {
        val z = zone()
        z.at(2 * s).let { near(.4f, it.x); near(.6f, it.y); near(1.5f, it.scale); near(45f, it.turn) }
        z.at(1_500_000).let { near(.3f, it.x); near(.5f, it.y); near(1.25f, it.scale); near(22.5f, it.turn) }
        assertEquals(z.at(s), z.at(0))
        assertEquals(z.at(3 * s), z.at(4 * s))
        assertEquals(z.at(3 * s), z.at(400 * s))
        near(.2f, z.at(s).x)
        near(.6f, z.at(3 * s).x)
    }

    /** Spostata tutta, ogni correzione fa lo stesso passo; guardata in quell'istante è dove la si è messa. */
    @Test fun theWholeZoneMovesTogether() {
        val z = zone().moved(ZoneKey(2 * s, .5f, .5f, 3f, 55f))
        assertEquals(listOf(s, 3 * s), z.keys.map { it.at })
        z.at(2 * s).let { near(.5f, it.x); near(.5f, it.y); near(3f, it.scale); near(55f, it.turn) }
        z.keys[0].let { near(.3f, it.x); near(.3f, it.y); near(2f, it.scale); near(10f, it.turn) }
        z.keys[1].let { near(.7f, it.x); near(.7f, it.y); near(4f, it.scale); near(100f, it.turn) }
        // ridisegnata, la forma è nuova dappertutto
        val drawn = zone().moved(ZoneKey(s, .2f, .4f, points = listOf(PairPoint(.3f, .3f))))
        for (at in listOf(s, 3 * s)) assertEquals(listOf(PairPoint(.3f, .3f)), drawn.at(at).points)
    }

    /** Da 359 a 1 sono due gradi, non trecentocinquantotto. */
    @Test fun turningGoesTheShortWay() {
        fun half(a: Float, b: Float) = zone(keys = arrayOf(ZoneKey(0, .5f, .5f, turn = a), ZoneKey(2 * s, .5f, .5f, turn = b))).at(s).turn
        near(360f, half(359f, 1f))
        near(0f, half(1f, 359f))
        near(-10f, half(10f, 330f))
        near(90f, half(45f, 135f))
    }

    @Test fun freeShapesDontTwist() {
        val turned = List(32) { round[(it + 11) % 32] }.reversed()
        val z = HiddenZone("z", 0, 2 * s, ZoneKind.COVER, ZoneShape.FREE, round, listOf(ZoneKey(0, .5f, .5f))).with(ZoneKey(2 * s, .5f, .5f, points = turned))
        assertEquals(round, z.at(s).points)
        // la stessa forma scritta partendo da un altro punto non pesa di più
        assertNull(z.keys.last().points)
        // e intorno a una mano libera i punti stanno alla stessa distanza
        val (center, points) = checkNotNull(ZonePoints.of(listOf(PairPoint(.2f, .2f), PairPoint(.6f, .2f), PairPoint(.6f, .6f), PairPoint(.2f, .6f)), 1f))
        assertEquals(PairPoint(.4f, .4f), center)
        assertEquals(32, points.size)
        assertTrue(points.all { abs(maxOf(abs(it.x), abs(it.y)) - .2f) < 1e-3 })
        assertNull(ZonePoints.of(listOf(PairPoint(.2f, .2f), PairPoint(.2f, .2f), PairPoint(.2f, .2f)), 1f))
        assertNull(ZonePoints.of(listOf(PairPoint(.2f, .2f), PairPoint(.4f, .4f), PairPoint(.6f, .6f)), 1f))
    }

    /** Il primo e l'ultimo fotogramma del tratto, coi tempi che ballano. */
    @Test fun theEdgesAreCovered() {
        val z = zone(start = s, end = 2 * s)
        for (t in listOf(s - 33_000, s - 1, s, 2 * s - 1, 2 * s, 2 * s + 33_000)) assertEquals("$t", 1, ZoneTimes.on(listOf(z), t, 0, 4 * s).size)
        for (t in listOf(s - 60_000, 2 * s + 60_000)) assertEquals("$t", 0, ZoneTimes.on(listOf(z), t, 0, 4 * s).size)
        // arriva al bordo del pezzo: vale anche per un fotogramma rado che sta a cavallo
        val whole = zone(start = s, end = 3 * s)
        for (t in listOf(500_000L, s, 3 * s, 3 * s + 500_000)) assertEquals("$t", 1, ZoneTimes.on(listOf(whole), t, s, 3 * s).size)
        // non si sa quale dei due fotogrammi è: si coprono tutti i posti
        val places = ZoneTimes.around(listOf(zone()), 2 * s, 2 * s, 2 * s + 40_000, 0, 4 * s)
        assertTrue(places.any { it == zone().at(2 * s) } && places.any { it == zone().at(2 * s + 40_000) })
    }

    @Test fun montageOperationsKeepTheZonesOnTheirFrames() {
        val p = project(zone())
        val split = checkNotNull(Edits.split(p, 2 * s) { id() })
        assertEquals(listOf(listOf(zone()), listOf(zone())), split.clips.map { it.zones })
        // tagliando e riallungando il tratto in più è coperto; accorciando non cambia niente
        val cut = Edits.trim(p, 0, true, 2 * s, 9 * s)
        assertEquals(p.clips[0].zones, cut.clips[0].zones)
        assertEquals(9 * s, Edits.trim(p, 0, true, 9 * s, 9 * s).clips[0].zones[0].end)
        val inner = project(zone(end = 2 * s))
        assertEquals(2 * s, Edits.trim(inner, 0, true, 9 * s, 9 * s).clips[0].zones[0].end)
        // copia e incolla
        val copied = checkNotNull(Edits.copy(p, 0, 3 * s))
        assertTrue(Edits.paste(p, 4 * s, copied) { id() }.clips.all { it.zones == listOf(zone()) })
        // la velocità non tocca i tempi del file
        val slow = project(zone(), clip = Clip("c", file, 0, 4 * s, speed = .5f))
        assertEquals(slow.clips[0].zones, checkNotNull(Edits.split(slow, 4 * s) { id() }).clips[1].zones)
        // cambiando file restano
        assertEquals(listOf(zone()), Edits.relink(p, file, other, 9 * s).clips[0].zones)
        assertTrue(ZoneEdits.on(p, file))
        assertFalse(ZoneEdits.on(p, other))
    }

    /** L'altra ripresa ha le zone sue coi tempi del pezzo; staccata ha quelli del suo file, e tornando li riprende. */
    @Test fun theOtherTakeCarriesItsOwn() {
        val pair = SecondView(other, 300_000, PairLook(), zones = listOf(zone("w")))
        val p = VideoProject("0a", "", listOf(Clip("c", file, 0, 4 * s, second = pair, zones = listOf(zone()))))
        val apart = Edits.separate(p, 0, 9 * s) { id() }
        assertEquals(listOf(zone("w").later(300_000)), apart.clips[1].zones)
        assertEquals(listOf(zone()), apart.clips[0].zones)
        assertTrue(ZoneEdits.any(p))
        assertEquals(listOf("c" to listOf(zone()), "c/2" to listOf(zone("w"))), ZoneEdits.all(p))
        assertEquals(listOf(zone("w")), ZoneEdits.of(p, "c", true))
        val without = ZoneEdits.change(p, "c", true) { emptyList() }
        assertEquals(emptyList<HiddenZone>(), without.clips[0].second?.zones)
        assertEquals(listOf(zone()), without.clips[0].zones)
    }

    /** Girando e specchiando il pezzo la zona segue quello che copre: ogni punto coperto resta coperto. */
    @Test fun posingMovesTheZoneWithThePicture() {
        val shapes = listOf(zone(keys = arrayOf(ZoneKey(0, .3f, .6f, 1.3f, 20f))),
            HiddenZone("f", 0, s, ZoneKind.COVER, ZoneShape.FREE, round, listOf(ZoneKey(0, .7f, .2f, .8f, -35f))))
        val aspect = 16f / 9
        for (z in shapes) for (from in listOf(Pose(), Pose(90, true))) for (turn in listOf(0, 90, 180, 270)) for (mirror in listOf(false, true)) {
            val to = Pose(turn, mirror)
            val moved = ZoneEdits.posed(listOf(z), from, to).single()
            val (before, after) = from.aspect(aspect)!! to to.aspect(aspect)!!
            val expected = z.at(0).outline(before).map { p -> from.source(p.x, p.y).let { (u, v) -> to.place(u, v) } }
            val line = moved.at(0).outline(after).map { PairPoint(it.x * after, it.y) }
            // l'ordine dei punti può girare: si guarda che i bordi siano gli stessi
            for ((x, y) in expected) assertTrue("$from $to", line.minOf { (a, b) -> kotlin.math.hypot(a - x * after, b - y) } < .02f)
        }
        val p = project(zone())
        val back = (1..4).fold(p) { x, _ -> x.posed("c", Pose::turned) }.posed("c", Pose::mirrored).posed("c", Pose::mirrored)
        back.clips[0].zones[0].keys.zip(zone().keys) { a, b -> near(b.x, a.x); near(b.y, a.y) }
    }

    /** Il fermo ha le zone del fotogramma fotografato, ferme per quanto lo si allunga; e chi non c'è lì non c'è. */
    @Test fun aFreezeKeepsTheZonesOfItsFrame() {
        val gone = zone("fuori", 0, s)
        val base = project(zone("a"), gone, clip = Clip("c", file, 0, 4 * s, second = SecondView(other, s, zones = listOf(zone("b")))))
        val still = Freeze.insert(base, 2 * s, File("f.jpg"), File("g.jpg"), 10 * s, { "n" }, shown = 2 * s - 30_000, otherShown = 3 * s - 20_000)!!.clips[1]
        assertTrue(still.still)
        for ((zones, time) in listOf(still.zones to 2 * s - 30_000, still.second!!.zones to 2 * s - 20_000)) {
            val then = zone().at(time)
            for (at in listOf(0L, s, Edits.MAX_STILL)) zones.single().at(at).let {
                assertEquals(then.x, it.x, 1e-4f)
                assertEquals(then.y, it.y, 1e-4f)
                assertEquals(then.scale, it.scale, 1e-4f)
                assertEquals(then.turn, it.turn, 1e-3f)
            }
            assertTrue(ZoneEdits.sound(zones.single()))
            assertTrue(zones.single().start == 0L && zones.single().end == Edits.MAX_STILL)
        }
        assertEquals("a" to "b", still.zones.single().id to still.second!!.zones.single().id)
    }

    @Test fun anyZoneNeedsEncodingAndIsDeclared() {
        assertTrue(ExportPlan.plainCut(project()))
        assertEquals(emptyList<String>(), ProjectNeeds.of(project()))
        val news = listOf(project(zone()), project().copy(overlays = listOf(Overlay("o", file, 0, 0, s, zones = listOf(zone())))),
            VideoProject("0a", "", listOf(Clip("c", file, 0, s, second = SecondView(other, 0, PairLook(), zones = listOf(zone()))))))
        for (p in news) {
            assertFalse(ExportPlan.plainCut(p))
            assertNull(p.asRecorded)
            assertEquals(listOf("montaggio-2"), ProjectNeeds.of(p))
        }
        val wide = SourceInfo(1920, 1080, 0, 8_000_000, false, true)
        for (f in listOf(SaveFormat.MP4, SaveFormat.MKV)) assertFalse(checkNotNull(ExportPlan.of(news[0], { wide }, false, f)).plainCut)
    }

    private fun read(p: VideoProject, change: (String) -> String = { it }) = VideoProjects.read(Json.parse(change(text(p))))

    /** Senza andare a capo, così si cambia un pezzo alla volta. */
    private fun text(p: VideoProject) = Json.write(VideoProjects.write(p)).replace(Regex("\\s+"), "")

    @Test fun writtenOnlyWhenUsedAndReadBack() {
        assertFalse("zones" in Json.write(VideoProjects.write(project())))
        val free = HiddenZone("f", -s, s, ZoneKind.PIXELS, ZoneShape.FREE, round, listOf(ZoneKey(0, .5f, .5f), ZoneKey(s, 1.5f, -.5f, .5f, 359f, round.map { PairPoint(it.x / 2, it.y) })))
        val p = VideoProject("0a", "", listOf(Clip("c", file, 0, 4 * s, zones = listOf(zone(), free), second = SecondView(other, 5, PairLook(), zones = listOf(free)))),
            overlays = listOf(Overlay("o", file, 0, 0, s, zones = listOf(zone(kind = ZoneKind.COVER)))))
        assertEquals(p, read(p))
        val ids = mapOf(file to "file-0", other to "file-1")
        val document = VideoDocument.write(p, ids, emptyList())
        assertEquals(listOf("montaggio-2"), VideoDocument.requires(p))
        assertTrue(VideoDocument.weight(p) > Json.write(document).length / 2)
        // l'ordine delle correzioni si rimette a posto
        val mixed = p.copy(clips = listOf(p.clips[0].copy(zones = listOf(zone().copy(keys = zone().keys.reversed())))), overlays = emptyList())
        assertEquals(zone(), read(mixed).clips[0].zones.single())
    }

    /** Ognuna di queste, saltata in silenzio, farebbe vedere quello che nascondeva: il progetto non si legge. */
    @Test fun whatIsNotUnderstoodStopsTheReading() {
        val bad = mapOf<String, (String) -> String>(
            "tipo di una versione futura" to { it.replace("\"BLUR\"", "\"keep\"") }, "forma" to { it.replace("\"OVAL\"", "\"star\"") }, "senza tipo" to { it.replace("\"kind\":\"BLUR\",", "") },
            "NaN" to { it.replace("\"x\":0.2", "\"x\":\"NaN\"") }, "troppo grande" to { it.replace("\"x\":0.2", "\"x\":1e99") }, "fuori" to { it.replace("\"x\":0.2", "\"x\":7") },
            "scala zero" to { it.replace("\"scale\":2.0", "\"scale\":0") }, "schiacciata" to { it.replace("\"points\":[0.1,0.2]", "\"points\":[0,0.2]") }, "un punto" to { it.replace("\"points\":[0.1,0.2]", "\"points\":[0.1]") },
            "stesso istante" to { it.replace("\"at\":3000000", "\"at\":1000000") }, "rovescia" to { it.replace("\"end\":4000000,\"kind\"", "\"end\":-1,\"kind\"") },
            "senza punti" to { it.replace("\"points\":[0.1,0.2]", "\"points\":[]") }, "libera senza punti" to { it.replace("\"OVAL\"", "\"FREE\"").replace("\"points\":[0.1,0.2]", "\"points\":[]") },
            "non un elenco" to { it.replace("\"zones\":[", "\"zones\":3,\"x\":[") }, "non un oggetto" to { it.replace("\"zones\":[", "\"zones\":[7,") },
        )
        for ((name, change) in bad) {
            assertFalse("$name non cambia niente", change(text(project(zone()))) == text(project(zone())))
            assertTrue(name, runCatching { read(project(zone()), change) }.exceptionOrNull() is JsonException)
        }
        for (p in listOf(project(*Array(9) { zone("z$it") }), project(zone(), zone()), project(zone(keys = emptyArray())))) assertTrue(runCatching { read(p) }.exceptionOrNull() is JsonException)
        assertNotNull(read(project(*Array(8) { zone("z$it") })))
        // vale anche per l'altra ripresa e per un pezzo sopra, anche se sarebbe da scartare
        val over = project().copy(overlays = listOf(Overlay("o", file, 0, 0, s, zones = listOf(zone()))))
        assertTrue(runCatching { read(over) { it.replace("\"BLUR\"", "\"keep\"") } }.exceptionOrNull() is JsonException)
        // e nella cartella dei progetti il file resta com'è, senza comparire
        val folder = temp.newFolder("video")
        val store = VideoProjects(folder)
        store.save(project(zone()))
        val saved = File(folder, "0a.json")
        saved.writeText(saved.readText().replace("\"BLUR\"", "\"keep\""))
        val before = saved.readText()
        assertNull(store.load("0a"))
        assertEquals(emptyList<VideoProject>(), store.list())
        assertEquals(before, saved.readText())
        assertTrue("montaggio-2" in before && (Json.parse(before) as JsonObject)["needs"] != null)
    }
}
