package net.maxeo.casadoc.camera

import org.junit.Assert.*
import org.junit.Test

class TakeClockTest {
    private val ms = 1_000_000L

    @Test fun ilTempoSiFermaInPausaERiprendeDaLi() {
        val clock = TakeClock(1_000)
        assertEquals(4_000, clock.elapsed(5_000))
        assertTrue(clock.pause(6_000))
        assertFalse(clock.pause(7_000))
        assertEquals(5_000, clock.elapsed(60_000))
        assertTrue(clock.resume(60_000))
        assertFalse(clock.resume(61_000))
        assertEquals(7_000, clock.elapsed(62_000))
    }

    @Test fun nelFilmatoLaPausaSparisceTranneIlMargineDelRegistratore() {
        val pauses = Pauses()
        assertEquals(500 * ms, pauses.recorded(500 * ms))
        pauses.pause(1_000 * ms)
        assertEquals(1_000 * ms, pauses.recorded(1_700 * ms))
        pauses.resume(3_030 * ms)
        assertEquals(1_000 * ms, pauses.recorded(2_000 * ms))
        assertEquals(900 * ms, pauses.recorded(900 * ms))
        assertEquals(2_000 * ms, pauses.recorded(4_000 * ms))
        pauses.pause(5_000 * ms)
        pauses.resume(5_130 * ms)
        assertEquals(3_900 * ms, pauses.recorded(6_000 * ms))
    }

    @Test fun unaPausaPiuCortaDelMargineNonAllungaIlFilmato() {
        val pauses = Pauses()
        pauses.pause(1_000 * ms)
        pauses.resume(1_010 * ms)
        assertEquals(2_000 * ms, pauses.recorded(2_000 * ms))
    }
}
