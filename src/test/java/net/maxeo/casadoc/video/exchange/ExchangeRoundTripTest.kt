package net.maxeo.casadoc.video.exchange

import net.maxeo.casadoc.video.*
import net.maxeo.casadoc.view.ooxml.Xml
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import kotlin.math.abs
import kotlin.random.Random

/** Un montaggio esce in un formato e rientra: dev'essere lo stesso, entro un fotogramma. */
class ExchangeRoundTripTest {
    @get:Rule val temp = TemporaryFolder()

    private val s = 1_000_000L
    private val infos = HashMap<String, MediaInfo>()
    private var n = 0
    private val id = { "n${n++}" }

    private fun file(name: String, info: MediaInfo) = File(temp.root, name).also {
        if (!it.exists()) it.writeBytes(Random(name.hashCode()).nextBytes(5000))
        infos[name] = info.copy(bytes = it.length())
    }

    private fun video(name: String, fps: Double = 30.0, length: Long = 100 * s, w: Int = 1920, h: Int = 1080, rotation: Int = 0, channels: Int = 2, variable: Boolean = false) =
        file(name, MediaInfo(MediaKind.VIDEO, length, fps, variable, w, h, rotation, channels))

    private fun photo(name: String, w: Int = 1600, h: Int = 1200) = file(name, MediaInfo(MediaKind.PHOTO, width = w, height = h))
    private fun audio(name: String, channels: Int = 2) = file(name, MediaInfo(MediaKind.AUDIO, 300 * s, channels = channels))

    private fun export(p: VideoProject, format: ExchangeFormat) = ProjectExport.prepare(p, format) { infos[it.name] }

    private fun zip(e: ProjectExport) = temp.newFile().also { f -> f.outputStream().use { e.writeTo(it) } }

    private fun back(zip: File): ImportedProject {
        val folder = temp.newFolder()
        val i = ProjectImport.open(zip)
        return i.build("Tornato", File(folder, "nero.png"), at = { f ->
            assertTrue(f.name, f.inside)
            File(folder, f.name).also { to -> to.outputStream().use { i.extract(f, it) } }
        }) { f -> infos[f.name] }
    }

    private fun round(p: VideoProject, format: ExchangeFormat) = back(zip(export(p, format)))

    private fun near(what: String, a: Long, b: Long, frame: Long) = assertTrue("$what: $a, $b", abs(a - b) <= frame + 2)
    private fun near(what: String, a: Double, b: Double, by: Double = .004) = assertTrue("$what: $a, $b", abs(a - b) <= by)

