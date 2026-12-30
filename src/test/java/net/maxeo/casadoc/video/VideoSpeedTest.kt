package net.maxeo.casadoc.video

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.media.SpeedScale
import net.maxeo.casadoc.studio.VoiceLevels
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.random.Random

/** Pezzi rallentati e accelerati: i conti dei tempi, e ogni operazione del montaggio con loro. */
class VideoSpeedTest {
    private val s = 1_000_000L
    private val file = File("a.mp4")
    private val speeds = listOf(.25f, .5f, 1f, 2f, 4f)
    private var made = 0
    private val newId = { "n${made++}" }

    /** Prima e dopo il pezzo a [speed] ce n'è uno normale; lui prende sempre 4 s del file, da 1 a 5. */
    private fun project(speed: Float) = VideoProject("0a", "Mare", listOf(Clip("a", file, 0, 2 * s), Clip("b", file, s, 5 * s, speed = speed), Clip("c", file, 0, 2 * s)))

    private fun near(expected: Long, actual: Long, by: Long = Speed.SLACK) = assertTrue("$expected, $actual", abs(expected - actual) <= by)

    /** Che cosa si vede in [p] all'istante [at]: il file e il suo istante, su A. */
    private fun seen(p: VideoProject, at: Long) = Edits.clipAt(p, at).let { p.clips[it].file to Edits.fileTime(p, it, at) }

    @Test fun lengthAndTimes() {
        for ((speed, length) in speeds.zip(listOf(16 * s, 8 * s, 4 * s, 2 * s, s))) {
            val c = project(speed).clips[1]
            assertEquals(length, c.length)
            assertEquals(s, c.fileAt(0))
            assertEquals(5 * s, c.fileAt(length))
            assertEquals(3 * s, c.fileAt(length / 2))
            assertEquals(length / 2, c.elapsedAt(3 * s))
            assertEquals(length, c.elapsedAt(5 * s))
        }
        assertEquals(6 * s, project(2f).length)
        assertEquals(listOf(0L, 2 * s, 4 * s), project(2f).starts)
    }

    /** Dal montaggio al file e indietro, con velocità e tempi qualsiasi. */
    @Test fun thereAndBack() {
        val random = Random(4)
        repeat(20_000) {
            val speed = Speed.of(random.nextInt(250, 4001) / 1000f)
            val start = random.nextLong(0, 9_000_000_000)
            val c = Clip("c", file, start, start + random.nextLong(100_000, 9_000_000_000), speed = speed)
            val e = random.nextLong(0, c.length + 1)
            val t = c.fileAt(e)
            assertTrue(t in c.start..c.end)
            val back = c.elapsedAt(t)
            if (speed >= 1f) assertEquals("$speed", e, back) else assertTrue("$speed: $e, $back", e - back in 0 until Speed.SLACK)
            // diviso lì, le due parti non durano mai più del pezzo
            assertTrue(c.copy(end = t).length <= e && c.copy(start = c.fileFrom(e)).length <= c.length - e)
        }
    }

    /** Tagliando mille volte non si perde niente per strada: né il file né la durata. */
    @Test fun aThousandCutsDoNotDrift() {
        for (speed in speeds + listOf(.333f, .7f, 1.5f, 3.217f)) {
            val whole = VideoProject("0a", "", listOf(Clip("c", file, 7, 1200 * s + 11, speed = speed)))
            var p = whole
            val step = whole.length / 1000
            for (i in 1 until 1000) p = checkNotNull(Edits.split(p, i * step, newId)) { "$speed, $i" }
            assertEquals(1000, p.clips.size)
            assertEquals(7L, p.clips.first().start)
            assertEquals(1200 * s + 11, p.clips.last().end)
            for ((a, b) in p.clips.zipWithNext()) assertEquals(a.end, b.start)
            assertTrue("$speed: ${whole.length - p.length}", whole.length - p.length in 0..1000)
            // un millesimo di secondo in tutto, su un taglio al secondo
            for (at in whole.length / 7 until whole.length step whole.length / 7) near(seen(whole, at).second, seen(p, at).second, 1000 * 4 + 8)
        }
    }

