package net.maxeo.casadoc.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ViewerLogicTest {
    @Test fun `l'indice c'è solo con più di un titolo`() {
        assertEquals(listOf("Uno", "Parte 2", "Tre"), indexEntries("flow", listOf(" Uno ", "", "Tre")))
        assertTrue(indexEntries("flow", listOf("Uno", "", "")).isEmpty())
        assertTrue(indexEntries("paper", listOf("Uno")).isEmpty())
        assertTrue(indexEntries("sheet", listOf("Foglio1", "Foglio2")).isEmpty())
    }

    @Test fun `le slide senza titolo hanno il numero`() {
        assertEquals(listOf("Slide 1", "Slide 2"), indexEntries("slides", listOf("", "")))
        assertTrue(indexEntries("slides", listOf("Sola")).isEmpty())
    }

    @Test fun `la carta è grande come la pagina`() {
        // una slide 16:9 di 1280 × 720 pixel è larga 13,33 pollici e alta 7,5
        val (width, height) = paperSize(1280.0, 720.0)!!
        assertTrue(width in 13_334..13_340 && height in 7500..7506)
        assertNull(paperSize(0.0, 0.0))
        assertNull(paperSize(794.0, 0.0))
        assertNull(paperSize(1e9, 1e9))
    }

    @Test fun `ogni file ricorda il suo punto, e uno cambiato no`() {
        val file = File.createTempFile("punto", ".txt")
        try {
            assertEquals("", ReadingPlaces[file])
            ReadingPlaces[file] = "qui"
            assertEquals("qui", ReadingPlaces[file])
            file.setLastModified(1_000_000_000_000)
            assertEquals("", ReadingPlaces[file])
        } finally {
            file.delete()
        }
    }

    @Test fun `gli script fermati dalla cornice non sono errori del visore`() {
        assertTrue(blockedOnPurpose("Blocked script execution in 'https://a/res/page.html' because the document's frame is sandboxed and the 'allow-scripts' permission is not set."))
        assertFalse(blockedOnPurpose("Uncaught TypeError: x is not a function"))
    }
}
