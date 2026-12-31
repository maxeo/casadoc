package net.maxeo.casadoc.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Quale testo sta sotto il dito: due righe, coi caratteri larghi un cinquantesimo della pagina. */
class PageTextPickTest {
    private val text = "Saldo 1.234,56 euro\nBonifico da Anna"
    private val page = PageText(text, FloatArray(text.length * 4).also { b ->
        var column = 0
        var row = 0
        text.forEachIndexed { i, c ->
            if (c == '\n') {
                row++
                column = 0
            } else {
                // gli spazi non hanno disegno
                if (c != ' ') floatArrayOf(0.1f + column * 0.02f, 0.1f + row * 0.05f, 0.12f + column * 0.02f, 0.12f + row * 0.05f).copyInto(b, i * 4)
                column++
            }
        }
    })

    private fun word(x: Float, y: Float) = page.word(x, y, 1.4f)?.let { text.substring(it) }

    @Test fun parole() {
        assertEquals("Saldo", word(0.13f, 0.11f))
        assertEquals("1.234,56", word(0.3f, 0.11f))
        assertEquals("Anna", word(0.36f, 0.16f))
        assertEquals("poco sotto la riga vale ancora", "Bonifico", word(0.13f, 0.172f))
        assertNull("in mezzo al bianco", word(0.8f, 0.8f))
        assertNull(PageText("senza posizioni", FloatArray(0)).word(0.1f, 0.1f, 1.4f))
    }

    @Test fun maniglie() {
        assertEquals(0, page.boundary(0f, 0.11f, 1.4f))
        assertEquals("oltre la fine della prima riga", 19, page.boundary(0.9f, 0.11f, 1.4f))
        assertEquals("sotto a tutto", text.length, page.boundary(0.9f, 0.9f, 1.4f))
        assertEquals(0.1f, page.edge(0, 5, true)!!.left, 1e-4f)
        assertEquals("lo spazio in fondo non conta", 0.2f, page.edge(0, 6, false)!!.right, 1e-4f)
    }
}
