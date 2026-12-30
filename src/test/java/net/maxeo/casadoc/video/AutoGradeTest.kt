package net.maxeo.casadoc.video

import net.maxeo.casadoc.photoedit.Filter
import net.maxeo.casadoc.photoedit.Light
import net.maxeo.casadoc.retouch.Mood
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoGradeTest {
    private val light = Light(light = .4f, contrast = .1f)
    private val filter = Graded(Filter(Mood.entries.first()), .5f)
    private fun grade(start: Long, end: Long, vararg g: Graded) = Effect(EffectKind.GRADE, start, end, grade = g.toList())

    @Test fun aBarePieceGetsOneLightForAllOfIt() =
        assertEquals(listOf(grade(100, 900, Graded(light))), AutoGrade.improved(emptyList(), 100, 900, light))

    @Test fun theColorAlreadyThereStays() {
        val blur = Effect(EffectKind.BLUR, 0, 50)
        val after = AutoGrade.improved(listOf(blur, grade(200, 400, filter)), 100, 900, light)
        assertEquals(listOf(blur, grade(200, 400, filter, Graded(light)), grade(100, 200, Graded(light)), grade(400, 900, Graded(light))), after)
    }

    @Test fun saturationAndWarmthChosenByHandStay() {
        val after = AutoGrade.improved(listOf(grade(0, 100, Graded(Light(saturation = .3f, warmth = -.2f), .8f), filter)), 0, 100, light)
        assertEquals(listOf(grade(0, 100, Graded(light.copy(saturation = .3f, warmth = -.2f), .8f), filter)), after)
    }

    @Test fun aLightSetByHandIsSeen() {
        assertFalse(AutoGrade.toned(listOf(grade(0, 100, filter, Graded(Light(saturation = .3f))))))
        assertFalse(AutoGrade.toned(listOf(grade(0, 100, Graded(light, 0f)))))
        assertTrue(AutoGrade.toned(listOf(grade(0, 100, Graded(Light(shadows = .2f))))))
    }
}
