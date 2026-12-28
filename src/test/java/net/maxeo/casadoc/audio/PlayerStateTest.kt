package net.maxeo.casadoc.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayerStateTest {
    /** Fuori dall'app il titolo si vede solo senza Blocco, e mai per quello che sta nella Cassaforte. */
    @Test fun whoSeesTheTitle() = assertEquals(listOf(false, true, true, true),
        listOf(true to false, true to true, false to false, false to true).map { (traces, locked) -> PlayerState("k", "titolo", traces = traces).hidden(locked) })
}
