package net.maxeo.casadoc.studio

import org.junit.Assert.assertEquals
import org.junit.Test

/** Un fotogramma può avere ancora l'immagine di quello prima: le zone nascoste si coprono in tutti e due i posti. */
class StaleFramesTest {
    @Test fun bothPlacesAreCovered() {
        assertEquals(listOf(100L, 200L), StaleFrames.times(100, 200))
        // anche coi fotogrammi radi
        assertEquals(listOf(0L, 3_000_000L), StaleFrames.times(0, 3_000_000))
        // il primo, e tornando indietro
        for (before in listOf(null, StaleFrames.NONE, 200L, 300L)) assertEquals(listOf(200L), StaleFrames.times(before, 200))
    }

    @Test fun aFastTakeAlsoCoversTheFramesItSkips() {
        assertEquals(listOf(0L, 100L, 200L, 300L, 400L), StaleFrames.passed(listOf(0, 400), 4f))
        assertEquals(listOf(0L, 40L), StaleFrames.passed(listOf(0, 40), 1f))
        assertEquals(listOf(400L), StaleFrames.passed(listOf(400), 4f))
    }
}
