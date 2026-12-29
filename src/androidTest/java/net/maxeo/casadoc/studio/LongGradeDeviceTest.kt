package net.maxeo.casadoc.studio

import androidx.test.ext.junit.runners.AndroidJUnit4
import net.maxeo.casadoc.photoedit.Light
import net.maxeo.casadoc.photoedit.Trick
import net.maxeo.casadoc.photoedit.Filter
import net.maxeo.casadoc.retouch.Mood
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.Graded
import org.junit.Test
import org.junit.runner.RunWith

/** Le misure di [LongExportDeviceTest] col colore e con uno stile. */
@RunWith(AndroidJUnit4::class)
class LongGradeDeviceTest {
    private val measures = LongExportDeviceTest()
    private val grade = Effect(EffectKind.GRADE, 0, 30_000_000, grade = listOf(Graded(Light(.2f, .2f)), Graded(Filter(Mood.CINEMA))))

    @Test fun graded() = measures.measure("lungo-colore", grade)

    @Test fun gradedAndDrawn() = measures.measure("lungo-colore-matita", grade, Effect(EffectKind.STYLE, 0, 30_000_000, style = Trick.SKETCH))
}
