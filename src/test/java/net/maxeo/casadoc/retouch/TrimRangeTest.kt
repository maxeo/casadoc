package net.maxeo.casadoc.retouch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class TrimRangeTest {
    private val all = TrimRange(0, 8_000_000, 8_000_000)

    @Test fun spostamentoConservaDurataAncheAiBordi() {
        val part = TrimRange(2_000_000, 5_000_000, all.length)
        assertEquals(TrimRange(0, 3_000_000, all.length), part.shiftedBy(Long.MIN_VALUE))
        assertEquals(TrimRange(5_000_000, all.length, all.length), part.shiftedBy(Long.MAX_VALUE))
        assertEquals(part, part.shiftedBy(123_456).shiftedBy(-123_456))
        assertEquals(all, all.shiftedBy(1))
    }

    @Test fun spostamentoDiUnaParteCortissima() {
        val tiny = TrimRange(0, TrimRange.LEAST, 600_000_000)
        assertEquals(tiny.kept, tiny.shiftedBy(tiny.length).kept)
        assertEquals(tiny.length, tiny.shiftedBy(tiny.length).end)
        assertEquals(1L, tiny.shiftedBy(1).start)
    }

    @Test fun startAndEndStayInOrder() {
        assertTrue(all.whole)
        assertEquals(2_000_000L, all.withStart(2_000_000).start)
        assertFalse(all.withStart(1).whole)
        assertEquals(0L, all.withStart(-5).start)
        assertEquals(8_000_000L, all.withEnd(9_000_000).end)
        // non si scavalcano, e resta sempre un pezzo minimo
        val part = TrimRange(3_000_000, 5_000_000, 8_000_000)
        assertEquals(TrimRange.LEAST, part.withStart(7_000_000).kept)
        assertEquals(TrimRange.LEAST, part.withEnd(1_000_000).kept)
        assertEquals(3_000_000L, part.withEnd(1_000_000).start)
    }

    @Test fun shorterThanTheLeastStaysWhole() {
        val short = TrimRange(0, 150_000, 150_000)
        assertEquals(short, short.withStart(100_000))
        assertEquals(short, short.withEnd(50_000))
    }

    @Test fun timesAreWrittenWithTenths() {
        fun at(us: Long) = TrimRange.clock(us, Locale.ITALY)
        assertEquals("0:00,0", at(0))
        assertEquals("1:02,4", at(62_400_000))
        // arrotondando non esce mai «0:60,0»
        assertEquals("0:59,9", at(59_949_999))
        assertEquals("1:00,0", at(59_950_000))
        assertEquals("1:00:05,0", at(3_605_000_000))
        assertEquals("1:02.4", TrimRange.clock(62_400_000, Locale.US))
    }

    @Test fun framesAreSteppedOneByOne() {
        // in ordine di file, coi fotogrammi B, e con gli istanti arrotondati
        val frames = listOf(0L, 100_000L, 33_333L, 66_667L)
        assertEquals(33_333L, TrimRange.next(frames, 0, true))
        assertEquals(66_667L, TrimRange.next(frames, 33_334, true))
        assertEquals(66_667L, TrimRange.next(frames, 100_000, false))
        assertNull(TrimRange.next(frames, 0, false))
        assertNull(TrimRange.next(frames, 100_000, true))
    }
}
