package net.maxeo.casadoc.studio

import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.Fades
import net.maxeo.casadoc.video.Overlay
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.Title
import net.maxeo.casadoc.video.Transition
import net.maxeo.casadoc.video.TransitionKind
import net.maxeo.casadoc.video.VideoProject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FromHereTest {
    private val s = 1_000_000L
    private val project = VideoProject("p", "p", listOf(Clip("a", File("a"), s, 9 * s, speed = 2f), Clip("b", File("b"), 0, 10 * s, transition = Transition(TransitionKind.DISSOLVE, s)), Clip("c", File("c"), 0, 6 * s)),
        titles = listOf(Title("t", "ciao", 2 * s, 7 * s), Title("u", "prima", 0, s)), sounds = listOf(Sound("m", File("m"), s, 3 * s, 18 * s, fadeIn = s, fadeOut = 2 * s), Sound("n", File("n"), 18 * s, 0, s)),
        overlays = listOf(Overlay("o", File("o"), 5 * s, 2 * s, 8 * s, speed = 1.5f)), fadeIn = s, fadeOut = s)

    @Test fun theMusicGoesOnFromWhereItWas() {
        val r = project.from(7 * s)
        assertEquals(7 * s, r.from)
        val m = r.project.sounds.first()
        assertEquals("sei secondi dopo il suo inizio", listOf(0L, 9 * s, 18 * s), listOf(m.at, m.start, m.end))
        assertEquals(0L to 2 * s, m.fadeIn to m.fadeOut)
        assertEquals(11 * s, r.project.sounds[1].at)
        // una che comincia col montaggio, tagliando, ripartirebbe da capo
        val early = project.copy(sounds = listOf(project.sounds[0].copy(at = 0)))
        assertEquals(3 * s to 10 * s, Edits.delete(early, 0, 7 * s)!!.sounds[0].start to early.from(7 * s).project.sounds[0].start)
    }

    /** Ogni istante che resta è lo stesso di prima: stesso file, stesso punto. */
    @Test fun everythingElseStaysOnItsPicture() {
        for (at in listOf(3 * s, 5 * s, 7 * s, 9 * s, 13 * s + 7, 14 * s)) {
            val r = project.from(at)
            val now = r.project
            assertTrue("$at", r.from <= at)
            assertEquals("$at", project.length - r.from, now.length)
            for (t in at until project.length - 1 step 370_001) {
                val (i, j) = Edits.clipAt(project, t) to Edits.clipAt(now, t - r.from)
                assertEquals(project.clips[i].id, now.clips[j].id)
                assertEquals(Edits.fileTime(project, i, t).toDouble(), Edits.fileTime(now, j, t - r.from).toDouble(), 4.0)
                for (m in project.sounds.filter { t in it.at until it.until }) now.sounds.first { it.id == m.id }.let { assertEquals(m.fileAt(t - m.at), it.fileAt(t - r.from - it.at)) }
                for (o in project.overlays.filter { t >= it.at && t < it.until - 10 }) now.overlays.first { it.id == o.id }.let { assertEquals(o.fileAt(t - o.at).toDouble(), it.fileAt(t - r.from - it.at).toDouble(), 6.0) }
                fun level(p: VideoProject, x: Long) = Fades.fit(p.length, p.fadeIn, p.fadeOut).let { (a, b) -> Fades.level(x, p.length, a, b) }
                assertEquals(level(project, t), level(now, t - r.from), .001f)
            }
        }
    }

    @Test fun insideAFadeItStartsFromItsBeginning() {
        assertSame(project, project.from(0).project)
        assertEquals("dentro la dissolvenza dal nero", 0L, project.from(s / 2).from)
        assertEquals("dentro il passaggio fra a e b", 3 * s + s / 2, project.from(4 * s).from)
        assertEquals("dentro la fine della musica", 14 * s, project.from(15 * s).from)
        assertEquals("mai oltre la dissolvenza finale", project.length - s, project.from(project.length).from)
        assertEquals(listOf("t"), project.from(3 * s).project.titles.map { it.id })
    }
}
