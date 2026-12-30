package net.maxeo.casadoc.video

import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.video.exchange.LossKind
import net.maxeo.casadoc.video.exchange.MediaInfo
import net.maxeo.casadoc.video.exchange.MediaKind
import net.maxeo.casadoc.video.exchange.OutTimeline
import net.maxeo.casadoc.video.exchange.Tally
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Il fermo immagine e le dissolvenze agli estremi. */
class VideoEndsTest {
    private val s = 1_000_000L
    private val file = File("a.mp4")
    private val picture = File("fermo.jpg")
    private val other = File("altra.jpg")
    private var made = 0
    private val newId = { "n${made++}" }

    private fun one(clip: Clip = Clip("a", file, 0, 4 * s)) = VideoProject("0a", "Mare", listOf(clip))

    @Test fun fadesThatDoNotFitAreShortenedTogether() {
        assertEquals(s to s, Fades.fit(4 * s, s, s))
        assertEquals(s / 2 to s / 2, Fades.fit(s, 2 * s, 2 * s))
        val (head, tail) = Fades.fit(s, 2 * s, s)
        assertEquals(s, head + tail)
        assertTrue(head > tail)
        assertEquals(0L to 0L, Fades.fit(0, s, s))
        assertEquals(100_000L to 0L, Fades.fit(100_000, s, 0))
    }

    @Test fun levelsStayBetweenZeroAndOne() {
        for (total in listOf(1L, 50_000L, 100_000L, s, 10 * s)) for (fadeIn in listOf(0L, 500_000L, 2 * s)) for (fadeOut in listOf(0L, 500_000L, 2 * s)) {
            val (head, tail) = Fades.fit(total, fadeIn, fadeOut)
            for (t in -s..total + s step maxOf(1, total / 37)) for (early in listOf(0L, 34_000L)) {
                val level = Fades.level(t, total, head, tail, early)
                assertTrue("$total $fadeIn $fadeOut $t: $level", level in 0f..1f)
            }
        }
        assertEquals(0f, Fades.level(0, 10 * s, s, s))
        assertEquals(.5f, Fades.level(s / 2, 10 * s, s, s), .001f)
        assertEquals(1f, Fades.level(5 * s, 10 * s, s, s))
        assertEquals(0f, Fades.level(10 * s, 10 * s, s, s))
        // l'ultimo fotogramma a 30 al secondo è già nero
        assertEquals(0f, Fades.level(10 * s - 33_333, 10 * s, 0, s, 34_000))
        assertTrue(Fades.level(10 * s - 33_333, 10 * s, 0, s) > 0f)
    }

    @Test fun withoutFadesNothingChanges() {
        val p = one().copy(sounds = listOf(Sound("m", File("m.m4a"), 0, 0, s)))
        val text = Json.write(VideoProjects.write(p))
        assertFalse(text, "fade" in text)
        assertTrue(ProjectNeeds.of(p).isEmpty())
        assertTrue(ExportPlan.plainCut(one()))
    }

    @Test fun fadesAreWrittenReadAndAsked() {
        val p = one().copy(fadeIn = s, fadeOut = 2 * s, sounds = listOf(Sound("m", File("m.m4a"), 0, 0, s, fadeIn = 500_000, fadeOut = s)))
        assertEquals(p, VideoProjects.read(Json.parse(Json.write(VideoProjects.write(p)))))
        assertEquals(listOf(CasadocFormat.EDITING), ProjectNeeds.of(p))
        for (only in listOf(one().copy(fadeIn = s), one().copy(fadeOut = s), one().copy(sounds = listOf(Sound("m", File("m.m4a"), 0, 0, s, fadeOut = s))))) {
            assertEquals(listOf(CasadocFormat.EDITING), ProjectNeeds.of(only))
        }
        assertFalse(ExportPlan.plainCut(one().copy(fadeIn = s)))
        assertFalse(ExportPlan.plainCut(one().copy(fadeOut = s)))
        assertNull(one().copy(fadeIn = s).asRecorded)
        // valori da un file non fidato
        val wild = Json.write(VideoProjects.write(one())).trimEnd().removeSuffix("}") + ",\"fadeIn\":-5,\"fadeOut\":99999999999}"
        VideoProjects.read(Json.parse(wild)).let {
            assertEquals(0L, it.fadeIn)
            assertEquals(Fades.MAX, it.fadeOut)
        }
    }

