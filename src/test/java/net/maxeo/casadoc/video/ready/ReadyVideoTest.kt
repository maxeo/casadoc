package net.maxeo.casadoc.video.ready

import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.PairGeometry
import net.maxeo.casadoc.video.PairRect
import net.maxeo.casadoc.video.ProjectNeeds
import net.maxeo.casadoc.video.TransitionKind
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import net.maxeo.casadoc.video.VideoShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class ReadyVideoTest {
    private val s = 1_000_000L

    private fun photo(i: Int, aspect: Float = 4f / 3, taken: Long = i * 1000L) = Material(File("foto$i.jpg"), true, aspect, taken)

    private fun video(i: Int, seconds: Long = 20, aspect: Float = 16f / 9, glances: List<Glance> = emptyList(), taken: Long = i * 1000L) =
        Material(File("video$i.mp4"), false, aspect, taken, seconds * s, glances)

    private val music = File("musica.mp3")

    private fun beats(perMinute: Int, phase: Long = 400_000) = Beats(60e6 / perMinute, phase.toDouble())

    private fun make(materials: List<Material>, song: Song? = null, choices: Choices = Choices(30 * s, VideoShape.HORIZONTAL)) =
        ReadyVideo.make(materials, song, choices, "0000", "Video")!!

    /** Quello che vale per ogni montaggio fatto così. */
    private fun check(p: VideoProject, length: Long, materials: List<Material>, shape: VideoShape) {
        assertEquals("durata", length, p.length)
        assertEquals("già a posto", p, Edits.fit(p))
        for ((i, c) in p.clips.withIndex()) {
            assertTrue("pezzo $i di ${c.length}", c.length >= ReadyVideo.LEAST)
            val m = materials.single { it.file == c.file }
            if (!c.still) {
                assertTrue("pezzo $i fuori dal file", c.start >= 0 && c.end <= m.length)
                if (m.length >= 2 * s) assertTrue("pezzo $i ai bordi", c.start >= ClipPick.EDGE && c.end <= m.length - ClipPick.EDGE)
            }
            c.transition?.let { t ->
                assertTrue("transizione troppo lunga", t.length <= Edits.longestTransition(p, i))
                assertEquals(TransitionKind.DISSOLVE, t.kind)
            }
            val track = c.framing ?: continue
            val source = if (ReadyVideo.needsBackdrop(m, shape)) shape.w.toFloat() / shape.h else m.aspect
            val geometry = PairGeometry(shape.w.toFloat() / shape.h)
            var time = c.start
            while (time <= c.end) {
                val f = track.at(time)
                // l'inquadratura chiesta è quella che si vede: non c'è un bordo che la costringa a ingrandire di più
                val window = geometry.window(PairRect.FULL, source, f, keepCenter = true)
                val width = minOf(1f, geometry.aspect / source)
                assertEquals("pezzo $i: zoom forzato a $time", width / f.zoom, window.right - window.left, 0.001f)
                assertTrue("pezzo $i fuori dai bordi", window.left >= -0.0001f && window.top >= -0.0001f && window.right <= 1.0001f && window.bottom <= 1.0001f)
                time += 100_000
            }
        }
    }

    private fun starts(p: VideoProject) = p.starts.drop(1)

    @Test fun theCutsAreOnTheBeat() {
        val all = List(20) { photo(it) }
        for (perMinute in listOf(70, 90, 120, 150, 180)) {
            val b = beats(perMinute)
            val p = make(all, Song(music, 200 * s, b)).project
            check(p, 30 * s, all, VideoShape.HORIZONTAL)
            for (cut in starts(p)) assertTrue("$perMinute: taglio a $cut fuori dal colpo", abs(b.near(cut, 0, 40 * s)!! - cut) <= 2)
        }
    }

    @Test fun withoutRhythmTheCutsAreEven() {
        val all = List(10) { photo(it) }
        val p = make(all, Song(music, 100 * s)).project
        check(p, 30 * s, all, VideoShape.HORIZONTAL)
        assertEquals(10, p.clips.size)
        assertTrue(p.clips.all { abs(it.length - 3 * s) <= 1 })
    }

    @Test fun onePhotoAlone() {
        val all = listOf(photo(1))
        for (length in ReadyVideo.LENGTHS) {
            val p = make(all, choices = Choices(length, VideoShape.VERTICAL)).project
            check(p, length, all, VideoShape.VERTICAL)
            assertTrue(p.clips.all { it.length <= 6 * s })
        }
    }

    @Test fun twoHundredPhotos() {
        val all = List(200) { photo(it) }
        for (length in ReadyVideo.LENGTHS) {
            val made = make(all, Song(music, 300 * s, beats(128)), Choices(length, VideoShape.SQUARE))
            check(made.project, length, all, VideoShape.SQUARE)
            val used = made.project.clips.map { it.file }.distinct().size
            assertEquals(200, used + made.left)
            assertEquals(File("foto0.jpg"), made.project.clips.first().file)
        }
    }

    @Test fun photosAndVideosTogether() {
        val all = listOf(photo(1), video(2), photo(3, 3f / 4), video(4, 3), video(5, 60), photo(6))
        for (length in ReadyVideo.LENGTHS) for (song in listOf(null, Song(music, 90 * s, beats(100)), Song(music, 90 * s))) {
            val p = make(all, song, Choices(length, VideoShape.HORIZONTAL)).project
            check(p, length, all, VideoShape.HORIZONTAL)
        }
    }

    @Test fun onlyShortVideosRepeat() {
        val all = listOf(video(1, 1), video(2, 2))
        for (length in ReadyVideo.LENGTHS) check(make(all, choices = Choices(length, VideoShape.HORIZONTAL)).project, length, all, VideoShape.HORIZONTAL)
    }

    @Test fun aVideoTooShortIsLeftAlone() {
        val all = listOf(video(1, 0), photo(2))
        assertTrue(make(all).project.clips.none { it.file == File("video1.mp4") })
        assertNull(ReadyVideo.make(listOf(video(1, 0)), null, Choices(30 * s, VideoShape.VERTICAL), "0000", "Video"))
    }

    @Test fun uprightPhotosInAWideVideoStayWhole() {
        val all = List(8) { photo(it, 3f / 4) }
        assertTrue(all.all { ReadyVideo.needsBackdrop(it, VideoShape.HORIZONTAL) })
        assertTrue(all.none { ReadyVideo.needsBackdrop(it, VideoShape.VERTICAL) })
        check(make(all).project, 30 * s, all, VideoShape.HORIZONTAL)
    }

    @Test fun anUprightVideoInAWideOneIsNotCut() {
        val all = listOf(video(1, 20, 9f / 16), video(2, 20, 4f / 3))
        val p = make(all).project
        assertTrue(p.clips.filter { it.file == File("video1.mp4") }.all { it.framing == null })
        assertTrue(p.clips.filter { it.file == File("video2.mp4") }.all { it.framing != null })
    }

    @Test fun musicMutesTheClipsAndFillsTheWholeVideo() {
        val all = listOf(video(1), video(2))
        val quiet = make(all).project
        assertTrue(quiet.clips.none { it.sound.muted })
        assertTrue(quiet.sounds.isEmpty())
        val b = beats(120, 250_000)
        // più corta: si ripete sul colpo; lunga un'ora: basta l'inizio
        for (song in listOf(Song(music, 7 * s, b), Song(music, 7 * s), Song(music, 3600 * s, b), Song(music, 30 * s))) {
            val p = make(all, song).project
            assertTrue(p.clips.all { it.sound.muted })
            var done = 0L
            for (x in p.sounds) {
                assertEquals("senza buchi", done, x.at)
                assertTrue(x.start >= 0 && x.end <= song.length && x.length > 0)
                assertTrue(!x.duck)
                done = x.until
            }
            assertEquals(p.length, done)
            // ripetendo, i colpi restano sulla stessa griglia
            if (song.beats != null) for (x in p.sounds.drop(1)) assertTrue(abs(b.near(x.at, 0, 40 * s)!! - x.at) <= 3)
        }
        // di un attimo non si ripete
        assertEquals(1, make(all, Song(music, s)).project.sounds.size)
    }

    @Test fun byDateOrAsChosen() {
        val all = listOf(photo(1, taken = 3000), photo(2, taken = 1000), photo(3, taken = 2000))
        val chosen = make(all, choices = Choices(15 * s, VideoShape.HORIZONTAL)).project.clips.take(3).map { it.file.name }
        val dated = make(all, choices = Choices(15 * s, VideoShape.HORIZONTAL, byDate = true)).project.clips.take(3).map { it.file.name }
        assertEquals(listOf("foto1.jpg", "foto2.jpg", "foto3.jpg"), chosen)
        assertEquals(listOf("foto2.jpg", "foto3.jpg", "foto1.jpg"), dated)
    }

    @Test fun theSameNumberGivesTheSameVideo() {
        val all = List(12) { photo(it) } + video(20, 40) + video(21, 40)
        val song = Song(music, 45 * s, beats(110))
        fun made(n: Int) = make(all, song, Choices(30 * s, VideoShape.VERTICAL, "Vacanze", variant = n)).project
        for (n in 0..3) assertEquals(made(n), made(n))
        assertNotEquals(made(0).clips, made(1).clips)
        assertNotEquals(made(1).clips, made(2).clips)
        for (n in 0..30) check(made(n), 30 * s, all, VideoShape.VERTICAL)
    }

    @Test fun theTitleIsAtTheStart() {
        val p = make(listOf(photo(1)), choices = Choices(15 * s, VideoShape.VERTICAL, "  Al mare ")).project
        assertEquals("Al mare", p.titles.single().text)
        assertEquals(0L, p.titles.single().start)
        assertEquals(3 * s, p.titles.single().end)
        assertTrue(make(listOf(photo(1)), choices = Choices(15 * s, VideoShape.VERTICAL, "  ")).project.titles.isEmpty())
    }

    @Test fun itFadesOutAtTheEnd() {
        val song = Song(music, 50 * s, beats(90))
        val p = make(listOf(photo(1), video(2)), song).project
        assertEquals(s, p.fadeOut)
        assertEquals(0L, p.fadeIn)
        // la musica la porta giù il video: non sfuma una seconda volta per conto suo
        assertTrue(p.sounds.all { it.fadeOut == 0L })
        assertEquals(listOf(CasadocFormat.EDITING), ProjectNeeds.of(p))
        val short = make(listOf(photo(1)), choices = Choices(2 * s, VideoShape.VERTICAL)).project
        assertEquals(short.length / 4, short.fadeOut)
    }

    @Test fun itIsAnOrdinaryProject() {
        val p = make(listOf(photo(1), video(2)), Song(music, 50 * s, beats(90)), Choices(15 * s, VideoShape.SQUARE, "Titolo")).project
        val folder = File.createTempFile("ready", "").apply { delete(); mkdirs() }
        try {
            val store = VideoProjects(folder, { 0 })
            store.save(p.copy(id = "abcd"))
            assertEquals(p.copy(id = "abcd"), store.load("abcd"))
            assertNotNull(store.load("abcd"))
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test fun theProposedLengthAndShape() {
        assertEquals(15 * s, ReadyVideo.usualLength(listOf(photo(1), photo(2))))
        assertEquals(60 * s, ReadyVideo.usualLength(List(24) { photo(it) }))
        assertEquals(120 * s, ReadyVideo.usualLength(List(200) { photo(it) }))
        assertEquals(VideoShape.VERTICAL, ReadyVideo.usualShape(listOf(photo(1, 3f / 4), photo(2, 3f / 4), photo(3))))
        assertEquals(VideoShape.HORIZONTAL, ReadyVideo.usualShape(listOf(photo(1), video(2), photo(3, 3f / 4))))
        assertEquals(VideoShape.SQUARE, ReadyVideo.usualShape(listOf(photo(1, 1f))))
    }
}