    @Test fun changingTheSpeedMovesWhatIsOnIt() {
        val base = project(1f).copy(
            titles = listOf(Title("prima", "x", 0, s), Title("su", "x", 3 * s, 5 * s), Title("dopo", "x", 6 * s, 7 * s), Title("a cavallo", "x", s, 4 * s)),
            sounds = listOf(Sound("fischio", File("f.m4a"), 4 * s, 0, s), Sound("musica", File("m.m4a"), 0, 0, 8 * s, track = 2)),
            overlays = listOf(Overlay("o", File("b.mp4"), 4 * s, 0, s), Overlay("fine", File("b.mp4"), 6 * s, 0, s, track = 2)),
            clips = project(1f).clips.map { if (it.id == "b") it.copy(effects = listOf(Effect(EffectKind.SEPIA, 2 * s, 3 * s)), framing = FramingTrack(Framing(), listOf(FramingMove(3 * s, Framing(zoom = 2f))))) else it },
        )
        for (speed in speeds) {
            val p = Edits.speed(base, 1, speed) { 60 * s }
            val long = (4 * s / speed).toLong()
            assertEquals(4 * s + long, p.length)
            fun at(file: Long) = 2 * s + ((file - s) / speed).toLong()
            fun title(id: String) = p.titles.first { it.id == id }.let { it.start to it.end }
            assertEquals(0L to s, title("prima"))
            assertEquals(at(2 * s) to at(4 * s), title("su"))
            assertEquals(2 * s + long to 3 * s + long, title("dopo"))
            assertEquals(s to at(3 * s), title("a cavallo"))
            assertEquals(at(3 * s), p.sounds[0].at)
            assertEquals(s, p.sounds[0].length)
            assertEquals(p.length, p.sounds[1].until)
            assertEquals(at(3 * s), OverlayEdits.find(p, "o")!!.at)
            assertEquals(s, OverlayEdits.find(p, "o")!!.length)
            assertEquals(2 * s + long, OverlayEdits.find(p, "fine")!!.at)
            // il fotogramma sotto una scritta, come lo cerca il suo foglio, è lo stesso di prima
            assertEquals(file to 2 * s, seen(p, title("su").first))
            // effetti e movimenti restano sul loro punto della ripresa
            assertEquals(base.clips[1].effects, p.clips[1].effects)
            assertEquals(base.clips[1].framing, p.clips[1].framing)
            assertEquals(listOf(at(2 * s) to at(3 * s)), Edits.effectRuns(p).map { it.start to it.end })
            assertNotNull(Edits.effectOver(p, at(2 * s), at(3 * s), EffectKind.SEPIA))
            // e tornando indietro è tutto com'era
            assertEquals(base, Edits.speed(p, 1, 1f) { 60 * s })
        }
    }

    /** Accelerando non sparisce niente: né una scritta corta, né i pezzi che non ci stanno più uno accanto all'altro. */
    @Test fun nothingIsLost() {
        val base = VideoProject("0a", "", listOf(Clip("a", file, 0, 8 * s)), titles = listOf(Title("t", "x", s, s + 200_000), Title("u", "x", 7_800_000, 8 * s)),
            sounds = listOf(Sound("1", File("f.m4a"), 0, 0, 3 * s), Sound("2", File("f.m4a"), 3 * s, 0, 3 * s), Sound("3", File("f.m4a"), 7_800_000, 0, 200_000)),
            overlays = listOf(Overlay("o", File("b.mp4"), 0, 0, 3 * s), Overlay("p", File("b.mp4"), 3 * s, 0, 3 * s), Overlay("q", File("b.mp4"), 6 * s, 0, 2 * s)))
        for (speed in listOf(1.5f, 2f, 4f)) {
            val p = Edits.speed(base, 0, speed)
            assertEquals(listOf("t", "u"), p.titles.map { it.id })
            assertTrue(p.titles.all { it.end - it.start >= Edits.SHORTEST && it.end <= p.length })
            assertEquals(setOf("1", "2", "3"), p.sounds.map { it.id }.toSet())
            assertEquals(base.overlays.associate { it.id to it.length }, p.overlays.associate { it.id to it.length })
            for (a in p.overlays) for (b in p.overlays) assertTrue(a.id == b.id || a.track != b.track || a.until <= b.at || b.until <= a.at)
            assertEquals(p, Edits.fit(p))
        }
    }

