package net.maxeo.casadoc.view.data

import net.maxeo.casadoc.view.text.all
import net.maxeo.casadoc.view.text.withFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RawReaderTest {
    private fun raw(bytes: ByteArray, name: String = "a.xyz") = withFile(name, bytes) { f -> RawReader.open(f, name).all() }

    @Test fun saysWhatItLooksLike() {
        val html = raw("MZ".toByteArray() + ByteArray(50) + "Ciao <mondo> bello".toByteArray() + ByteArray(3) + "Nome lungo".toByteArray(Charsets.UTF_16LE) + ByteArray(5000))
        assertTrue(html, html.contains("Sembra un programma per Windows") && html.contains("Ciao &lt;mondo&gt; bello") && html.contains("Nome lungo"))
        assertTrue(html.contains("0000  4d 5a 00 00 00 00 00 00  MZ······"))
        assertEquals(1, Regex("Mostra ancora").findAll(html).count())
    }

    @Test fun neverMoreThan64Kb() = assertEquals(15, Regex("Mostra ancora").findAll(raw(ByteArray(3_000_000) { (it * 7 % 251).toByte() })).count())

    @Test fun oddFiles() {
        assertTrue(raw(ByteArray(0)).contains("file vuoto"))
        assertTrue(raw(ByteArray(10)).contains("pieno di zeri"))
        assertTrue(raw(byteArrayOf(1, 0, 2)).contains("sconosciuto"))
        // un testo con un'estensione mai vista si legge
        val text = raw("ciao\nmondo".toByteArray())
        assertTrue(text.contains(">ciao<") && !text.contains("Primi byte"))
        assertFalse(raw(ByteArray(300) { (it % 7 + 1).toByte() }).contains("class=\"code\""))
    }
}
