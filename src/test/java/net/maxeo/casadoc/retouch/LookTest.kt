package net.maxeo.casadoc.retouch

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LookTest {
    private fun of(r: Int, g: Int, b: Int, a: Int = 255) = r or (g shl 8) or (b shl 16) or (a shl 24)
    private fun Int.parts() = listOf(this and 255, this shr 8 and 255, this shr 16 and 255, this ushr 24)
    private fun Look.on(p: Int) = IntArray(1).also { LookTable(this).apply(intArrayOf(p), it) }[0].parts()

    @Test fun neutralChangesNothing() {
        val all = IntArray(4096) { of(it % 256, it / 16, 255 - it % 256, it % 256) }
        assertArrayEquals(all, IntArray(4096).also { LookTable(Look()).apply(all, it) })
        // e appena mossi i valori, si muovono appena
        val near = IntArray(4096).also { LookTable(Look(0.001f, 0.001f, 0.001f, 0.001f)).apply(all, it) }
        for (i in all.indices) all[i].parts().zip(near[i].parts()).forEach { (a, b) -> assertTrue(kotlin.math.abs(a - b) <= 1) }
    }

    @Test fun blackWhiteAndTransparencyStay() {
        for (v in listOf(-1f, -0.4f, 0.4f, 1f)) {
            assertEquals(listOf(0, 0, 0, 9), Look(light = v, saturation = v).on(of(0, 0, 0, 9)))
            assertEquals(listOf(255, 255, 255, 80), Look(light = v, saturation = v).on(of(255, 255, 255, 80)))
        }
        assertEquals(listOf(255, 255, 255, 255), Look(contrast = 1f).on(of(255, 255, 255)))
    }

    @Test fun eachOneDoesItsJob() {
        assertTrue(Look(light = 0.5f).on(of(100, 100, 100))[0] > 130)
        assertTrue(Look(light = -0.5f).on(of(100, 100, 100))[0] < 75)
        assertTrue(Look(contrast = 1f).on(of(60, 60, 60))[0] < 50)
        assertTrue(Look(contrast = 1f).on(of(200, 200, 200))[0] > 210)
        assertTrue(Look(contrast = -1f).on(of(20, 20, 20))[0] > 70)
        val (r, g, b) = Look(saturation = -1f).on(of(200, 50, 90))
        assertTrue(r == g && g == b)
        assertTrue(Look(saturation = 0.5f).on(of(200, 50, 90)).let { it[0] > 200 && it[1] < 50 })
        // un grigio non prende colore saturando, e lo prende scaldando
        assertEquals(1, Look(saturation = 1f).on(of(120, 120, 120)).take(3).distinct().size)
        assertTrue(Look(warmth = 1f).on(of(120, 120, 120)).let { it[0] > it[1] && it[1] > it[2] })
        assertTrue(Look(warmth = -1f).on(of(120, 120, 120)).let { it[0] < it[1] && it[1] < it[2] })
    }

    @Test fun neverGoesBackwards() {
        for (look in listOf(Look(contrast = 1f), Look(contrast = -1f), Look(light = 1f, contrast = 1f, warmth = 1f), Look(light = -1f, warmth = -1f))) {
            val greys = (0..255).map { look.on(of(it, it, it)) }
            for (c in 0..2) assertTrue(greys.zipWithNext().all { (a, b) -> b[c] >= a[c] })
        }
    }
}
