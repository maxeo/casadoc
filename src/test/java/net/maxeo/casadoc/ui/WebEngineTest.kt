package net.maxeo.casadoc.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebEngineTest {
    private fun agent(version: String) = "Mozilla/5.0 (Linux; Android 10; sdk Build/QSR1; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/$version Mobile Safari/537.36"

    @Test fun readsTheMajorVersion() {
        assertEquals(74, WebEngine.major(agent("74.0.3729.185")))
        assertEquals(133, WebEngine.major(agent("133.0.6943.137")))
    }

    @Test fun oldPagesDoNotOpen() {
        assertTrue(WebEngine.tooOld(agent("74.0.3729.185")))
        assertTrue(WebEngine.tooOld(agent("84.0.4147.111")))
    }

    // la 91 di fabbrica di Android 12 oggi va, e deve continuare ad andare
    @Test fun whatWorksStaysOpen() {
        assertFalse(WebEngine.tooOld(agent("85.0.4183.81")))
        assertFalse(WebEngine.tooOld(agent("91.0.4472.114")))
    }

    @Test fun anUnknownAgentIsNotBlocked() {
        assertFalse(WebEngine.tooOld(""))
        assertFalse(WebEngine.tooOld("Mozilla/5.0 (Linux; Android 10)"))
    }
}