    private fun same(p: VideoProject, q: VideoProject, rate: FrameRate, what: String) {
        val frame = rate.micros(1)
        fun File.base() = name
        assertEquals(what, p.clips.map { it.file.base() }, q.clips.map { it.file.base() })
        val aspect = OutTimeline.of(p, { infos[it.name] }, Tally()).aspect
        fun aspect(f: File) = infos.getValue(f.name).shown.let { (w, h) -> w.toDouble() / h }
        p.clips.zip(q.clips).forEachIndexed { i, (a, b) ->
            near("$what pezzo $i", p.starts[i], q.starts[i], frame)
            near("$what lungo $i", a.length, b.length, frame)
            if (!a.still) near("$what da $i", a.start, b.start, frame)
            assertEquals(a.still, b.still)
            assertEquals("$what passaggio $i", a.transition != null, b.transition != null)
            a.transition?.let { near("$what passaggio $i", it.length, b.transition!!.length, frame) }
            if (!a.still) {
                near("$what volume $i", a.sound.gain.toDouble(), b.sound.gain.toDouble(), .01)
                assertEquals("$what muto $i", a.sound.muted, b.sound.muted)
            }
            assertEquals("$what inquadratura $i", a.framing == null, b.framing == null)
            a.framing?.let { f -> same("$what inquadratura $i", Placement.of(f.initial, aspect(a.file), aspect), Placement.of(b.framing!!.initial, aspect(a.file), aspect)) }
        }
        near(what, p.length, q.length, frame)
        assertEquals(what, p.overlays.map { it.file.base() to it.track }, q.overlays.map { it.file.base() to it.track })
        p.overlays.zip(q.overlays).forEach { (a, b) ->
            near("$what sopra", a.at, b.at, frame)
            near("$what sopra", a.length, b.length, frame)
            if (!a.still) near("$what sopra", a.start, b.start, frame)
            if (!a.still && infos.getValue(a.file.name).audio) {
                near("$what sopra", a.sound.gain.toDouble(), b.sound.gain.toDouble(), .01)
                assertEquals("$what sopra muto", a.sound.muted, b.sound.muted)
            }
            same("$what sopra ${a.id}", Placement.of(a.look, 1, aspect(a.file), aspect), Placement.of(b.look, 1, aspect(a.file), aspect))
            val under = p.clips[Edits.clipAt(p, a.at)].file
            if (a.look.layout == PairLayout.HALVES || a.look.swapped) same("$what sotto ${a.id}", Placement.of(a.look, 0, aspect(under), aspect), Placement.of(b.look, 0, aspect(under), aspect))
        }
        assertEquals(what, p.sounds.map { it.file.base() to it.track }, q.sounds.map { it.file.base() to it.track })
        p.sounds.zip(q.sounds).forEach { (a, b) ->
            near("$what audio", a.at, b.at, frame)
            near("$what audio", a.start, b.start, frame)
            near("$what audio", a.length, b.length, frame)
            near("$what audio", a.gain.toDouble(), b.gain.toDouble(), .01)
        }
        assertEquals(what, p.titles.map { it.text }, q.titles.map { it.text })
        p.titles.zip(q.titles).forEach { (a, b) ->
            near("$what testo", a.start, b.start, frame)
            near("$what testo", a.end, b.end, frame)
            near("$what testo", a.x.toDouble(), b.x.toDouble())
            near("$what testo", a.y.toDouble(), b.y.toDouble())
        }
        assertEquals(what, p.hiddenFirst, q.hiddenFirst)
        assertEquals(what, p.hiddenSecond, q.hiddenSecond)
        assertEquals(what, p.hiddenTracks, q.hiddenTracks)
    }

    private fun same(what: String, a: Placement?, b: Placement?) {
        if (a == null || b == null) return assertEquals(what, a, b)
        near("$what scala", a.scale / b.scale, 1.0, .01)
        near("$what x", a.x, b.x, .01)
        near("$what y", a.y, b.y, .01)
        near("$what ritaglio", a.left, b.left, .01)
        near("$what ritaglio", a.top, b.top, .01)
        near("$what ritaglio", a.right, b.right, .01)
        near("$what ritaglio", a.bottom, b.bottom, .01)
        near("$what opacità", a.opacity, b.opacity)
    }

    /** Un po' di tutto quello che passa. */
    private fun rich(fps: Double): VideoProject {
        val a = video("mare.mp4", fps)
        val b = video("Casa & giardino è.mp4", 25.0, channels = 1)
        val c = video("in piedi.mp4", 60.0, w = 1920, h = 1080, rotation = 90)
        val quiet = video("senza audio.mp4", fps, channels = 0)
        val photo = photo("foto.jpg")
        val music = audio("musica.m4a")
        val voice = audio("voce.m4a", 1)
        return VideoProject("p", "Vacanze <2026> & \"altro\"", listOf(
            Clip("1", a, 3_333_333, 9_123_456, sound = ClipSound(-6f)),
            Clip("2", b, 10 * s, 14_700_001, transition = Transition(TransitionKind.DISSOLVE, s)),
            Clip("3", photo, 0, 3 * s, still = true, transition = Transition(TransitionKind.DISSOLVE, 800_000)),
            Clip("4", c, 5 * s, 11 * s, sound = ClipSound(4.5f, muted = true)),
            Clip("5", a, 40 * s, 47_654_321, framing = FramingTrack(Framing(.4f, .55f, 1.6f), emptyList())),
            Clip("6", quiet, s, 6 * s),
        ), listOf(Title("t1", "Ciao\nmondo & <tutti> 🎬", 500_000, 3 * s, .5f, .85f), Title("t2", "Insieme", 2 * s, 4 * s, .3f, .2f)), listOf(
            Sound("s1", music, s, 20 * s, 32 * s, -12f, duck = false), Sound("s2", voice, 5 * s, 0, 4_500_000, 3f, duck = false, track = 2),
        ), overlays = listOf(
            Overlay("o1", c, 1_234_567, 7 * s, 10 * s, look = PairLook(border = PairBorder.NONE, opacity = .7f), sound = ClipSound(-3f)),
            Overlay("o2", photo, 5 * s, 0, 2 * s, still = true, look = PairLook(PairLayout.INSET, .3f, .6f, shape = PairShape.SQUARE, size = .5f, border = PairBorder.NONE), track = 2),
            Overlay("o3", quiet, 8 * s, 2 * s, 4 * s, look = PairLook(PairLayout.SECOND)),
            Overlay("o4", b, 17 * s, 3 * s, 6 * s, look = PairLook(PairLayout.HALVES, split = .4f), sound = ClipSound(muted = true)),
            Overlay("o5", a, 22 * s, 3 * s, 6 * s, look = PairLook(PairLayout.INSET, .2f, .25f, swapped = true, border = PairBorder.NONE, first = Framing(.45f, .5f, 1.3f))),
        ))
    }

