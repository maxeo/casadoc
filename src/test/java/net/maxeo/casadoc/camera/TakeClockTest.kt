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

    @Test fun unToccoSuPausaAspettaCheLaSecondaFinisca() {
        for (busy in listOf(Second.STARTING, Second.STOPPING)) for (on in listOf(true, false)) for (then in listOf(Second.ON, Second.OFF, Second.GONE)) {
            val wish = PauseWish()
            wish.ask(on)
            repeat(3) { assertNull(wish.take(!on, busy, true, true)) }
            assertEquals(on, wish.take(!on, then, true, true))
            // una volta sola
            assertNull(wish.take(!on, then, true, true))
        }
    }

    @Test fun suPausaValeLUltimoTocco() {
        val wish = PauseWish()
        wish.ask(true)
        assertNull(wish.take(false, Second.STOPPING, true, true))
        wish.ask(false)
        assertNull(wish.take(false, Second.STOPPING, true, true))
        assertNull(wish.take(false, Second.OFF, true, true))
        wish.ask(true)
        wish.ask(false)
        wish.ask(true)
        assertEquals(true, wish.take(false, Second.OFF, true, true))
        // è già così: non resta in sospeso per dopo
        wish.ask(true)
        assertNull(wish.take(true, Second.OFF, true, true))
        assertNull(wish.take(false, Second.OFF, true, true))
    }

    @Test fun finitaLaRipresaNonRestaNienteInSospeso() {
        val wish = PauseWish()
        wish.ask(true)
        assertNull(wish.take(false, Second.STOPPING, true, true))
        wish.forget()
        assertNull(wish.take(false, Second.ON, true, true))
    }

    @Test fun siFermaSoloUnFilmatoGiaCominciato() {
        val wish = PauseWish()
        wish.ask(true)
        assertNull(wish.take(false, Second.OFF, false, false))
        assertNull(wish.take(false, Second.ON, true, false))
        assertEquals(true, wish.take(false, Second.ON, true, true))
        wish.ask(true)
        assertEquals(true, wish.take(false, Second.GONE, true, false))
        // riprendere si può sempre
        wish.ask(false)
        assertEquals(false, wish.take(true, Second.ON, true, false))
    }
}
