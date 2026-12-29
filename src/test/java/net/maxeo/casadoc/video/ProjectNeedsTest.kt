package net.maxeo.casadoc.video

import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Quello che un progetto chiede a chi lo apre, e il file di uno che non chiede niente. */
class ProjectNeedsTest {
    @get:Rule val temp = TemporaryFolder()

    /** Tutto quello che l'editor sapeva fare nella 0.4.13. */
    private val old = run {
        val s = 1_000_000L
        val pair = SecondView(File("b.mp4"), -42_700, PairLook(PairLayout.INSET, .7f, .3f, true, PairShape.CIRCLE, border = PairBorder.ACCENT, first = Framing(.4f, .5f, 2f), feather = .3f),
            listOf(PairMove(900_000, PairLook(PairLayout.HALVES, split = .4f, tilt = 30f, opacity = .8f))), effects = listOf(Effect(EffectKind.BLUR, 0, s)))
        VideoProject("0a-1", "Vacanze «2026»", listOf(
            Clip("c1", File("a.mp4"), 0, 2 * s, second = pair, effects = listOf(Effect(EffectKind.SEPIA, 100_000, 900_000)), sound = ClipSound(-6.5f, clean = true)),
            Clip("c2", File("a.mp4"), 3 * s, 4 * s, effects = EffectKind.entries.filter { it <= EffectKind.KEY }.map { Effect(it, 3 * s, 4 * s, .4f, if (it == EffectKind.COLOR) ColorTuning(.1f, -.2f, .3f, -1f) else ColorTuning(),
                if (it == EffectKind.KEY) ColorKey(0x12AB34, .3f, .1f, 1f) else ColorKey()) }, transition = Transition(TransitionKind.WIPE, 400_000),
                framing = FramingTrack(Framing(), listOf(FramingMove(3_500_000, Framing(.2f, .3f, 1.5f))))),
            Clip("c3", File("c.jpg"), 0, 3 * s, still = true),
        ), listOf(Title("t", "Ciao\n\"mare\"", 0, s, .1f, .9f)),
            listOf(Sound("s", File("m.mp3"), 0, 0, 3 * s, -12f, true, recorded = true, clean = true, voice = true), Sound("s2", File("m.mp3"), 0, 0, s, track = 2)), 1234,
            listOf(Overlay("o1", File("v.mp4"), 500_000, s, 2 * s, look = PairLook(shape = PairShape.CIRCLE), moves = listOf(PairMove(1_500_000, PairLook(PairLayout.HALVES))), sound = ClipSound(-9f)),
                Overlay("o2", File("c.jpg"), 500_000, 0, s, still = true, track = 2)),
            hiddenSecond = true, mutedFirst = true, hiddenTracks = setOf(2), mutedTracks = setOf(1), mutedSounds = setOf(2))
    }

    private fun sample(name: String, text: String) = assertArrayEquals(name, File("src/test/resources/video/$name").readBytes(), text.toByteArray())

    /** I campioni li ha scritti la 0.4.13: chi non usa le novità deve avere lo stesso file, byte per byte. */
    @Test fun withoutNewsTheFileIsTheSame() {
        sample("project-0413.json", Json.write(VideoProjects.write(old)))
        sample("video-0413.json", Json.write(VideoDocument.write(old, old.files.withIndex().associate { (i, f) -> f to "file-$i" }, listOf("tolto"))))
    }

    /** Il punto in cui ogni novità aggiunge la sua condizione: qui una inventata. */
    @Test fun aUsedNewsIsDeclaredAndAnUnusedOneIsNot() {
        val news = listOf<(VideoProject) -> Boolean>({ false }, { it.titles.isNotEmpty() })
        assertEquals(listOf("montaggio-2"), ProjectNeeds.of(old, news))
        val plain = old.copy(titles = emptyList())
        assertEquals(emptyList<String>(), ProjectNeeds.of(plain, news))
        val o = VideoProjects.write(old, needs = ProjectNeeds.of(old, news))
        assertEquals(JsonArray(listOf(JsonText("montaggio-2"))), o["needs"])
        assertEquals(old, VideoProjects.read(Json.parse(Json.write(o))))
        assertFalse("needs" in VideoProjects.write(plain, needs = ProjectNeeds.of(plain, news)).fields)
        // in un documento lo dice il manifesto
        assertEquals(listOf("tracce", "montaggio-2"), VideoDocument.requires(old, ProjectNeeds.of(old, news)))
        assertFalse("needs" in VideoDocument.write(old, emptyMap(), emptyList()).fields)
    }

    /** Un progetto di una versione più nuova non si apre, non si elenca, non si allunga, e il suo file resta com'è. */
    @Test fun aNewerProjectIsLeftAlone() {
        val folder = temp.newFolder("video")
        val store = VideoProjects(folder)
        store.save(old)
        val file = File(folder, "${old.id}.json")
        assertNotNull(store.load(old.id))
        fun with(needs: String) = file.apply { writeText(Json.write((Json.parse(readText()) as JsonObject).with("needs", Json.parse(needs)))) }.readBytes()
        for (needs in listOf("""["montaggio-3"]""", """["montaggio-2","montaggio-3"]""", """"montaggio-2"""", "[2]", "{}")) {
            val before = with(needs)
            assertNull(needs, store.load(old.id))
            assertEquals(emptyList<VideoProject>(), store.list())
            assertNull(store.append(old.id, Clip("n", File("n.mp4"), 0, 1)))
            assertNull(ProjectPlace.parse(before, old.id))
            assertArrayEquals(needs, before, file.readBytes())
            assertEquals(needs, "montaggio-3" in needs, ProjectNeeds.newer(before))
        }
        // un nome che si conosce non ferma niente, e se non serve più se ne va
        with("""["montaggio-2"]""")
        store.save(store.load(old.id)!!)
        assertFalse("needs" in file.readText())
        assertTrue(CasadocFormat.EDITING in CasadocFormat.KNOWN_FEATURES)
    }
}
