package net.maxeo.casadoc.media

import org.junit.Assert.assertEquals
import org.junit.Test

class HoldSpeedTest {
    @Test fun `parte da due e cambia trascinando`() {
        assertEquals(2f, HoldSpeed.at(0f))
        assertEquals(2f, HoldSpeed.at(-13f))
        assertEquals(2.1f, HoldSpeed.at(28f))
        assertEquals(1f, HoldSpeed.at(-28f * 5))
        assertEquals(0.25f, HoldSpeed.at(-28f * 8))
        assertEquals(-1f, HoldSpeed.at(-28f * 9))
    }

    @Test fun `ai due capi si ferma`() {
        assertEquals(8f, HoldSpeed.at(5_000f))
        assertEquals(-10f, HoldSpeed.at(-5_000f))
    }
}
