package net.maxeo.casadoc.convert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimeTextTest {
    @Test
    fun readsWhatPeopleWrite() {
        assertEquals(0L, TimeText.parse(" "))
        assertEquals(83_000L, TimeText.parse("83"))
        assertEquals(83_500L, TimeText.parse("1:23,5"))
        assertEquals(3_723_000L, TimeText.parse("1:02:03"))
        assertEquals(5_400_000L, TimeText.parse("90:00"))
    }

    @Test
    fun refusesTheRest() {
        for (x in listOf("a", "1:75", "1:60:00", "-3", "1::2", ":5", "1:2:3:4", "1:", "٣")) assertNull(x, TimeText.parse(x))
    }
}