    @Test fun limits() {
        assertEquals(4f, Edits.speed(project(1f), 1, 9f).clips[1].speed)
        assertEquals(.25f, Edits.speed(project(1f), 1, .01f).clips[1].speed)
        // un pezzo corto non diventa più corto del minimo
        val short = VideoProject("0a", "", listOf(Clip("a", file, 0, 250_000), Clip("b", file, 0, s)))
        val fast = Edits.speed(short, 0, 4f)
        assertEquals(2.5f, fast.clips[0].speed)
        assertEquals(Edits.SHORTEST, fast.clips[0].length)
        val odd = Edits.speed(short.copy(clips = listOf(Clip("a", file, 0, 123_457))), 0, 4f)
        assertTrue("${odd.length}", odd.length in Edits.SHORTEST..Edits.SHORTEST + 200)
        // una foto non ha velocità
        val photo = VideoProject("0a", "", listOf(Clip("a", file, 0, s, still = true)), overlays = listOf(Overlay("o", file, 0, 0, s, still = true)))
        assertEquals(photo, Edits.speed(photo, 0, 2f))
        assertEquals(photo, OverlayEdits.speed(photo, "o", 2f))
        assertEquals(1f, Speed.of(Float.NaN))
        assertEquals(1.3f, SpeedScale.montage(1.37f).stops.map { it }.last { it < 1.35f })
        assertEquals(1.35f, SpeedScale.montage(1.37f).stops.last())
        assertEquals(speeds, SpeedScale.montage(4f).ready)
        assertEquals(1f, SpeedScale.montage(.25f).max)
        assertEquals(3f, SpeedScale.montage(3.217f).stops.last())
    }

    /** Taglia, togli, copia, incolla, sposta, allunga, separa: con ogni velocità resta la stessa ripresa al posto giusto. */
    @Test fun everyEdit() {
        for (speed in speeds) {
            val p = project(speed)
            val middle = 2 * s + p.clips[1].length / 2
            val split = checkNotNull(Edits.split(p, middle, newId))
            assertEquals(listOf(speed, speed), split.clips.subList(1, 3).map { it.speed })
            assertEquals(3 * s, split.clips[2].start)
            assertEquals(p.length, split.length)
            // togliere un tratto: quello che viene dopo si avvicina
            val gone = checkNotNull(Edits.delete(p, middle, middle + 200_000))
            near(p.length - 200_000, gone.length)
            near(seen(p, middle + 200_000).second, seen(gone, middle).second, 8)
            val copied = Edits.copy(p, middle, middle + 400_000)
            assertEquals(speed, copied.single().speed)
            near(400_000, copied.single().length)
            val pasted = Edits.paste(p, 0, copied, newId)
            near(p.length + 400_000, pasted.length)
            assertEquals(speed, pasted.clips[0].speed)
            // i bordi, coi tempi del file
            assertEquals(((2.5 * s) / speed).toLong(), Edits.trim(p, 1, true, 3_500_000, 60 * s).clips[1].length)
            assertEquals((s / speed).toLong(), Edits.trim(p, 1, false, 4 * s, 60 * s).clips[1].length)
            assertEquals(Edits.SHORTEST, Edits.trim(p, 1, true, 0, 60 * s).clips[1].length)
            assertEquals(Edits.SHORTEST, Edits.trim(p, 1, false, 60 * s, 60 * s).clips[1].length)
            // un effetto da metà a metà più 0,2 s
            val colored = Edits.effect(p, middle, middle + 200_000, EffectKind.GRAY)
            assertEquals(3 * s, colored.clips[1].effects.single().start)
            assertNotNull(Edits.effectOver(colored, middle, middle + 200_000, EffectKind.GRAY))
            assertEquals(1, Edits.effectRuns(Edits.effect(p, s, 2 * s + p.clips[1].length, EffectKind.GRAY)).size)
            assertTrue(Edits.effectRuns(Edits.removeEffect(colored, middle, middle + 200_000, EffectKind.GRAY)).isEmpty())
            // l'audio del solo tratto
            val quiet = Edits.sound(p, middle, middle + 200_000, newId) { it.copy(muted = true) }
            near(200_000, quiet.clips.single { it.sound.muted }.length)
            assertTrue(quiet.clips.filter { it.id != "a" && it.id != "c" }.all { it.speed == speed })
            // sopra gli altri e ritorno
            val up = checkNotNull(OverlayEdits.toSecond(project(speed).copy(clips = p.clips + Clip("d", file, 0, 30 * s)), 1))
            assertEquals(speed, up.overlays.single().speed)
            assertEquals(p.clips[1].length, up.overlays.single().length)
            assertEquals(speed to p.clips[1].length, OverlayEdits.toFirst(up, "b").clips.first { it.id == "b" }.let { it.speed to it.length })
            assertEquals(speed, OverlayEdits.reorder(p, 1, 0).clips[0].speed)
        }
    }

