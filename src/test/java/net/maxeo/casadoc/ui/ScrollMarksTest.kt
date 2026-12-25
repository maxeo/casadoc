package net.maxeo.casadoc.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** La linguetta degli elenchi lunghi: le misure e le scritte. */
class ScrollMarksTest {
    @Test fun initialsLoseAccentsButNotTheirWriting() {
        assertEquals(listOf("E", "A", "#", "#", "#", "日", "한", "が"), listOf("èrba", " alfa", "12 rose", "_nota", "", "日本", "한국", "がく").map(ScrollMarks::initial))
    }

    @Test fun onlyLongListsHaveTheHandle() {
        // righe da 100 in uno schermo da 1000: quattro schermate sono 40 righe
        assertFalse(ScrollTrack(40, 0, 1, 100f, 1000f).long)
        assertTrue(ScrollTrack(41, 0, 1, 100f, 1000f).long)
        assertFalse(ScrollTrack(120, 0, 3, 100f, 1000f).long)
        assertTrue(ScrollTrack(121, 0, 3, 100f, 1000f).long)
    }

    @Test fun placesAndFractionsAgree() {
        for (t in listOf(ScrollTrack(1000, 0, 1, 100f, 1000f), ScrollTrack(1000, 2, 3, 100f, 1000f))) {
            assertEquals(0 to 0, t.place(0f))
            assertEquals(999, t.place(1f).first)
            for (f in listOf(0.001f, 0.25f, 0.5f, 0.99f)) {
                val (index, offset) = t.place(f)
                assertEquals(f, t.fraction(t.lineOf(index) + offset / 100f), 0.001f)
                assertTrue(index < t.lead || (index - t.lead) % t.columns == 0)
            }
        }
    }
}
