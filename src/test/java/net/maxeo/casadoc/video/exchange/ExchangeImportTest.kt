package net.maxeo.casadoc.video.exchange

import net.maxeo.casadoc.video.*
import net.maxeo.casadoc.view.UnreadableException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs

/** I progetti scritti da altri: quelli di FilmCraft, quelli scritti a mano come li fanno Premiere e Final Cut, e quelli ostili. */
class ExchangeImportTest {
    @get:Rule val temp = TemporaryFolder()

    private val s = 1_000_000L
    private val known = mapOf(
        "one.mp4" to MediaInfo(MediaKind.VIDEO, 8_008_000, 29.97, width = 640, height = 360, channels = 1),
        "two.mp4" to MediaInfo(MediaKind.VIDEO, 8 * s, 25.0, width = 640, height = 360, channels = 1),
        "pic.png" to MediaInfo(MediaKind.PHOTO, width = 300, height = 200),
        "tone.wav" to MediaInfo(MediaKind.AUDIO, 12 * s, channels = 1),
    )

    private val hd = MediaInfo(MediaKind.VIDEO, 100 * s, 29.97, width = 1920, height = 1080, channels = 2)

    private fun write(text: String, name: String = "p.xml") = File(temp.newFolder(), name).apply { writeText(text) }
    private fun sample(ending: String) = File(temp.newFolder(), "f.$ending").apply { writeBytes(this@ExchangeImportTest.javaClass.getResource("/exchange/filmcraft.$ending")!!.readBytes()) }
    private fun zip(vararg entries: Pair<String, ByteArray>) = temp.newFile().also { f -> ZipOutputStream(f.outputStream()).use { z -> for ((k, v) in entries) { z.putNextEntry(ZipEntry(k)); z.write(v); z.closeEntry() } } }

    private fun build(file: File, info: (File) -> MediaInfo? = { known[it.name] }) = ProjectImport.open(file).let { i -> i.build("x", File(temp.root, "nero.png"), at = { File(temp.root, "m/" + it.name) }, info = info) }
    private fun ImportedProject.kinds() = notes.map { it.kind }.toSet()
    private fun near(a: Long, b: Long) = assertTrue("$a, $b", abs(a - b) <= 33_400)

    @Test fun iProgettiDiFilmCraft() {
        for (ending in ProjectImport.EXTENSIONS) {
            val file = sample(ending)
            val i = ProjectImport.open(file)
            assertEquals(ending, "Montaggio", i.name)
            assertEquals(setOf("one.mp4", "two.mp4", "pic.png", "tone.wav"), i.files.map { it.name }.toSet() - "Ciao & _mondo_" - "Graphic")
            assertTrue(i.files.none { it.inside })
            val p = build(file).project
            assertEquals(ending, listOf("one.mp4", "two.mp4"), p.clips.map { it.file.name })
            near(500_500, p.clips[0].start)
            near(3_003_000, p.clips[0].length)
            near(s, p.clips[1].start)
            near(5_505_500, p.length)
            near(667_333, p.clips[1].transition!!.length)
            assertEquals(TransitionKind.DISSOLVE, p.clips[1].transition!!.kind)
            val o = p.overlays.first { it.file.name == "pic.png" }
            near(1_001_000, o.at)
            near(2_002_000, o.length)
            assertTrue(o.still)
            val m = p.sounds.single()
            assertEquals("tone.wav", m.file.name)
            near(333_667, m.at)
            near(4_004_000, m.length)
            if (ending == "otio") continue
            // posizioni e volumi in OpenTimelineIO non ci sono
            assertEquals(ending, -6f, p.clips[0].sound.gain, .01f)
            assertEquals(ending, .75f, o.look.x, .01f)
            assertEquals(ending, 200 / 720f, o.look.y, .01f)
            assertEquals(ending, .8f, o.look.opacity, .001f)
        }
    }

