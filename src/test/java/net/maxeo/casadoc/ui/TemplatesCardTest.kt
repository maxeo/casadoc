package net.maxeo.casadoc.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TemplatesCardTest {
    @Test fun libreriaVuotaTieneIlBenvenuto() {
        assertFalse(templatesShown(empty = true, folder = null, searching = false, closed = false))
    }

    @Test fun compareColPrimoDocumentoOLaPrimaCartella() {
        assertTrue(templatesShown(empty = false, folder = null, searching = false, closed = false))
    }

    @Test fun soloNellaPaginaPrincipale() {
        assertFalse(templatesShown(empty = false, folder = "cartella", searching = false, closed = false))
    }

    @Test fun cercandoNonSiVede() {
        assertFalse(templatesShown(empty = false, folder = null, searching = true, closed = false))
    }

    @Test fun conDocumentiBloccatiSparisceComeIlResto() {
        assertFalse(templatesShown(empty = false, folder = null, searching = false, closed = true))
    }
}
