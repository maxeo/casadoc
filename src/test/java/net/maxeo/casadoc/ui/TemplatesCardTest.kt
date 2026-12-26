package net.maxeo.casadoc.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TemplatesCardTest {
    @Test fun compareColPrimoDocumentoOLaPrimaCartella() {
        assertTrue(templatesShown(folder = null, searching = false, closed = false))
    }

    @Test fun soloNellaPaginaPrincipale() {
        assertFalse(templatesShown(folder = "cartella", searching = false, closed = false))
    }

    @Test fun cercandoNonSiVede() {
        assertFalse(templatesShown(folder = null, searching = true, closed = false))
    }

    @Test fun conDocumentiBloccatiSparisceComeIlResto() {
        assertFalse(templatesShown(folder = null, searching = false, closed = true))
    }
}