    private fun xmeml(video: String, audio: String = "", extra: String = "") = """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE xmeml>
<xmeml version="4"><project><name>P</name><children><bin><name>b</name><children><clip id="m"><file id="f1"><name>one.mp4</name><pathurl>file://localhost/Volumes/Disco/Girato%20nuovo/one.mp4</pathurl>
<media><video><samplecharacteristics><width>1920</width><height>1080</height></samplecharacteristics></video><audio><channelcount>2</channelcount></audio></media></file></clip></children></bin>
<sequence id="s"><name>Scena 1</name><rate><timebase>30</timebase><ntsc>TRUE</ntsc></rate><media><video><format><samplecharacteristics><width>1920</width><height>1080</height></samplecharacteristics></format>$video</video><audio>$audio</audio></media></sequence>$extra</children></project></xmeml>"""

    private fun item(start: Int, end: Int, from: Int, to: Int, more: String = "") = "<clipitem><name>one</name><rate><timebase>30</timebase><ntsc>TRUE</ntsc></rate><start>$start</start><end>$end</end><in>$from</in><out>$to</out><file id=\"f1\"/>$more</clipitem>"

    @Test fun iBordiAccantoAiPassaggiSonoMenoUno() {
        val t = "<transitionitem><start>90</start><end>110</end><alignment>center</alignment><effect><name>Cross Dissolve</name><effectid>Cross Dissolve</effectid></effect></transitionitem>"
        val r = build(write(xmeml("<track>${item(0, -1, 0, 110)}$t${item(-1, 200, 300, 410)}</track>"))) { hd }
        val p = r.project
        assertEquals(2, p.clips.size)
        val f = FrameRate(30_000, 1001)
        assertEquals(f.micros(100), p.clips[0].length)
        assertEquals(f.micros(310), p.clips[1].start)
        assertEquals(f.micros(200), p.length)
        assertEquals(f.micros(20), p.clips[1].transition!!.length)
        assertEquals(emptySet<NoteKind>(), r.kinds())
        assertEquals("one.mp4", p.clips[0].file.name)
    }

    @Test fun iVuotiDiventanoNeriEIPezziSopraRestanoAlLoroPosto() {
        val r = build(write(xmeml("<track>${item(30, 60, 0, 30)}</track><track>${item(100, 200, 0, 100)}</track>")))
        val p = r.project
        val black = File(temp.root, "nero.png")
        assertEquals(listOf(black, "one.mp4", black), p.clips.map { if (it.file == black) black else it.file.name })
        assertTrue(p.clips[0].still)
        val f = FrameRate(30_000, 1001)
        assertEquals(f.micros(30), p.clips[0].length)
        assertEquals(f.micros(200), p.length)
        assertEquals(f.micros(100), p.overlays.single().at)
        // il nero ha la forma del montaggio
        val png = java.io.DataInputStream(black.inputStream().buffered())
        assertEquals(0x89504E470D0A1A0AuL.toLong(), png.readLong())
        val chunks = generateSequence { ByteArray(png.readInt()).let { body -> val type = ByteArray(4).also(png::readFully); png.readFully(body); png.readInt(); String(type) to body } }.take(3).toMap()
        assertEquals(listOf("IHDR", "IDAT", "IEND"), chunks.keys.toList())
        assertEquals(1920 to 1080, java.nio.ByteBuffer.wrap(chunks.getValue("IHDR")).let { it.getInt() to it.getInt() })
        val rows = java.util.zip.InflaterInputStream(chunks.getValue("IDAT").inputStream()).readBytes()
        assertEquals(1080 * 241, rows.size)
        assertTrue(rows.all { it == 0.toByte() })
    }

    @Test fun quelloCheNonSiCapisceSiDice() {
        val video = "<track>${item(0, 50, 0, 50, "<filter><effect><effectid>Gaussian Blur</effectid></effect></filter><marker/><filter><effect><effectid>timeremap</effectid><parameter><parameterid>speed</parameterid><value>50</value></parameter></effect></filter>")}" +
            "<clipitem><start>50</start><end>90</end><in>0</in><out>40</out><sequence id=\"n\"/></clipitem><generatoritem><start>90</start><end>100</end><effect><effectid>Slug</effectid></effect></generatoritem></track>"
        val r = build(write(xmeml(video, extra = "<sequence id=\"z\"/>"))) { hd }
        assertEquals(setOf(NoteKind.EFFECTS, NoteKind.MARKERS, NoteKind.SPEED, NoteKind.COMPOUND, NoteKind.GENERATORS, NoteKind.MORE_TIMELINES), r.kinds())
        near(3_003_000, r.project.length)
    }

