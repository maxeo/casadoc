package net.maxeo.casadoc.retouch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MoodTest {
    private fun table(look: Look, vararg p: Int) = IntArray(p.size).also { LookTable(look).apply(p, it) }

    @Test fun `ogni filtro cambia i colori e li tiene in ordine`() {
        for (m in Mood.entries) {
            val grays = IntArray(18) { it * 15 * 0x10101 or (255 shl 24) }
            val out = table(Look(mood = m), *grays)
            assertTrue("$m", out.any { c -> c !in grays } || m == Mood.MONO || m == Mood.VIVID)
            // più chiaro resta più chiaro
            val light = out.map { (it and 255) * 3 + (it shr 8 and 255) * 6 + (it shr 16 and 255) }
            for (i in 1 until light.size) assertTrue("$m $i", light[i] >= light[i - 1] - 10)
        }
    }

    @Test fun `il bianco e nero non ha colori e la forza sfuma`() {
        val red = 220 or (40 shl 8) or (30 shl 16) or (255 shl 24)
        val full = table(Look(mood = Mood.MONO), red)[0]
        assertEquals(full and 255, full shr 8 and 255)
        assertEquals(full and 255, full shr 16 and 255)
        assertEquals(red, table(Look(mood = Mood.MONO, strength = 0f), red)[0])
        val half = table(Look(mood = Mood.MONO, strength = 0.5f), red)[0] and 255
        assertTrue("$half", kotlin.math.abs(half - (220 + (full and 255)) / 2) <= 1)
        assertTrue(Look(mood = Mood.MONO, strength = 0f).neutral)
        assertTrue(!Look(mood = Mood.MONO).neutral)
    }

    @Test fun `la trasparenza non cambia`() = assertEquals(77, table(Look(mood = Mood.CINEMA), 0x10203 or (77 shl 24))[0] ushr 24)
}