    @Test fun dividingASoundKeepsEachFadeAtItsEnd() {
        val p = one().copy(sounds = listOf(Sound("m", File("m.m4a"), 0, 0, 3 * s, fadeIn = s, fadeOut = 2 * s)))
        val (a, b) = SoundEdits.split(p, "m", s, newId)!!.sounds
        assertEquals(s to 0L, a.fadeIn to a.fadeOut)
        assertEquals(0L to 2 * s, b.fadeIn to b.fadeOut)
    }

    @Test fun theFrozenFrameDividesTheClip() {
        val base = one().copy(
            titles = listOf(Title("dopo", "x", 3 * s, 4 * s), Title("prima", "x", 0, s)),
            sounds = listOf(Sound("s", File("m.m4a"), 3 * s, 0, s)),
            overlays = listOf(Overlay("o", File("b.mp4"), 3 * s, 0, s)),
        )
        val p = Freeze.insert(base, 2 * s, picture, null, 0, newId)!!
        assertEquals(listOf(0L to 2 * s, 0L to Freeze.LENGTH, 2 * s to 4 * s), p.clips.map { it.start to it.end })
        assertEquals(listOf(false, true, false), p.clips.map { it.still })
        assertEquals(6 * s, p.length)
        assertEquals(5 * s to 6 * s, p.titles.first { it.id == "dopo" }.let { it.start to it.end })
        assertEquals(0L to s, p.titles.first { it.id == "prima" }.let { it.start to it.end })
        assertEquals(5 * s, p.sounds.single().at)
        assertEquals(5 * s, p.overlays.single().at)
        assertFalse(ExportPlan.plainCut(p))
    }

    @Test fun atTheEndsTheClipIsNotDivided() {
        for ((at, place) in listOf(0L to 0, 50_000L to 0, 4 * s - 50_000 to 1, 4 * s to 1)) {
            val p = Freeze.insert(one(), at, picture, null, 0, newId)!!
            assertEquals("$at", 2, p.clips.size)
            assertTrue("$at", p.clips[place].still)
            assertEquals("$at", 4 * s, p.clips[1 - place].length)
        }
        // un pezzo più corto di due minimi non si può dividere in nessun punto
        val p = Freeze.insert(one(Clip("a", file, 0, 150_000)), 60_000, picture, null, 0, newId)!!
        assertEquals(listOf(true, false), p.clips.map { it.still })
    }

    @Test fun onAPhotoOrNothingThereIsNoFrame() {
        assertNull(Freeze.insert(one(Clip("a", File("f.jpg"), 0, 3 * s, still = true)), s, picture, null, 0, newId))
        assertNull(Freeze.insert(VideoProject("0a", ""), 0, picture, null, 0, newId))
    }

    @Test fun theFrameIsTakenAtTheSpeedOfTheClip() {
        for ((speed, at, file) in listOf(Triple(2f, s, 2 * s), Triple(.5f, 2 * s, s), Triple(.5f, 6 * s, 3 * s))) {
            val p = one(Clip("a", this.file, 0, 4 * s, speed = speed))
            assertEquals("$speed $at", file, Freeze.point(p, at)!!.time)
            val cut = Freeze.insert(p, at, picture, null, 0, newId)!!
            assertEquals(listOf(speed, 1f, speed), cut.clips.map { it.speed })
            assertEquals(file, cut.clips[2].start)
            assertEquals(at, cut.starts[1])
        }
    }