    private fun fcpxml(spine: String, start: String = "0s") = """<?xml version="1.0"?><!DOCTYPE fcpxml><fcpxml version="1.8"><resources><format id="r1" frameDuration="1001/30000s" width="1920" height="1080"/>
<asset id="r2" name="one" src="file:///Volumes/Disco/one.mp4" start="3600s" duration="8s" hasVideo="1" hasAudio="1" format="r1"/><asset id="r3" name="tone" src="file:///Volumes/Disco/tone.wav" start="0s" duration="12s" hasAudio="1"/></resources>
<library><event><project name="F"><sequence format="r1" tcStart="$start"><spine>$spine</spine></sequence></project></event></library></fcpxml>"""

    @Test fun iTempiDiFinalCut() {
        // il file ha il suo codice temporale, il montaggio pure, e l'audio è agganciato ai tempi del pezzo
        val r = build(write(fcpxml("""<gap offset="3600s" duration="1s"/><asset-clip ref="r2" offset="3601s" start="3602s" duration="3s"><asset-clip ref="r3" lane="-1" offset="3603s" start="2s" duration="1s"/>
            <title lane="1" offset="7205/2s" duration="1s"><text><text-style ref="t">Ciao </text-style><text-style ref="u">mondo</text-style></text></title></asset-clip>
            <clip offset="3604s" start="0s" duration="1s"><video ref="r2" offset="0s" start="3605s" duration="1s"/></clip>""", "3600s"), "p.fcpxml"))
        val p = r.project
        assertEquals(listOf(1 * s, 3 * s, 1 * s), p.clips.map { it.length })
        assertEquals(listOf(2 * s, 5 * s), p.clips.drop(1).map { it.start })
        assertTrue(p.clips[2].sound.muted)
        assertEquals(Triple(2 * s, 2 * s, 3 * s), p.sounds.single().let { Triple(it.at, it.start, it.end) })
        assertEquals(1_500_000L to "Ciao mondo", p.titles.single().let { it.start to it.text })
        assertEquals(emptySet<NoteKind>(), r.kinds())
    }

    @Test fun unZipConIlProgettoInUnaCartella() {
        val text = xmeml("<track>${item(0, 50, 0, 50)}</track>")
        val f = zip("__MACOSX/a.xml" to "<xmeml/>".toByteArray(), "altro.xml" to "<nota/>".toByteArray(), "lavoro/p.xml" to text.toByteArray(), "lavoro/Girato nuovo/ONE.mp4" to "video".toByteArray(), "one.mp4" to "un altro".toByteArray())
        val i = ProjectImport.open(f)
        assertTrue(i.files.single().inside)
        // fra due con lo stesso nome vale quello con la stessa cartella
        assertEquals("video", java.io.ByteArrayOutputStream().also { i.extract(i.files.single(), it) }.toString())
    }

    @Test fun iPercorsiNonEsconoDalloZip() {
        fun otio(url: String) = """{"OTIO_SCHEMA":"Timeline.1","name":"t","tracks":{"OTIO_SCHEMA":"Stack.1","children":[{"OTIO_SCHEMA":"Track.1","kind":"Video","children":[
            {"OTIO_SCHEMA":"Clip.1","name":"c","source_range":{"start_time":{"value":0,"rate":24},"duration":{"value":24,"rate":24}},"media_reference":{"OTIO_SCHEMA":"ExternalReference.1","target_url":"$url"}}]}]}}"""
        for (url in listOf("../../segreto.txt", "/etc/passwd", "file:///data/data/x/segreto.txt", "..%2F..%2Fsegreto.txt", "C:\\\\Windows\\\\win.ini", "media/../../segreto.txt")) {
            val i = ProjectImport.open(zip("p.otio" to otio(url).toByteArray()))
            assertFalse(url, i.files.single().inside)
            assertFalse(url, '/' in i.files.single().name || '\\' in i.files.single().name || i.files.single().name.startsWith("."))
        }
        assertTrue(ProjectImport.open(zip("a/p.otio" to otio("../media/x.mp4").toByteArray(), "media/x.mp4" to ByteArray(3))).files.single().inside)
        // e i nomi dello ZIP che escono non si vedono
        val out = runCatching { ProjectImport.open(zip("p.otio" to otio("../x.mp4").toByteArray(), "../x.mp4" to ByteArray(3))).files.single().inside }
        assertTrue(out.exceptionOrNull() is UnreadableException || out.getOrNull() == false)
    }

