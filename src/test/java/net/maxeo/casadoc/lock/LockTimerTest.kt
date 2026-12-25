package net.maxeo.casadoc.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LockTimerTest {
    private var now = 1_000L
    private val timer = LockTimer { now }

    @Test fun bornClosed() {
        assertFalse(timer.open)
        assertNull(timer.leave(60_000))
        timer.enter()
        assertFalse(timer.open)
    }

    @Test fun closesAtOnce() {
        timer.unlock(false, 0)
        assertNull(timer.leave(0))
        assertFalse(timer.open)
    }

    @Test fun closesAfterAWhile() {
        timer.unlock(false, 60_000)
        assertEquals(60_000L, timer.leave(60_000))
        now += 59_999
        timer.enter()
        assertTrue(timer.open)
        // il conto riparte ogni volta che si esce
        timer.leave(60_000)
        now += 60_000
        timer.enter()
        assertFalse(timer.open)
    }

    @Test fun leavingTwiceDoesNotRestartTheCount() {
        timer.unlock(false, 60_000)
        timer.leave(60_000)
        now += 40_000
        assertEquals(20_000L, timer.leave(60_000))
    }

    @Test fun unlockedBehindThePhonesOwnScreen() {
        timer.unlock(true, 0)
        now += 500
        timer.enter()
        assertTrue(timer.open)
        // ma se non si torna davanti si richiude
        timer.unlock(true, 0)
        now += LockTimer.GRACE
        assertNull(timer.check())
        assertFalse(timer.open)
    }

    @Test fun whatIsCovered() {
        val f = setOf("salute")
        assertFalse(covers(LockScope.OFF, f, null))
        assertTrue(covers(LockScope.APP, f, emptyList()))
        assertTrue(covers(LockScope.DOCUMENTS, f, emptyList()))
        assertFalse(covers(LockScope.FOLDERS, f, emptyList()))
        assertFalse(covers(LockScope.FOLDERS, f, listOf("casa")))
        assertTrue(covers(LockScope.FOLDERS, f, listOf("casa", "salute", "2026")))
        // non si sa dove sta: protetto
        assertTrue(covers(LockScope.FOLDERS, f, null))
    }
}