    @Test fun transitionsBetweenSpeeds() {
        for (a in speeds) for (b in speeds) {
            val p = VideoProject("0a", "", listOf(Clip("a", file, 0, 2 * s, speed = a), Clip("b", file, 0, 2 * s, speed = b)))
            val with = Edits.transition(p, 1, TransitionKind.DISSOLVE, 60 * s)
            assertEquals(minOf(p.clips[0].length, p.clips[1].length) / 2, with.clips[1].transition!!.length)
            // accelerando si accorcia con lui, e la transizione resta
            val faster = Edits.speed(with, 1, 4f)
            assertEquals(minOf(p.clips[0].length, 500_000) / 2, faster.clips[1].transition!!.length)
            assertEquals(with.length - p.clips[1].length + 500_000, faster.length)
        }
    }

    /** Due camere: l'altra ripresa va con la prima, e separandola tiene la velocità. */
    @Test fun twoCameras() {
        for (speed in speeds) {
            val p = VideoProject("0a", "", listOf(Clip("a", file, s, 5 * s, second = SecondView(File("b.mp4"), -s), speed = speed)))
            val apart = Edits.separate(p, 0, 60 * s, newId)
            assertEquals(listOf(speed, speed), apart.clips.map { it.speed })
            assertEquals(listOf(s to 5 * s, 0L to 4 * s), apart.clips.map { it.start to it.end })
            assertEquals(2 * p.length, apart.length)
        }
    }

    @Test fun aboveTheFirstTrack() {
        for (speed in speeds) {
            val o = Overlay("o", File("b.mp4"), s, 2 * s, 4 * s)
            val p = VideoProject("0a", "", listOf(Clip("a", file, 0, 30 * s)), overlays = listOf(o, Overlay("v", File("b.mp4"), 3 * s + 100_000, 0, s)))
            val q = OverlayEdits.speed(p, "o", speed)
            val now = OverlayEdits.find(q, "o")!!
            assertEquals(s, now.at)
            assertEquals((2 * s / speed).toLong(), now.length)
            assertEquals(p.overlays[1], OverlayEdits.find(q, "v"))
            // rallentando non ci sta più: passa in una traccia sua
            assertEquals(if (speed < 1f) 2 else 1, now.track)
            assertEquals(q, Edits.fit(q))
            // si divide, si accorcia, si colora
            val half = checkNotNull(OverlayEdits.split(q, "o", s + now.length / 2, newId))
            assertEquals(3, half.overlays.size)
            assertEquals(half.overlays.sortedBy { it.at }, Edits.fit(half).overlays)
            assertEquals(3 * s, half.overlays.filter { it.speed == now.speed && it.start > 2 * s }.minOf { it.start })
            assertEquals((s / speed).toLong(), OverlayEdits.find(OverlayEdits.trim(q, "o", true, 3 * s, 60 * s), "o")!!.length)
            val colored = OverlayEdits.effect(q, "o", s, s + 200_000, EffectKind.GRAY)
            assertNotNull(OverlayEdits.effectOver(colored, "o", s, s + 200_000, EffectKind.GRAY))
            // sotto, A si taglia dove comincia e dove finisce; come seconda ripresa va bene solo alla stessa velocità
            val flat = q.copy(overlays = listOf(now)).flattened()
            assertEquals(listOf(0L to s, s to s + now.length, s + now.length to 30 * s), flat.map { it.clip.start to it.clip.end })
            assertEquals(speed == 1f, flat[1].clip.second != null)
            assertEquals(now, flat[1].over)
        }
        // A e quello sopra rallentati uguale: l'altra ripresa mostra lo stesso istante
        val both = VideoProject("0a", "", listOf(Clip("a", file, 0, 30 * s, speed = .5f)), overlays = listOf(Overlay("o", File("b.mp4"), 4 * s, 2 * s, 4 * s, speed = .5f)))
        val piece = both.flattened()[1].clip
        assertEquals(2 * s, piece.start)
        assertEquals(2 * s, piece.start + piece.second!!.offset)
    }

