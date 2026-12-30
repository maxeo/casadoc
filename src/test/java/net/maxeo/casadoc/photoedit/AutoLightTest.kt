package net.maxeo.casadoc.photoedit

import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoLightTest {
    private fun gray(v: Int) = 0xff000000.toInt() or (v shl 16) or (v shl 8) or v
    private fun color(r: Int, g: Int, b: Int) = 0xff000000.toInt() or (r shl 16) or (g shl 8) or b

    /** Cento punti per ogni coppia «quanti su cento» e tono; fra un tono e il suo vicino si sfuma, come in una foto. */
    private fun picture(vararg tones: Pair<Int, IntRange>) = tones.flatMap { (part, range) ->
        List(part * 100) { gray(range.first + (range.last - range.first) * it / (part * 100 - 1)) }
    }.toIntArray()

    private fun lit(p: IntArray, a: Light): IntArray {
        val steps = checkNotNull(ColorSteps.of(a))
        return IntArray(p.size) { i ->
            val v = (p[i] and 255) / 255f
            gray((steps.apply(floatArrayOf(v, v, v))[0] * 255).roundToInt())
        }
    }

    private fun middle(p: IntArray) = p.map { it and 255 }.sorted()[p.size / 2]

    private val good = picture(15 to 5..70, 55 to 70..180, 30 to 180..252)
    private val dark = picture(50 to 0..50, 45 to 50..110, 5 to 110..130)
    private val backlit = picture(50 to 5..55, 20 to 55..120, 30 to 190..255)

    @Test fun aGoodPhotoIsLeftAlone() = assertNull(AutoLight.of(good))

    @Test fun aDarkPhotoGetsLighterWithoutBurning() {
        val a = checkNotNull(AutoLight.of(dark))
        assertTrue(a.light > .3f)
        val after = lit(dark, a)
        assertTrue(middle(after) > middle(dark) + 25)
        assertTrue(after.none { (it and 255) >= 254 })
        assertEquals(0f, a.saturation)
        assertEquals(0f, a.warmth)
    }

    @Test fun backlightOpensTheShadows() {
        val a = checkNotNull(AutoLight.of(backlit))
        assertTrue(a.shadows > .5f && a.highlights < 0f)
        val after = lit(backlit, a)
        // il soggetto si vede di più, il cielo non sparisce nel bianco
        assertTrue(after.sortedBy { it and 255 }[after.size / 4].and(255) > backlit.sortedBy { it and 255 }[backlit.size / 4].and(255) + 20)
        assertTrue(after.count { (it and 255) >= 254 } <= backlit.count { (it and 255) >= 254 } + after.size / 200)
    }

    @Test fun snowAndFogStayWhite() {
        assertNull(AutoLight.of(picture(10 to 60..150, 90 to 200..250)))
        assertNull(AutoLight.of(picture(100 to 215..252)))
    }

    @Test fun nightsStayDark() {
        // coi lampioni
        assertNull(AutoLight.of(picture(97 to 8..40, 3 to 200..255)))
        // fredda, senza luci forti
        assertNull(AutoLight.of(IntArray(1000) { color(10 + it % 40, 20 + it % 60, 40 + it % 90) }))
        // quasi nera
        assertNull(AutoLight.of(picture(100 to 0..20)))
    }

    @Test fun silhouettesStayBlack() = assertNull(AutoLight.of(picture(40 to 0..10, 30 to 90..160, 30 to 160..240)))

    @Test fun greySnowAndFlatPicturesGetAHand() {
        assertNotNull(AutoLight.of(picture(10 to 70..140, 90 to 150..180)))
        assertTrue(checkNotNull(AutoLight.of(picture(100 to 70..200))).contrast > 0f)
    }

    @Test fun samePictureSameResult() {
        assertEquals(AutoLight.of(dark), AutoLight.of(dark.copyOf()))
        assertEquals(AutoLight.of(dark), AutoLight.of(AutoLight.Tones().apply { add(dark); add(dark) }))
    }

    @Test fun transparentPointsDoNotCount() = assertNull(AutoLight.of(good + IntArray(good.size * 3)))

    @Test fun nothingToLookAt() = assertNull(AutoLight.of(IntArray(0)))
}
