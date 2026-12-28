package net.maxeo.casadoc.vault

import net.maxeo.casadoc.files.Progress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CancellationException

class VaultTimerTest {
    private var now = 1_000L
    private val timer = VaultTimer { now }

    /** Aperta, con l'app davanti. */
    private fun opened(level: VaultLevel) {
        timer.level = level
        timer.started()
        timer.opened()
    }

    @Test fun eachLevelHasItsDelay() {
        for ((level, delay) in listOf(VaultLevel.EASY to 300_000L, VaultLevel.RECOMMENDED to 30_000L)) {
            opened(level)
            timer.stopped(false)
            assertEquals(delay, timer.check())
            now += delay - 1
            assertEquals(1L, timer.check())
            now++
            assertNull(timer.check())
            assertFalse("$level", timer.open)
        }
        opened(VaultLevel.MAXIMUM)
        timer.stopped(false)
        assertFalse(timer.open)
    }

    @Test fun comingBackInTimeStartsAgain() {
        opened(VaultLevel.RECOMMENDED)
        repeat(3) {
            timer.stopped(false)
            now += 20_000
            timer.started()
            assertNull(timer.check())
            assertTrue(timer.open)
        }
    }

    /** Il telefono addormentato non fa scattare i conti alla rovescia: tornando si guarda l'ora. */
    @Test fun comingBackTooLateFindsItClosed() {
        opened(VaultLevel.EASY)
        timer.stopped(false)
        now += 300_000
        timer.started()
        assertFalse(timer.open)
    }

    @Test fun turningThePhoneIsNotLeaving() {
        opened(VaultLevel.MAXIMUM)
        timer.stopped(true)
        assertTrue(timer.open)
        timer.started()
        assertTrue(timer.open)
        assertFalse(timer.away)
    }

    /** Due finestre dell'app affiancate: finché se ne vede una si è dentro. */
    @Test fun twoWindows() {
        opened(VaultLevel.MAXIMUM)
        timer.started()
        timer.stopped(false)
        assertTrue(timer.open)
        assertFalse(timer.away)
        timer.stopped(false)
        assertFalse(timer.open)
    }

    @Test fun pictureInPictureIsLeaving() {
        opened(VaultLevel.MAXIMUM)
        timer.pictured(true)
        assertFalse(timer.open)
        opened(VaultLevel.RECOMMENDED)
        timer.pictured(true)
        assertEquals(30_000L, timer.check())
        now += 10_000
        timer.pictured(false)
        assertNull(timer.check())
        assertTrue(timer.open)
    }

    /** Chiudendo la miniatura la finestra se ne va senza essere tornata grande. */
    @Test fun pictureInPictureDismissed() {
        opened(VaultLevel.RECOMMENDED)
        timer.pictured(true)
        now += 10_000
        timer.stopped(false)
        timer.pictured(false)
        now += 20_000
        assertNull(timer.check())
        assertFalse(timer.open)
    }

    /** In Android 10 la richiesta del PIN è una finestra sua, che copre l'app. */
    @Test fun askingIsNotLeaving() {
        opened(VaultLevel.MAXIMUM)
        timer.asking(true)
        timer.stopped(false)
        now += 40_000
        assertEquals(20_000L, timer.check())
        timer.asking(false)
        timer.started()
        assertTrue(timer.open)
        // ma non la tiene aperta per sempre
        timer.asking(true)
        timer.stopped(false)
        now += VaultTimer.ASKING
        assertNull(timer.check())
        assertFalse(timer.open)
    }

    /** Aperta mentre l'app è ancora dietro la richiesta: ha il tempo di tornare, non di più. */
    @Test fun openedBehindTheRequest() {
        timer.level = VaultLevel.MAXIMUM
        timer.started()
        timer.stopped(false)
        timer.opened()
        assertTrue(timer.open)
        now += 9_999
        assertEquals(1L, timer.check())
        now++
        assertNull(timer.check())
        assertFalse(timer.open)
    }

