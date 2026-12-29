package net.maxeo.casadoc.widget

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetLogicTest {
    @Test fun newButtonsFit() {
        // una riga coi nomi, una di sole icone, un quadrato, una cella sola
        assertEquals(NewGrid(5, 1, true), NewGrid.of(330, 100, 5))
        assertEquals(NewGrid(5, 1, false), NewGrid.of(330, 60, 5))
        assertEquals(NewGrid(3, 2, true), NewGrid.of(200, 200, 5))
        assertEquals(NewGrid(1, 1, false), NewGrid.of(60, 60, 5))
        // col testo grande i nomi vogliono più posto
        assertFalse(NewGrid.of(330, 80, 5, 2f).labels)
        for (w in 50..400 step 7) for (h in 50..300 step 7) for (t in listOf(1f, 1.3f, 2f)) NewGrid.of(w, h, 5, t).let { g ->
            assertTrue("$w×$h: $g", g.columns * 48 <= maxOf(w - 2, 48) && g.lines * 48 <= maxOf(h, 48))
        }
    }

    private fun now(key: String?, playing: Boolean, title: String = "Incontro") = ListeningNow(key, title, "", playing, 100.0, 1f)

    @Test fun listeningIsRemembered() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        var clock = 0L
        var stored: String? = ""
        var position = 10.0
        val memory = ListeningMemory(scope, { stored }, { stored = it }, { clock }) { }
        val player = MutableStateFlow(now(null, false))
        val voice = MutableStateFlow(now(null, false))
        memory.follow(ListeningSource.RECORDING, player, { position }) { "/a.ogg" }
        memory.follow(ListeningSource.SPEECH, voice, { 0.0 }) { null }
        // caricato e mai fatto partire: non si è ascoltato niente
        player.value = now("d/a.ogg", false)
        assertNull(memory.last)
        player.value = now("d/a.ogg", true)
        assertTrue(memory.playing && memory.ready)
        position = 25.0
        player.value = now("d/a.ogg", false)
        assertEquals(25.0, memory.last!!.seconds, 0.0)
        assertTrue(memory.ready && !memory.playing)
        // ci si sposta da fermi
        position = 12.0
        memory.moved()
        assertEquals(12.0, memory.last!!.seconds, 0.0)
        position = 100.0
        memory.moved()
        assertEquals(0.0, memory.last!!.seconds, 0.0)
        position = 25.0
        // chiusa la schermata mentre suona: il lettore è già vuoto, si conta il tempo
        player.value = now("d/a.ogg", true)
        clock += 5_000
        position = 0.0
        player.value = now(null, false)
        assertEquals(30.0, memory.last!!.seconds, 0.01)
        assertFalse(memory.ready)
        // un altro lettore che si ferma non c'entra
        voice.value = now("t", true, "Libro")
        player.value = now("d/a.ogg", false)
        assertEquals("Libro", memory.last!!.title)
        assertTrue(memory.playing)
        voice.value = now("t", false, "Libro")
        // si ritrova al prossimo avvio
        assertEquals(memory.last, Listened.decode(stored))
        assertFalse(ListeningMemory(scope, { stored }, { }, { 0 }) { }.ready)
        scope.cancel()
    }

    /** Quello che si ricorda ha il percorso di quando lo si ascoltava: il documento intanto può aver cambiato nome. */
    @Test fun forgottenWithAnotherName() {
        val home = "/data/library/documents/${java.util.UUID.randomUUID()}/file"
        val scope = CoroutineScope(Dispatchers.Unconfined)
        var stored: String? = null
        val player = MutableStateFlow(now("k", true))
        val memory = ListeningMemory(scope, { stored }, { stored = it }, { 0 }) { }
        memory.follow(ListeningSource.FILE, player, { 10.0 }) { "$home/vecchio.ogg" }
        memory.forget(setOf("/data/library/documents/${java.util.UUID.randomUUID()}/file/vecchio.ogg"))
        assertEquals("k", Listened.decode(stored)!!.key)
        memory.forget(setOf("$home/nuovo.ogg"))
        assertNull(memory.last)
        assertNull(stored)
        player.value = now("k", false)
        player.value = now("k", true)
        assertNull(stored)
        scope.cancel()
    }

    /** Il file entra in cassaforte mentre suona: non resta niente, e chi suona ancora non lo riscrive. */
    @Test fun forgottenForGood() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        var stored: String? = null
        var position = 10.0
        val player = MutableStateFlow(now("k", true))
        val memory = ListeningMemory(scope, { stored }, { stored = it }, { 0 }) { }
        memory.follow(ListeningSource.FILE, player, { position }) { "/$it.ogg" }
        memory.forget(setOf("/altro.ogg"))
        assertEquals("k", Listened.decode(stored)!!.key)
        memory.forget(setOf("/altro.ogg", "/k.ogg"))
        memory.forget(setOf("/k.ogg"))
        assertNull(memory.last)
        assertNull(stored)
        assertFalse(memory.playing)
        position = 20.0
        memory.moved()
        player.value = now("k", false)
        player.value = now("k", true)
        player.value = now("k", false)
        assertNull(memory.last)
        assertNull(stored)
        // un altro si ricorda come sempre
        player.value = now("altro", true)
        assertEquals("altro", Listened.decode(stored)!!.key)
        scope.cancel()
    }

    @Test fun finishedStartsAgain() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val player = MutableStateFlow(now("k", true))
        var position = 50.0
        val memory = ListeningMemory(scope, { null }, { }, { 0 }) { }
        memory.follow(ListeningSource.FILE, player, { position }) { it }
        position = 100.0
        player.value = now("k", false)
        assertEquals(0.0, memory.last!!.seconds, 0.0)
        scope.cancel()
    }

    @Test fun brokenMemoryIsNothing() {
        for (x in listOf(null, "", "{", "{\"source\":\"ALTRO\"}")) assertNull(Listened.decode(x))
    }
}
