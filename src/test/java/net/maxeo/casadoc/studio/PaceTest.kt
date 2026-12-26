package net.maxeo.casadoc.studio

import org.junit.Assert.assertEquals
import org.junit.Test

class PaceTest {
    private var now = 0L
    private var time = 0L

    /** Per [ms] millisecondi un fotogramma ogni [every], e ognuno porta avanti il video di [step] millisecondi. */
    private fun Pace.run(ms: Long, every: Long, moving: Int, step: Long = every) {
        val end = now + ms
        while (now < end) {
            drawn(now, time * 1000, minOf(moving, budget))
            now += every
            time += step
        }
    }

    @Test fun chiCeLaFaSiMuoveTutto() {
        val p = Pace()
        p.run(10_000, 33, 5)
        assertEquals(Int.MAX_VALUE, p.budget)
        // un video a pochi fotogrammi al secondo non è un telefono lento
        val slow = Pace()
        slow.run(10_000, 100, 5)
        assertEquals(Int.MAX_VALUE, slow.budget)
    }

    @Test fun pocoAllaVoltaEMaiLUltimo() {
        val p = Pace()
        p.run(1_500, 66, 5, 33)
        assertEquals(Int.MAX_VALUE, p.budget)
        p.run(500, 66, 5, 33)
        assertEquals(2, p.budget)
        p.run(20_000, 66, 5, 33)
        assertEquals(1, p.budget)
    }

    /** Anche un telefono che ci mette due secondi a fotogramma. */
    @Test fun lentissimo() {
        val p = Pace()
        p.run(12_000, 2_000, 5, 33)
        assertEquals(1, p.budget)
    }

    /** Il video tiene il tempo, ma saltando fotogrammi. */
    @Test fun aScatti() {
        val p = Pace()
        p.run(330, 33, 5)
        p.run(4_000, 132, 5)
        assertEquals(1, p.budget)
    }

    @Test fun laPausaNonConta() {
        val p = Pace()
        repeat(20) {
            p.run(1_200, 33, 5)
            now += 5_000
            p.rest()
        }
        assertEquals(Int.MAX_VALUE, p.budget)
    }

    @Test fun unoSoloNonSiFermaMai() {
        val p = Pace()
        p.run(20_000, 300, 1, 33)
        assertEquals(Int.MAX_VALUE, p.budget)
        p.limit(0)
        assertEquals(1, p.budget)
    }
}