    private fun refused(file: File, what: String) {
        try {
            build(file)
        } catch (e: UnreadableException) {
            assertFalse(what, e.message.isNullOrBlank())
            return
        }
        fail(what)
    }

    @Test(timeout = 60_000) fun iFileOstiliSiRifiutano() {
        val ok = xmeml("<track>${item(0, 50, 0, 50)}</track>")
        build(write(ok))
        val bare = "<!DOCTYPE xmeml>"
        refused(write(""), "vuoto")
        refused(write("ciao"), "testo")
        refused(write("<html/>"), "un altro XML")
        refused(write(ok.dropLast(30)), "tagliato")
        refused(write(ok.replace(bare, "<!DOCTYPE xmeml [<!ENTITY a \"b\">]>")), "entità")
        refused(write(ok.replace(bare, "<!DOCTYPE xmeml [<!ENTITY a \"aaaa\"><!ENTITY b \"&a;&a;&a;\">]>").replace("Scena 1", "&b;")), "entità che si moltiplicano")
        refused(write(ok.replace(bare, "<!DOCTYPE xmeml SYSTEM \"file:///etc/passwd\">")), "DTD esterno")
        refused(write(ok.replace(bare, "<!-- x --><!DOCTYPE xmeml PUBLIC \"a\" \"http://127.0.0.1/a.dtd\">")), "DTD esterno")
        refused(write(ok.replace(bare, "$bare$bare")), "due DOCTYPE")
        refused(write(ok.replace(bare, "$bare<!-- x --><!DOCTYPE xmeml [<!ENTITY a \"b\">]>").replace("Scena 1", "&a;")), "entità nel secondo DOCTYPE")
        refused(write(ok.replace("Scena 1", "&x;")), "entità mai detta")
        refused(write("<xmeml>" + "<a>".repeat(200_000)), "profondo")
        refused(write("<xmeml>" + "<a/>".repeat(500_000) + "</xmeml>"), "tanti elementi")
        refused(write("<xmeml " + (1..500).joinToString(" ") { "a$it=\"\"" } + "/>"), "tanti attributi")
        refused(write(xmeml("<track>${item(0, 10, 0, 10).repeat(4000)}</track>")), "tanti pezzi")
        refused(write(xmeml("<track>${item(0, 2_000_000_000, 0, 10)}</track>")), "anni di video")
        refused(write(xmeml("<track>${item(0, 4_000_000, 0, 10)}</track>")), "più di un giorno")
        refused(write(xmeml("<track></track>")), "niente dentro")
        refused(File(temp.root, "grande.xml").apply { outputStream().use { o -> o.write("<xmeml>".toByteArray()); repeat(26) { o.write(ByteArray(1 shl 20) { ' '.code.toByte() }) } } }, "troppo grande")
        for (bad in listOf("1/0s", "1/-0s", "99999999999999999999999999999s", "1e99s", "NaNs", "1/2/3s", "-5s")) refused(write(fcpxml("<asset-clip ref=\"r2\" offset=\"0s\" duration=\"$bad\"/>")), bad)
        // frazioni che crescono a ogni somma
        val primes = generateSequence(1_000_003L) { it + 2 }.filter { n -> (3..1100L step 2).none { n % it == 0L } }.take(200)
        refused(write(fcpxml(primes.joinToString("") { "<asset-clip ref=\"r2\" duration=\"1/${it}s\"/>" })), "frazioni senza fine")
        for (bad in listOf("{", "{}", "[]", "{\"OTIO_SCHEMA\":\"Timeline.1\"}", "[".repeat(100_000), "{\"a\":" + "[".repeat(5000), "{\"a\":[" + "0,".repeat(3_100_000) + "0]}")) refused(write(bad, "p.otio"), bad.take(40))
        refused(write("""{"OTIO_SCHEMA":"Timeline.1","tracks":{"children":[{"OTIO_SCHEMA":"Track.1","kind":"Video","children":[{"OTIO_SCHEMA":"Clip.1","source_range":{"duration":{"value":1e999,"rate":24}}}]}]}}"""), "infinito")
        refused(write("""{"OTIO_SCHEMA":"Timeline.1","tracks":{"children":[{"OTIO_SCHEMA":"Track.1","kind":"Video","children":[{"OTIO_SCHEMA":"Clip.1","source_range":{"duration":{"value":5,"rate":0}}}]}]}}"""), "zero al secondo")
    }

