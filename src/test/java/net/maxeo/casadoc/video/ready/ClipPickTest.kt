package net.maxeo.casadoc.video.ready

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipPickTest {
    private val s = 1_000_000L

    /** Venti secondi: buio nei primi sette, mosso fino al dodicesimo, poi netto fino al diciottesimo. */
    private val glances = List(20) { i ->
        val at = i * s + s / 2
        Glance(at, if (i in 12..17) 1f else if (i < 7) .8f else .1f, if (i < 7) .03f else .5f)
    }

    @Test fun theSharpAndLitStretchWins() {
        val start = ClipPick.start(glances, ClipPick.usable(20 * s), 4 * s, 0)
        assertTrue("$start", start in 12 * s..14 * s)
    }

    @Test fun theNextRankIsSomewhereElse() {
        val from = ClipPick.usable(20 * s)
        val first = ClipPick.start(glances, from, 3 * s, 0)
        val second = ClipPick.start(glances, from, 3 * s, 1)
        assertNotEquals(first, second)
        assertTrue(kotlin.math.abs(first - second) >= 3 * s)
        for (rank in 0..30) assertTrue(ClipPick.start(glances, from, 3 * s, rank) in from.first..from.last - 3 * s)
    }

    @Test fun withNothingSeenItTakesTheMiddle() {
        val start = ClipPick.start(emptyList(), ClipPick.usable(11 * s), 4 * s, 0)
        assertTrue("$start", start in 3 * s..4 * s)
    }

    @Test fun theEdgesAreLeftOut() {
        assertEquals(500_000L..9_500_000L, ClipPick.usable(10 * s))
        assertEquals(0L..s, ClipPick.usable(s))
    }
}
