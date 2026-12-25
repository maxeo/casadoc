package net.maxeo.casadoc.ui.intro

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Quando si vede la presentazione, e a che punto sono i permessi. */
class IntroLogicTest {
    @Test fun newInstallSeesIt() = assertTrue(introPending(null, used = false))

    @Test fun whoAlreadyUsedTheAppDoesNot() = assertFalse(introPending(null, used = true))

    /** Dal secondo avvio l'app risulta sempre usata: conta quello che si era deciso al primo. */
    @Test fun theFirstDecisionStays() {
        assertTrue(introPending(true, used = true))
        assertFalse(introPending(false, used = true))
        assertFalse(introPending(false, used = false))
    }

    @Test fun neverAskedIsNotBlocked() {
        assertEquals(PermissionState.ASKABLE, permissionState(given = false, explain = false, refused = false))
        assertEquals(PermissionState.ASKABLE, permissionState(given = false, explain = true, refused = false))
        // negato una volta: si può ancora chiedere
        assertEquals(PermissionState.ASKABLE, permissionState(given = false, explain = true, refused = true))
        assertEquals(PermissionState.BLOCKED, permissionState(given = false, explain = false, refused = true))
    }

    @Test fun givenWins() {
        for (explain in listOf(true, false)) for (refused in listOf(true, false)) assertEquals(PermissionState.GIVEN, permissionState(true, explain, refused))
    }

    @Test fun refusedElsewhere() {
        assertTrue(refusedUnseen(explainBefore = false, explainAfter = false, millis = 120))
        // la richiesta si è vista ed è stata chiusa senza rispondere
        assertFalse(refusedUnseen(explainBefore = false, explainAfter = false, millis = 1500))
        // primo e secondo rifiuto
        assertFalse(refusedUnseen(explainBefore = false, explainAfter = true, millis = 120))
        assertFalse(refusedUnseen(explainBefore = true, explainAfter = false, millis = 120))
    }
}
