package net.maxeo.casadoc.media

import net.maxeo.casadoc.audio.Stretch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedScaleTest {
    private val all = listOf(SpeedScale.VOICE, SpeedScale.SOUND, SpeedScale.VIDEO)

    @Test fun `ogni lettore ha i suoi estremi e i passi sono di 0,05 fino a due e poi di un quarto`() {
        assertEquals(listOf(0.75f to 5f, 0.25f to 5f, 0.25f to 3f), all.map { it.stops.first() to it.stops.last() })
        for (scale in all) for ((a, b) in scale.stops.zipWithNext()) assertEquals(if (a < 2) 0.05f else 0.25f, b - a, 0.0001f)
        assertTrue(all.all { 1.35f in it.stops && 2f in it.stops && 2.25f in it.stops })
    }

    @Test fun `i valori sono puliti, senza code di decimali`() {
        for (scale in all) for (x in scale.stops) assertTrue("$x", x.toString().substringAfter('.').length <= 2)
    }

    @Test fun `meno e più fanno un passo del cursore e si fermano agli estremi`() {
        val s = SpeedScale.VOICE
        assertEquals(1.05f, s.next(1f, 1))
        assertEquals(0.95f, s.next(1f, -1))
        assertEquals(2.25f, s.next(2f, 1))
        assertEquals(1.95f, s.next(2f, -1))
        assertEquals(5f, s.next(5f, 1))
        assertEquals(0.75f, s.next(0.75f, -1))
    }

    @Test fun `una velocità fuori dai passi si appoggia alla più vicina`() {
        assertEquals(2f, SpeedScale.VIDEO.stops[SpeedScale.VIDEO.indexOf(2.1f)])
        assertEquals(3f, SpeedScale.VIDEO.stops[SpeedScale.VIDEO.indexOf(8f)])
    }

    @Test fun `fra mezza velocità e il doppio c'è più di metà del cursore`() {
        for (s in all) {
            val part = (s.indexOf(2f) - s.indexOf(maxOf(0.5f, s.stops.first()))).toFloat() / s.stops.lastIndex
            assertTrue("$part", part > 0.6f)
        }
    }

    @Test fun `le velocità pronte finiscono con la massima`() {
        assertEquals(listOf(1f, 1.25f, 1.5f, 2f, 3f, 5f), SpeedScale.VOICE.ready)
        assertEquals(listOf(1f, 1.25f, 1.5f, 2f, 3f), SpeedScale.VIDEO.ready)
        for (s in all) assertTrue(s.stops.containsAll(s.ready))
    }

    @Test fun `oltre quattro ci pensa l'app, a ogni passo`() {
        for (x in SpeedScale.VOICE.stops) {
            assertEquals(x, Stretch.engine(x) * Stretch.rest(x), 0.001f)
            assertEquals(x > 4, Stretch.rest(x) > 1)
        }
    }
}