    @Test fun unPoDiTuttoVaETorna() {
        for (format in ExchangeFormat.entries) for (fps in listOf(23.976, 24.0, 25.0, 29.97, 30.0, 50.0, 59.94, 60.0)) {
            n = 0
            val p = rich(fps)
            val r = round(p, format)
            same(p, r.project, FrameRate.timeline(fps)!!, "$format $fps")
            assertEquals("$format $fps", emptyList<Note>(), r.notes)
            assertEquals(emptyList<File>(), r.missing)
        }
    }

    @Test fun dueVolteEComeUna() {
        // quello che è rientrato è già in fotogrammi: da lì in poi non cambia più niente
        for (format in ExchangeFormat.entries) {
            val once = round(rich(29.97), format).project
            val twice = round(once, format).project
            assertEquals(once.clips.map { it.start to it.end }, twice.clips.map { it.start to it.end })
            assertEquals(once.overlays.map { Triple(it.at, it.start, it.end) }, twice.overlays.map { Triple(it.at, it.start, it.end) })
            assertEquals(once.titles.map { it.start to it.end }, twice.titles.map { it.start to it.end })
            assertEquals(once.sounds.map { it.at to it.start }, twice.sounds.map { it.at to it.start })
        }
    }

    @Test fun centinaiaDiPezziSenzaChelErroreSiSommi() {
        for (format in ExchangeFormat.entries) for (fps in listOf(23.976, 29.97, 59.94)) {
            val random = Random(7)
            val a = video("lungo.mp4", fps, 3600 * s)
            val b = video("altro.mp4", 25.0, 3600 * s, channels = 1)
            val clips = List(700) { i ->
                val start = random.nextLong(3000 * s)
                Clip("c$i", if (i % 3 == 1) b else a, start, start + random.nextLong(150_000, 4 * s))
            }
            var at = 0L
            val sounds = List(300) { i -> Sound("s$i", a, at, i * s, i * s + 1_111_111, duck = false).also { at += 1_234_567 } }
            val p = VideoProject("p", "tanti", clips, sounds = sounds)
            same(p, round(p, format).project, FrameRate.timeline(fps)!!, "$format $fps")
        }
    }

    @Test fun gliXmlSonoBenFormatiESenzaPercorsi() {
        for (format in ExchangeFormat.entries) {
            val e = export(rich(29.97), format)
            val text = String(e.document)
            assertFalse(temp.root.name in text)
            assertFalse(temp.root.path in text)
            when (format) {
                ExchangeFormat.OTIO -> net.maxeo.casadoc.format.Json.parse(text)
                else -> Xml.parse(text)
            }
            if (format == ExchangeFormat.XMEML) {
                assertTrue("<xmeml version=\"5\">" in text)
                // ogni legame porta a un pezzo che c'è
                val root = Xml.parse(text)
                val ids = root.descendants().filter { it.name == "clipitem" }.map { it["id"] }.toList()
                assertEquals(ids.size, ids.toSet().size)
                assertTrue(root.descendants().filter { it.name == "linkclipref" }.all { it.text in ids })
            }
            if (format == ExchangeFormat.FCPXML) {
                val root = Xml.parse(text)
                val ids = root.child("resources")!!.children.map { it["id"]!! }
                assertEquals(ids.size, ids.toSet().size)
                assertTrue(root.descendants().mapNotNull { it["ref"] }.all { it in ids || it.startsWith("ts") })
            }
        }
    }

