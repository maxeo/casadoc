package net.maxeo.casadoc.files

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.concurrent.CountDownLatch

class UnfinishedTest {
    @get:Rule val temp = TemporaryFolder()

    // ogni volta come se l'app si riaprisse
    private fun open(version: String = "1") = Unfinished(temp.root, version)

    @Test fun failuresAreRemembered() {
        assertTrue(open().begin("a"))
        open().end("a", failed = true)
        assertFalse(open().begin("a"))
        assertTrue("un file cambiato ha un'altra chiave", open().begin("b"))
        assertTrue("una versione nuova può saperlo leggere", open("2").begin("a"))
    }

    @Test fun successLeavesNothing() {
        assertTrue(open().begin("a"))
        open().end("a", failed = false)
        assertEquals(0, temp.root.list()!!.size)
    }

    @Test fun interruptedWorkIsTriedAFewTimes() {
        repeat(Unfinished.TRIES) { assertTrue(open().begin("a")) }
        assertFalse(open().begin("a"))
        assertTrue(open().gaveUp("a"))
    }

    @Test(timeout = 10_000) fun workThatNeverEndsIsLeftBehind() {
        val never = CountDownLatch(1)
        assertThrows(IOException::class.java) { runBlocking { Unfinished.within(200) { never.await() } } }
        never.countDown()
        assertEquals(3, runBlocking { Unfinished.within(5_000) { 3 } })
        assertThrows(IllegalStateException::class.java) { runBlocking { Unfinished.within(5_000) { error("suo") } } }
    }
}
