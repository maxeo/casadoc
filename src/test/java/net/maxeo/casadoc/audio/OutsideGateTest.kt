package net.maxeo.casadoc.audio

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

class OutsideGateTest {
    @Test fun followsLockAndDocument() = runBlocking {
        var engaged = false
        val protected = mutableSetOf("a")
        var answer = CompletableDeferred(Unit)
        val gate = OutsideGate({ engaged }) { answer.await(); it in protected }
        val key = MutableStateFlow<String?>("a")
        val revision = MutableStateFlow(0)
        gate.follow(this, key, revision) {}
        suspend fun check(what: String, open: Boolean) {
            repeat(5) { yield() }
            assertEquals(what, open, gate.open)
        }
        check("blocco aperto", true)
        engaged = true
        assertEquals("appena chiuso, prima di sapere", false, gate.open)
        revision.value++
        check("documento protetto", false)
        key.value = "b"
        check("documento libero", true)
        answer = CompletableDeferred()
        protected += "b"
        revision.value++
        check("spostato fra i protetti, prima di sapere", false)
        answer.complete(Unit)
        check("spostato fra i protetti", false)
        key.value = null
        check("niente in mano", false)
        engaged = false
        assertEquals(true, gate.open)
        coroutineContext.cancelChildren()
    }
}