    @Test fun loZipHaIFileOriginaliENomiSicuri() {
        val a = File(temp.newFolder(), "clip.mp4").apply { writeBytes(ByteArray(300_000) { (it * 31).toByte() }) }
        val b = File(temp.newFolder(), "CLIP.mp4").apply { writeText("b") }
        val c = File(temp.root, "con.mp4").apply { writeText("c") }
        val lost = File(temp.root, "perso.mp4")
        val all = listOf(a, b, c)
        val p = VideoProject("p", "a/b: prova?", (all + lost).mapIndexed { i, f -> Clip("$i", f, 0, 2 * s) })
        for (format in ExchangeFormat.entries) {
            val e = ProjectExport.prepare(p, format) { f -> if (f == lost) null else MediaInfo(MediaKind.VIDEO, 10 * s, 30.0, width = 640, height = 360, channels = 2, bytes = f.length()) }
            assertEquals("a_b_ prova_.${format.extension}", e.documentName)
            assertEquals("a_b_ prova_.zip", e.zipName)
            assertEquals(listOf(lost), e.missing)
            assertEquals(listOf(Loss(LossKind.MISSING_FILES, 1)), e.losses)
            assertEquals(listOf("clip.mp4", "CLIP (2).mp4", "_con.mp4"), e.media.map { it.name })
            var last = -1L
            val zip = temp.newFile()
            zip.outputStream().use { out -> e.writeTo(out) { assertTrue(it >= last); last = it } }
            assertEquals(all.sumOf { it.length() }, last)
            assertTrue("${zip.length()} ${e.bytes}", abs(zip.length() - e.bytes) < zip.length() / 50 + 3000)
            ZipFile(zip).use { z ->
                assertEquals(setOf(e.documentName) + e.media.map { "media/${it.name}" }, z.entries().asSequence().map { it.name }.toSet())
                for (m in e.media) assertArrayEquals(m.file.readBytes(), z.getInputStream(z.getEntry("media/" + m.name)).use(InputStream::readBytes))
            }
            val i = ProjectImport.open(zip)
            assertEquals(3, i.files.count { it.inside })
            val back = i.build("x", File(temp.root, "nero.png"), at = { File(temp.root, "qui/${it.name}") }) { null }
            assertEquals(4, back.missing.size)
            assertEquals(listOf("clip.mp4", "CLIP (2).mp4", "_con.mp4", "perso.mp4"), back.project.clips.map { it.file.name })
        }
    }

    @Test fun siAnnullaScrivendo() {
        val e = export(rich(30.0), ExchangeFormat.OTIO)
        assertThrows(InterruptedException::class.java) { e.writeTo(java.io.ByteArrayOutputStream()) { if (it > 5000) throw InterruptedException() } }
    }

    @Test fun ilPesoDeiFileGrandiEGiusto() {
        val big = File(temp.root, "grande.mp4").apply { writeBytes(Random(1).nextBytes(20 shl 20)) }
        infos["grande.mp4"] = MediaInfo(MediaKind.VIDEO, 10 * s, 30.0, width = 640, height = 360, bytes = big.length())
        val e = export(VideoProject("p", "x", listOf(Clip("1", big, 0, s))), ExchangeFormat.XMEML)
        val zip = zip(e)
        assertTrue("${zip.length()} ${e.bytes}", abs(zip.length() - e.bytes) < zip.length() / 1000)
    }

