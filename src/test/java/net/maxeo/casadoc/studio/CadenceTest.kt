package net.maxeo.casadoc.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CadenceTest {
    /** Gli istanti di [n] fotogrammi dal numero [from], arrotondati a [grain] µs come fanno i file. */
    private fun part(fps: Double, from: Int, n: Int = 64, grain: Long = 1) = List(n) { ((from + it) * 1e6 / fps).toLong() / grain * grain }

    private fun steady(fps: Double, grain: Long = 1): Cadence {
        val frames = (fps * 60).toInt()
        return Cadence.of(listOf(part(fps, 0, grain = grain), part(fps, frames / 2, grain = grain), part(fps, frames - 64, grain = grain)), frames.toLong(), (frames * 1e6 / fps).toLong())
    }

    @Test fun ritmoFissoAncheColTempoAlMillesimo() {
        for (fps in listOf(23.976, 24.0, 25.0, 29.97, 30.0, 50.0, 59.94, 60.0, 119.88)) for (grain in listOf(1L, 1000L)) {
            val c = steady(fps, grain)
            assertFalse("$fps a $grain", c.variable)
            // abbastanza per distinguere 29,97 da 30
            assertEquals("$fps a $grain", fps, c.fps, fps * .0005)
        }
    }

    @Test fun gliScartiDelTelefonoNonSonoFrequenzaVariabile() {
        val shaken = part(30.0, 0).mapIndexed { i, t -> t + if (i % 3 == 1) 4_000 else 0 }
        assertFalse(Cadence.of(listOf(shaken), 64, 2_133_333).variable)
    }

    @Test fun fotogrammiSaltatiORitmoCheCambia() {
        val skipped = part(30.0, 0).filterIndexed { i, _ -> i !in 30..33 }
        assertTrue(Cadence.of(listOf(skipped), 60, 2_133_333).variable)
        // da 30 a 15 a metà del video: ogni tratto è regolare
        val c = Cadence.of(listOf(part(30.0, 0), part(15.0, 450)), 1350, 60_000_000)
        assertTrue(c.variable)
        assertEquals(22.5, c.fps, .001)
        // il cambio è dove non si è guardato: lo dicono i fotogrammi in tutto
        assertTrue(Cadence.of(listOf(part(30.0, 0), part(30.0, 1700)), 1500, 60_000_000).variable)
    }

    @Test fun videoCortissimiOSenzaTempi() {
        assertEquals(Cadence(0.0, false), Cadence.of(emptyList(), 0, 1_000_000))
        assertEquals(Cadence(25.0, false), Cadence.of(listOf(listOf(0L)), 25, 1_000_000))
        // l'ultimo fotogramma senza durata: resta un ritmo fisso
        assertFalse(Cadence.of(listOf(part(30.0, 0, 30)), 30, 966_667).variable)
        assertEquals(30.0, Cadence.of(listOf(part(30.0, 0, 30)), 30, 966_667).fps, .01)
    }
}
