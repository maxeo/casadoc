package net.maxeo.casadoc.edit

import net.maxeo.casadoc.format.Markdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedNoteTest {
    private fun of(subject: String?, text: String?) = SharedNote.of(subject, text)?.let { it.title to it.text }

    @Test fun titles() {
        assertEquals("Spesa" to "- pane\n- latte", of("Spesa", " - pane\r\n- latte\n"))
        assertEquals("Prima riga" to "Prima riga\nseconda", of(null, "Prima riga\nseconda"))
        assertEquals("Solo oggetto" to "", of("Solo\noggetto", null))
        val long = of("", "parola ".repeat(30))!!.first!!
        assertTrue(long.length <= 61 && long.endsWith("parola…"))
        for (s in listOf(null, "", " \n ")) assertNull(of(s, s))
    }

    @Test fun addressesCanBeTouched() {
        assertEquals("esempio.it" to "[https://www.esempio.it/a_b?x=1&y=2](https://www.esempio.it/a_b?x=1&y=2)", of(null, "https://www.esempio.it/a_b?x=1&y=2"))
        val text = of("Titolo", "Guarda https://esempio.it/x. Bello")!!.second
        assertEquals("Guarda [https://esempio.it/x](https://esempio.it/x). Bello", text)
        assertEquals(listOf(null, "https://esempio.it/x", null), Markdown.inline(text).map { (it as Markdown.Inline.Text).link })
        // quello che è già un collegamento resta com'è
        val ready = "[qui](https://esempio.it/x) e <https://esempio.it>"
        assertEquals(ready, of("Titolo", ready)!!.second)
    }
}
