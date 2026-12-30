package net.maxeo.casadoc.camera

import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.photoedit.Filter
import net.maxeo.casadoc.retouch.Mood
import net.maxeo.casadoc.video.EffectColors
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.Grade
import net.maxeo.casadoc.video.Graded
import net.maxeo.casadoc.video.ProjectNeeds
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.Random
import kotlin.math.abs
import kotlin.math.roundToInt

class CameraFilterTest {
    private val cinema = CameraFilter(Mood.CINEMA).copy(strength = .6f)

    @Test fun siScriveESiRilegge() {
        for (f in EffectKind.CAMERA.map { CameraFilter(it) } + Mood.entries.map { CameraFilter(it) } + cinema) assertEquals(f, CameraFilter.decode(f.encode()))
        assertEquals("quello che si teneva prima", CameraFilter(EffectKind.SEPIA), CameraFilter.decode("SEPIA"))
        assertNull(CameraFilter.decode("GRADE"))
        assertNull(CameraFilter.decode("boh/CINEMA/1"))
    }

    @Test fun nelProgettoERegolabileESiToglie() {
        val effect = cinema.effect(10, 20)
        assertEquals(listOf(Graded(Filter(Mood.CINEMA), .6f)), effect.grade)
        assertEquals(1f, effect.amount)
        assertEquals(.3f, CameraFilter(EffectKind.SEPIA, strength = .3f).effect(0, 1).amount)
        val clips = recordedClips(File("a.mp4"), 5_000_000, 1, 0, cinema, net.maxeo.casadoc.video.PairLook(), null, emptyList())
        val project = VideoProject("p", "p", clips)
        assertNull("col filtro non è più la ripresa com'è", project.asRecorded)
        assertEquals(File("a.mp4"), project.copy(clips = clips.map { it.copy(effects = emptyList()) }).asRecorded)
        assertEquals(listOf(CasadocFormat.EDITING), ProjectNeeds.of(project))
        assertEquals(project, VideoProjects.read(VideoProjects.write(project)))
    }

    @Test fun unEffettoDiSempreNonChiedeUnaVersioneNuova() {
        val clips = recordedClips(File("a.mp4"), 5_000_000, 1, 0, CameraFilter(EffectKind.FILM), net.maxeo.casadoc.video.PairLook(), null, emptyList())
        assertTrue(ProjectNeeds.of(VideoProject("p", "p", clips)).isEmpty())
    }

    @Test fun aIntensitaZeroNonCeNiente() {
        val none = CameraFilter(Mood.NOIR).copy(strength = 0f)
        assertFalse(none.visible)
        assertTrue(recordedClips(File("a.mp4"), 5_000_000, 1, 0, none, net.maxeo.casadoc.video.PairLook(), null, emptyList()).single().effects.isEmpty())
        assertArrayEquals(EffectColors.matrix(EffectKind.BLUR), none.matrix(), 1e-4f)
    }

    /** I conti con gli interi della foto contro quelli dell'editor di foto. */
    @Test fun laTabellaFaGliStessiColoriDellEditor() {
        val random = Random(7)
        for (mood in Mood.entries) for (strength in listOf(1f, .4f)) {
            val grade = CameraFilter(mood).copy(strength = strength).grade
            val before = IntArray(20_000) { random.nextInt() or (0xff shl 24) }.also { it[0] = -1; it[1] = 0xff shl 24 }
            val after = before.copyOf().also { ColorTable(Grade.cube(grade), Grade.side(grade)).apply(it) }
            val chain = Grade.chain(grade)
            val v = FloatArray(3)
            for ((i, p) in before.withIndex()) {
                for (c in 0..2) v[c] = (p shr 16 - c * 8 and 255) / 255f
                chain(v)
                for (c in 0..2) assertTrue("$mood $strength %08x".format(p), abs((v[c] * 255).roundToInt() - (after[i] shr 16 - c * 8 and 255)) <= 1)
                assertEquals(255, after[i] ushr 24)
            }
        }
    }

    /** Dal vivo, dove lo shader non c'è: sui colori spenti di una foto vera la matrice deve somigliare al filtro. */
    @Test fun laMatriceSomigliaAlFiltro() {
        for (mood in Mood.entries) {
            val m = CameraFilter(mood).matrix()
            var sum = 0.0
            var bare = 0.0
            var n = 0
            for (r in 0..10) for (g in 0..10) for (b in 0..10) {
                val c = floatArrayOf(r / 10f, g / 10f, b / 10f)
                if (c.max() - c.min() > .35f) continue
                val wanted = mood.apply(c.copyOf())
                for (k in 0..2) {
                    val got = (m[k * 5] * c[0] + m[k * 5 + 1] * c[1] + m[k * 5 + 2] * c[2] + m[k * 5 + 4] / 255).coerceIn(0f, 1f)
                    sum += abs(got - wanted[k]) * 255
                    bare += abs(c[k] - wanted[k]) * 255
                    n++
                }
            }
            println("$mood: matrice ${sum / n}, senza filtro ${bare / n}")
            assertTrue("$mood ${sum / n}", sum / n < 14)
            assertTrue("$mood: meglio di niente", sum < bare)
        }
    }
}