    /** Molti pezzi e tagli a caso, a velocità qualsiasi: niente si accavalla e niente se ne va da solo. */
    @Test fun randomEditsStayTidy() {
        val random = Random(11)
        repeat(300) {
            var p = VideoProject("0a", "", List(4) { Clip("c$it", file, random.nextLong(0, s), random.nextLong(3 * s, 9 * s), speed = Speed.of(random.nextInt(250, 4001) / 1000f)) })
            p = p.copy(overlays = listOf(Overlay("o", file, random.nextLong(0, p.length / 2), 0, 3 * s, speed = Speed.of(random.nextInt(250, 4001) / 1000f))))
            repeat(12) {
                val at = random.nextLong(0, p.length)
                val before = p.overlays.sumOf { it.end - it.start }
                p = when (random.nextInt(4)) {
                    0 -> Edits.split(p, at, newId) ?: p
                    1 -> OverlayEdits.all(p, at).firstOrNull()?.let { OverlayEdits.split(p, it.id, at, newId) } ?: p
                    2 -> Edits.speed(p, random.nextInt(p.clips.size), random.nextInt(250, 4001) / 1000f)
                    else -> OverlayEdits.speed(p, p.overlays.random(random).id, random.nextInt(250, 4001) / 1000f)
                }
                assertTrue(abs(before - p.overlays.sumOf { it.end - it.start }) <= 4)
                assertEquals(p, Edits.fit(p))
                assertTrue((p.clips + p.overlays).all { (it as FileSpan).length >= Edits.SHORTEST })
                val flat = p.flattened()
                assertTrue(abs(p.length - flat.sumOf { it.clip.length }) <= flat.size)
                assertTrue(flat.all { it.clip.start < it.clip.end })
            }
        }
    }

    @Test fun writtenOnlyWhenUsedAndReadBack() {
        val plain = project(1f)
        assertFalse("speed" in Json.write(VideoProjects.write(plain)))
        assertEquals(emptyList<String>(), ProjectNeeds.of(plain))
        for (speed in speeds + listOf(1.35f, .333f, 3.217f)) if (speed != 1f) {
            for (p in listOf(project(speed), plain.copy(overlays = listOf(Overlay("o", file, 0, 0, s, speed = speed))))) {
                assertEquals(p, VideoProjects.read(Json.parse(Json.write(VideoProjects.write(p)))))
                assertEquals(listOf("montaggio-2"), ProjectNeeds.of(p))
                assertFalse(ExportPlan.plainCut(p))
                val document = Json.write(VideoDocument.write(p, mapOf(file to "file-0"), emptyList())).toByteArray()
                val back = checkNotNull(VideoDocument.read(document, p.id, p.name, File("x"), emptyList()))
                assertEquals(p.clips.map { it.speed } + p.overlays.map { it.speed }, back.clips.map { it.speed } + back.overlays.map { it.speed })
            }
        }
        assertNull(VideoProject("0a", "", listOf(Clip("a", file, 0, s, speed = 2f))).asRecorded)
        // fuori dai limiti il limite, e una foto sempre a 1
        fun read(speed: Double, still: Boolean) = VideoProjects.read(Json.parse(Json.write(VideoProjects.write(VideoProject("0a", "", listOf(Clip("a", file, 0, s, still = still)))))
            .replace(Regex("\"start\":\\s*0"), "\"start\":0,\"speed\":$speed")))!!.clips.single().speed
        assertEquals(listOf(4f, .25f, 1f), listOf(read(99.0, false), read(0.0, false), read(2.0, true)))
    }

    @Test fun undoIsOneStep() {
        val history = History(project(1f))
        val fast = Edits.speed(history.now, 1, 2f)
        assertEquals(project(1f), history.add(fast).undo().now)
    }

    /** I livelli della voce si misurano a velocità normale, e poi cadono dove si sentono. */
    @Test fun voiceLevels() {
        val levels = FloatArray(8) { it.toFloat() }
        assertArrayEquals(levels, VoiceLevels.paced(levels, 1f), 0f)
        assertArrayEquals(floatArrayOf(1f, 3f, 5f, 7f), VoiceLevels.paced(levels, 2f), 0f)
        assertArrayEquals(FloatArray(16) { (it / 2).toFloat() }, VoiceLevels.paced(levels, .5f), 0f)
        assertEquals(6, VoiceLevels.paced(levels, 1.5f).size)
        assertEquals(0, VoiceLevels.paced(FloatArray(0), 2f).size)
    }
}
