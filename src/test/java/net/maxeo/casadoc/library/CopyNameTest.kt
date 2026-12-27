package net.maxeo.casadoc.library

import org.junit.Assert.assertEquals
import org.junit.Test

/** Il nome che «Salva con nome» mostra è quello che il file avrà: la regola è questa sola. */
class CopyNameTest {
    private fun free(name: String, word: String, vararg taken: String) = CopyName.free(name, word) { it in taken }

    @Test fun proposedNameTakesTheWordAndSkipsTakenOnes() {
        assertEquals("mare (modificata)", free("mare", "modificata"))
        assertEquals("mare (modificata 2)", free("mare", "modificata", "mare (modificata)"))
        assertEquals("mare (modificata 3)", free("mare", "modificata", "mare (modificata)", "mare (modificata 2)"))
    }

    @Test fun chosenNameStaysUnlessTaken() {
        assertEquals("mare", free("mare", ""))
        assertEquals("mare (2)", free("mare", "", "mare"))
    }
}