    @Test fun whatIsOnAtThatInstantPassesToThePhoto() {
        val sepia = Effect(EffectKind.SEPIA, s, 3 * s, .7f)
        val gray = Effect(EffectKind.GRAY, 3 * s, 4 * s)
        val framing = FramingTrack(Framing(), listOf(FramingMove(0, Framing()), FramingMove(4 * s, Framing(zoom = 3f))))
        val pose = Pose(90, true)
        val p = one(Clip("a", file, 0, 4 * s, effects = listOf(sepia, gray), framing = framing, pose = pose, sound = ClipSound(3f)))
        val still = Freeze.insert(p, 2 * s, picture, null, 0, newId)!!.clips[1]
        assertEquals(listOf(sepia.during(0, Edits.MAX_STILL)), still.effects)
        assertEquals(FramingTrack(Framing(zoom = 2f), emptyList()), still.framing)
        assertEquals(pose, still.pose)
        assertEquals(ClipSound(), still.sound)
        assertNull(still.transition)
        // allungandola l'effetto resta
        val longer = Edits.trim(Freeze.insert(p, 2 * s, picture, null, 0, newId)!!, 1, true, 8 * s, 0)
        assertEquals(8 * s, longer.clips[1].effects.single().end)
    }

    @Test fun twoViewsStayTwo() {
        val look = PairLook(PairLayout.HALVES, split = .4f)
        val second = SecondView(File("b.mp4"), s, PairLook(), listOf(PairMove(s, look)))
        val p = one(Clip("a", file, 0, 4 * s, second = second))
        assertEquals(3 * s, Freeze.point(p, 2 * s, 10 * s)!!.other)
        val cut = Freeze.insert(p, 2 * s, picture, other, 10 * s, newId)!!
        val still = cut.clips[1]
        assertEquals(SecondView(other, 0, look), still.second)
        assertTrue(still.still)
        assertEquals(listOf(CasadocFormat.EDITING), ProjectNeeds.of(cut))
        assertEquals(cut, VideoProjects.read(Json.parse(Json.write(VideoProjects.write(cut)))))
        // separate, restano due foto
        val apart = Edits.separate(cut, 1, 0, newId)
        assertEquals(listOf(true, true), apart.clips.subList(1, 3).map { it.still })
        assertEquals(listOf(Freeze.LENGTH, Freeze.LENGTH), apart.clips.subList(1, 3).map { it.length })
    }

    @Test fun whereTheOtherViewIsMissingOnlyTheFirstShows() {
        // la seconda comincia 2 s dopo
        val p = one(Clip("a", file, 0, 4 * s, second = SecondView(File("b.mp4"), -2 * s)))
        val still = Freeze.insert(p, s, picture, other, 10 * s, newId)!!.clips[1]
        assertEquals(PairLayout.FIRST, still.second!!.look.layout)
        // e senza niente da far vedere resta una ripresa sola
        val none = one(Clip("a", file, 0, 4 * s, second = SecondView(File("b.mp4"), 20 * s)))
        assertNull(Freeze.point(none, s, 10 * s)!!.other)
        assertNull(Freeze.insert(none, s, picture, null, 10 * s, newId)!!.clips[1].second)
    }

    @Test fun theOtherPartsKeepTheirTransitions() {
        val p = VideoProject("0a", "", listOf(Clip("a", file, 0, 4 * s), Clip("b", file, 0, 4 * s, transition = Transition(TransitionKind.BLACK, s))))
        val cut = Freeze.insert(p, 6 * s, picture, null, 0, newId)!!
        assertEquals(listOf(null, TransitionKind.BLACK, null, null), cut.clips.map { it.transition?.kind })
        // sul taglio il fermo entra lì, come una foto incollata
        val at = Freeze.insert(p, 4 * s, picture, null, 0, newId)!!
        assertEquals(listOf(false, true, false), at.clips.map { it.still })
        assertNull(at.clips[2].transition)
    }

    @Test fun otherProgramsAreToldAboutTheFades() {
        val p = one().copy(fadeIn = s, sounds = listOf(Sound("m", File("m.m4a"), 0, 0, s, fadeOut = s)))
        val losses = Tally<LossKind>()
        OutTimeline.of(p, { MediaInfo(MediaKind.VIDEO, 10 * s, 30.0, width = 1280, height = 720, channels = 2) }, losses)
        assertEquals(2, losses.list { kind, count -> kind to count }.single { it.first == LossKind.FADES }.second)
    }
}