    @Test fun iPassaggiVoglionoAltroVideoOltreIlTaglio() {
        val a = video("a.mp4", length = 10 * s)
        fun one(before: Clip, after: Clip): Pair<OutTransition?, List<Loss>> {
            val losses = Tally<LossKind>()
            val t = OutTimeline.of(VideoProject("p", "", listOf(before, after)), { infos[it.name] }, losses)
            return t.video[0].items[1].transition to losses.list(::Loss)
        }
        fun after(start: Long, kind: TransitionKind = TransitionKind.DISSOLVE) = Clip("2", a, start, start + 4 * s, transition = Transition(kind, s))
        one(Clip("1", a, 0, 5 * s), after(2 * s)).let { (t, l) -> assertEquals(15L to 15L, t!!.before to t.after); assertEquals(emptyList<Loss>(), l) }
        // niente prima del secondo: tutto dopo il taglio
        one(Clip("1", a, 0, 5 * s), after(0, TransitionKind.WIPE)).let { (t, l) -> assertEquals(0L to 30L, t!!.before to t.after); assertEquals(listOf(Loss(LossKind.TRANSITION_KIND, 1)), l) }
        // niente dopo il primo
        one(Clip("1", a, 5 * s, 10 * s), after(3 * s)).let { (t, l) -> assertEquals(30L to 0L, t!!.before to t.after); assertEquals(emptyList<Loss>(), l) }
        one(Clip("1", a, 5 * s, 10 * s), after(300_000)).let { (t, l) -> assertEquals(9L to 0L, t!!.before to t.after); assertEquals(listOf(Loss(LossKind.TRANSITION_SHORTENED, 1)), l) }
        // due file interi: non c'è niente da mescolare
        one(Clip("1", a, 5 * s, 10 * s), after(0)).let { (t, l) -> assertNull(t); assertEquals(listOf(Loss(LossKind.TRANSITION_DROPPED, 1)), l) }
        for (format in ExchangeFormat.entries) for (start in listOf(0L, 2 * s)) {
            val r = round(VideoProject("p", "", listOf(Clip("1", a, 0, 5 * s), after(start))), format).project
            assertEquals("$format $start", s, r.clips[1].transition!!.length)
            assertEquals(5 * s, r.clips[0].length)
            assertEquals(start, r.clips[1].start)
        }
    }

    @Test fun leDueCamereRestanoInsieme() {
        val back = video("dietro.mp4", 29.97)
        val face = video("volto.mp4", 29.97, channels = 0)
        // il volto comincia un secondo dopo, e a metà le due si scambiano il posto
        val inset = PairLook(border = PairBorder.NONE)
        val p = VideoProject("p", "due", listOf(Clip("1", back, 0, 20 * s, second = SecondView(face, -s, inset, listOf(PairMove(10 * s, inset.copy(swapped = true)))))))
        for (format in ExchangeFormat.entries) {
            val r = round(p, format).project
            assertEquals("$format", listOf(false, true), r.overlays.map { it.look.swapped })
            assertEquals(listOf(1, 1), r.overlays.map { it.track })
            val frame = 34_000L
            near("$format", s, r.overlays[0].at, frame)
            near("$format", 0, r.overlays[0].start, frame)
            near("$format", 10 * s, r.overlays[1].at, frame)
            near("$format", 9 * s, r.overlays[1].start, frame)
            near("$format", 20 * s, r.length, frame)
        }
    }

    @Test fun quelloCheNonPassaSiDice() {
        val a = video("a.mp4", variable = true)
        val music = audio("m.m4a")
        val p = VideoProject("p", "", listOf(
            Clip("1", a, 0, 5 * s, effects = listOf(Effect(EffectKind.SEPIA, 0, s), Effect(EffectKind.GRAIN, 0, s)), sound = ClipSound(clean = true)),
            Clip("2", a, 5 * s, 9 * s, sound = ClipSound(20f), framing = FramingTrack(Framing(zoom = 2f), listOf(FramingMove(6 * s, Framing(.3f, .5f, 2f))))),
        ), sounds = listOf(Sound("s", music, 0, 0, 3 * s)), titles = listOf(Title("t", "Ciao", 0, 2 * s)), overlays = listOf(
            Overlay("o", a, 0, 0, 2 * s, look = PairLook(shape = PairShape.CIRCLE), effects = listOf(Effect(EffectKind.KEY, 0, s))),
            Overlay("q", a, 3 * s, 0, 2 * s, look = PairLook(PairLayout.HALVES, tilt = 30f)),
        ))
        val common = setOf(LossKind.EFFECTS, LossKind.COLORS, LossKind.GREEN_SCREEN, LossKind.MOVES, LossKind.FRAME_STYLE, LossKind.SLANTED_SPLIT, LossKind.VOICE, LossKind.DUCKING, LossKind.VOLUME_LIMITED, LossKind.VARIABLE_RATE)
        assertEquals(common, export(p, ExchangeFormat.XMEML).losses.map { it.kind }.toSet())
        assertEquals(common, export(p, ExchangeFormat.FCPXML).losses.map { it.kind }.toSet())
        assertEquals(common + setOf(LossKind.VOLUME, LossKind.POSITION, LossKind.TITLES), export(p, ExchangeFormat.OTIO).losses.map { it.kind }.toSet())
        // un montaggio di soli tagli passa tutto
        for (format in ExchangeFormat.entries) assertEquals(emptyList<Loss>(), export(VideoProject("p", "", listOf(Clip("1", video("b.mp4"), 0, s))), format).losses)
    }

