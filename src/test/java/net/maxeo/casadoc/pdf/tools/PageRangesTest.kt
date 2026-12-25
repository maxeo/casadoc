package net.maxeo.casadoc.pdf.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PageRangesTest {
    @Test fun readsWhatOneWrites() {
        assertEquals(listOf(0, 1, 2, 6), PageRanges.parse("1-3, 7", 10))
        assertEquals(listOf(0, 1, 2, 6), PageRanges.parse(" 7;2 – 3,1,, 2 ", 10))
        assertEquals(emptyList<Int>(), PageRanges.parse("  ", 10))
        assertEquals(listOf(9), PageRanges.parse("10", 10))
        for (bad in listOf("0", "11", "3-1", "1-", "-2", "a", "1 2", "1-3-5", "99999999999")) assertNull(bad, PageRanges.parse(bad, 10))
    }

    @Test fun writesThemShort() {
        for (text in listOf("1-3, 7", "2", "1-10", "1, 3, 5-6", "")) assertEquals(text, PageRanges.format(PageRanges.parse(text, 10)!!))
    }

    @Test fun groups() {
        assertEquals(listOf(listOf(0, 1, 2), listOf(3, 4, 5), listOf(6)), PageRanges.every(3, 7))
        assertEquals(7, PageRanges.every(1, 7).size)
    }
}