    @Test(timeout = 60_000) fun gliZipOstiliSiRifiutano() {
        val ok = xmeml("<track>${item(0, 50, 0, 50)}</track>").toByteArray()
        refused(zip("a.txt" to ByteArray(3)), "niente progetto")
        refused(zip("p.xml" to ("<xmeml>" + " ".repeat(40 shl 20)).toByteArray()), "un XML che si gonfia")
        refused(zip("p.xml" to ok, "one.mp4" to ByteArray(20 shl 20)), "un video che si gonfia")
        refused(File(temp.root, "x.zip").apply { writeBytes(byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4) + ByteArray(100)) }, "non è uno ZIP")
        val good = zip("p.xml" to ok, "one.mp4" to kotlin.random.Random(1).nextBytes(100_000))
        refused(File(temp.root, "corto.zip").apply { writeBytes(good.readBytes().copyOf(50_000)) }, "tagliato")
        // rovinato in un punto qualunque: o si legge o si dice
        val bytes = good.readBytes()
        val random = kotlin.random.Random(3)
        repeat(300) {
            val f = File(temp.root, "rotto.zip").apply { writeBytes(bytes.copyOf().also { b -> repeat(3) { b[if (random.nextBoolean()) random.nextInt(b.size) else b.size - 1 - random.nextInt(200)] = random.nextInt().toByte() } }) }
            try {
                val i = ProjectImport.open(f)
                for (m in i.files) if (m.inside) i.extract(m, java.io.OutputStream.nullOutputStream())
            } catch (_: UnreadableException) {
            }
        }
    }

    @Test(timeout = 120_000) fun iFileRovinatiNonFannoCadere() {
        val random = kotlin.random.Random(5)
        for (ending in ProjectImport.EXTENSIONS) {
            val text = sample(ending).readText()
            repeat(400) {
                val b = StringBuilder(text)
                repeat(1 + random.nextInt(4)) {
                    val at = random.nextInt(b.length - 20)
                    when (random.nextInt(4)) {
                        0 -> b.delete(at, at + random.nextInt(20))
                        1 -> b.setCharAt(at, "0123456789-/.<>\"{}[],e"[random.nextInt(22)])
                        2 -> b.insert(at, b.substring(at, at + 20))
                        // un numero qualunque diventa assurdo
                        else -> Regex("\\d+").find(b, at)?.let { n -> b.replace(n.range.first, n.range.last + 1, listOf("-1", "0", "999999999999999999", "1e30", "0.0000001")[random.nextInt(5)]) }
                    }
                }
                try {
                    val p = build(write(b.toString())).project
                    assertTrue(p.clips.all { it.length > 0 } && p.length <= InBuilder.LONGEST + s)
                } catch (_: UnreadableException) {
                }
            }
        }
    }

    @Test fun leCodifiche() {
        val text = xmeml("<track>${item(0, 50, 0, 50)}</track>").replace("Scena 1", "Perché")
        fun name(b: ByteArray) = ProjectImport.open(File(temp.root, "c.xml").apply { writeBytes(b) }).name
        assertEquals("Perché", name(text.toByteArray()))
        assertEquals("Perché", name(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.toByteArray()))
        assertEquals("Perché", name(text.replace("UTF-8", "ISO-8859-1").toByteArray(Charsets.ISO_8859_1)))
        assertEquals("Perché", name(text.replace("UTF-8", "UTF-16").toByteArray(Charsets.UTF_16)))
    }
}