    @Test fun listeningKeepsOnlyTheEasyOneOpen() {
        var playing = true
        timer.listening = { playing }
        opened(VaultLevel.EASY)
        timer.stopped(false)
        repeat(100) {
            now += VaultTimer.LISTENING
            assertEquals(VaultTimer.LISTENING, timer.check())
        }
        playing = false
        assertEquals("i cinque minuti cominciano adesso", 300_000L, timer.check())
        now += 300_000
        assertNull(timer.check())
        assertFalse(timer.open)
        playing = true
        opened(VaultLevel.RECOMMENDED)
        timer.stopped(false)
        now += 30_000
        assertNull(timer.check())
        assertFalse(timer.open)
    }

    /** Le chiavi che non si rileggono non abbassano il livello: né da aperta, che lo sa già, né da chiusa, che dice il più severo. */
    @Test fun theLevelIsNeverGuessedLower() {
        val open = VaultKeys("abcdefgh", 1, VaultLevel.MAXIMUM, null, null)
        assertEquals(VaultState(VaultLevel.MAXIMUM, hasCode = false, hasPhone = false), VaultState.of(open) { throw IOException("finto") })
        assertEquals(VaultState(VaultLevel.MAXIMUM, false, false, VaultProblem.KEY_BUSY), VaultState.of(null) { throw IOException("finto") })
        assertEquals(VaultState(VaultLevel.MAXIMUM, false, false, VaultProblem.DAMAGED), VaultState.of(null) { throw VaultException(VaultProblem.DAMAGED) })
        assertEquals(VaultLevel.EASY, VaultState.of(null) { VaultKeys("abcdefgh", 1, VaultLevel.EASY, null, null) }.level)
    }

    @Test fun theScreenClosesAllButTheEasyOne() = assertEquals(listOf(VaultLevel.RECOMMENDED, VaultLevel.MAXIMUM), listOf(VaultLevel.EASY, VaultLevel.RECOMMENDED, VaultLevel.MAXIMUM).filter { timer.level = it; timer.closesWithScreen })

    // ---------------------------------------------------------------- chi la sta usando

    private val finished = ArrayList<Any>()
    private val held = Held<Any> { finished += it }

    @Test fun closedAtOnceWhenNobodyIsWorking() {
        val x = Any()
        assertSame(x, held.put(x))
        held.close()
        held.close()
        assertNull(held.now)
        assertEquals(listOf(x), finished)
    }

    /** Un'apertura finita dopo che si è chiusa, o che si è usciti, non ricompare: si chiude e basta. */
    @Test fun openedTooLate() {
        val x = Any()
        var since = held.closings
        assertSame(x, held.still(x, since))
        assertTrue(finished.isEmpty())
        // da chiusa, spento lo schermo
        held.close()
        assertNull(held.still(x, since))
        assertEquals(listOf(x), finished)
        since = held.closings
        held.interrupt()
        assertNull(held.still(x, since))
        assertSame(x, held.still(x, held.closings))
    }

    @Test fun jobsFinishWithTheirKeys() {
        val x = held.put(Any())
        assertSame(x, held.begin())
        assertSame(x, held.begin())
        held.close()
        assertNull("chi arriva dopo non entra", held.begin())
        held.end()
        assertTrue(finished.isEmpty())
        held.end()
        assertEquals(listOf(x), finished)
    }

    /** Quello che sa riprendere un'altra volta si ferma, e le chiavi se ne vanno con lui; gli altri finiscono. */
    @Test fun whatCanWaitIsStopped() {
        val x = held.put(Any())
        val done = Progress()
        val stop = Progress()
        held.begin(done)
        held.end(done)
        held.begin(stop)
        stop.step(0, 0, "")
        held.close()
        assertThrows(CancellationException::class.java) { stop.step(0, 0, "") }
        done.step(0, 0, "")
        assertTrue(finished.isEmpty())
        held.end(stop)
        assertEquals(listOf(x), finished)
    }

    /** Riaperta mentre un lavoro finisce: si riprende la stessa, e quella appena aperta non serve. */
    @Test fun reopenedMeanwhile() {
        val x = held.put(Any())
        held.begin()
        held.close()
        val y = Any()
        assertSame(x, held.put(y))
        assertEquals(listOf(y), finished)
        held.end()
        assertEquals(listOf(y), finished)
        assertSame(x, held.now)
        held.close()
        assertEquals(listOf(y, x), finished)
    }
}