    /** Di là la velocità non passa: i pezzi vanno a velocità normale, dentro il loro file, e si dice quanti sono. */
    @Test fun laVelocitaSiPerdeESiDice() {
        val a = video("a.mp4")
        val p = VideoProject("p", "", listOf(Clip("1", a, 0, 2 * s, speed = .5f), Clip("2", a, 5 * s, 9 * s), Clip("3", a, 0, 4 * s, speed = 4f)),
            overlays = listOf(Overlay("o", a, 4 * s, 20 * s, 21 * s, speed = 2f)))
        for (format in ExchangeFormat.entries) {
            val e = export(p, format)
            assertEquals(3, e.losses.single { it.kind == LossKind.SPEED }.count)
            val back = back(zip(e)).project
            assertEquals(listOf(2 * s, 4 * s, 4 * s), back.clips.map { it.length })
            assertEquals(listOf(2 * s to s), back.overlays.map { it.at to it.length })
            assertTrue((back.clips.map { it.speed } + back.overlays.map { it.speed }).all { it == 1f })
        }
    }

    @Test fun tracceNascosteEMute() {
        val a = video("a.mp4")
        val b = video("b.mp4")
        val m = audio("m.m4a")
        val p = VideoProject("p", "", listOf(Clip("1", a, 0, 9 * s)), sounds = listOf(Sound("s", m, 0, 0, 5 * s, duck = false), Sound("t", m, 0, 9 * s, 12 * s, duck = false, track = 2)),
            overlays = listOf(Overlay("o", b, s, 0, 2 * s), Overlay("q", b, s, 5 * s, 7 * s, track = 2)), hiddenFirst = true, hiddenTracks = setOf(2), mutedFirst = true, mutedTracks = setOf(1), mutedSounds = setOf(2))
        for (format in ExchangeFormat.entries) {
            val r = round(p, format).project
            assertTrue("$format", r.hiddenFirst)
            assertEquals("$format", setOf(2), r.hiddenTracks)
            assertFalse("$format", r.hiddenSecond)
            val seen = r.visible()
            // in FCPXML le tracce non ci sono: si spengono i pezzi
            assertTrue("$format", seen.clips.all { it.sound.muted })
            assertEquals("$format", listOf(true, false), seen.overlays.sortedBy { it.track }.map { it.sound.muted })
            assertEquals("$format", listOf(0L), seen.sounds.map { it.start })
        }
    }

    @Test fun unVideoGiratoEAltoAncheFuori() {
        val p = VideoProject("p", "", listOf(Clip("1", video("telefono.mp4", w = 1920, h = 1080, rotation = 90), 0, s)))
        for (format in ExchangeFormat.entries) {
            val t = OutTimeline.of(p, { infos[it.name] }, Tally())
            assertEquals(1080 to 1920, t.width to t.height)
            assertTrue(t.video[0].items[0].place.plain)
            same(p, round(p, format).project, FrameRate.DEFAULT, "$format")
        }
    }

    @Test fun frequenze() {
        assertEquals(FrameRate(30_000, 1001), FrameRate.near(29.97))
        assertEquals(FrameRate(30_000, 1001), FrameRate.near(29.9712))
        assertEquals(FrameRate(24_000, 1001), FrameRate.near(23.98))
        assertEquals(FrameRate(60_000, 1001), FrameRate.timeline(119.88))
        assertEquals(FrameRate(60, 1), FrameRate.timeline(240.0))
        assertEquals(FrameRate(30, 1), FrameRate.timeline(30.2))
        assertNull(FrameRate.near(0.0))
        assertNull(FrameRate.near(Double.NaN))
        // un'ora a 29,97: avanti e indietro torna ogni fotogramma
        val r = FrameRate(30_000, 1001)
        for (f in 0L..108_000L step 37) assertEquals(f, r.frame(r.micros(f)))
        assertEquals(30, r.timebase)
        assertEquals(1_001_000L, r.micros(30))
    }
}
