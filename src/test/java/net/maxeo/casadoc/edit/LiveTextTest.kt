package net.maxeo.casadoc.edit

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import net.maxeo.casadoc.FileEditSession
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LiveTextTest {
    /** L'editor finto: tiene il testo scritto finché non glielo si chiede. */
    private class FakePage(val live: LiveText) : LiveText.Page {
        var typed = live.text
        var closed = false
        val commands = ArrayList<String>()
        override suspend fun send() = live.received(typed, typed.length, typed.length, 0)
        override fun run(command: String, argument: String?) { commands += "$command $argument" }
        override fun close() { closed = true }
    }

    private var kept = 0
    private val target = EditTarget.Phone("/a")
    private fun session(raw: String, name: String = "a.md", original: String? = raw, table: CsvTable? = null, code: Boolean = false) =
        FileEditSession(target, name, "", TextEncoding(), "x", original, raw, table, code, CoroutineScope(Dispatchers.Unconfined)) { kept++ }

    @Test fun lastLettersArriveBeforeSaving() = runBlocking {
        val s = session("uno\r\ndue\r\n")
        val page = FakePage(s.live!!).also { s.live!!.page = it }
        assertEquals("uno\ndue\n", s.live!!.text)
        page.typed = "uno\ndue e mezzo\n"
        assertFalse(s.dirty)
        s.collect()
        assertTrue(s.dirty)
        // gli a capo del file restano i suoi
        assertEquals("uno\r\ndue e mezzo\r\n", s.raw())
        s.saved(s.raw(), TextEncoding(), "y")
        assertFalse(s.dirty)
        page.typed = "uno\ndue e mezzo\ntre\n"
        s.collect()
        assertEquals("uno\r\ndue e mezzo\r\ntre\r\n", s.raw())
        s.end()
        assertTrue(page.closed)
    }

    @Test fun untouchedTextIsNeverDirty() = runBlocking {
        for (raw in listOf("", "a\r\nb\nc\rd  \n\t\n", "\ta \r\n\r\n", "è 😀\u2028x\r\n")) {
            val s = session(raw)
            FakePage(s.live!!).also { s.live!!.page = it }
            s.collect()
            assertFalse(raw, s.dirty)
            assertEquals(raw, s.raw())
        }
    }

    @Test fun goingBackToTheOriginalIsNotAChange() = runBlocking {
        val s = session("uno")
        s.live!!.received("uno!", 4, 4, 0)
        assertTrue(s.dirty)
        s.live!!.received("uno", 3, 3, 0)
        s.collect()
        assertFalse(s.dirty)
        s.end()
    }

    @Test fun draftHoldsWhatWasWritten() = runBlocking {
        val s = session("uno\r\ndue")
        FakePage(s.live!!).also { s.live!!.page = it }.typed = "uno\ntre"
        s.collect()
        val file = File.createTempFile("draft", ".txt")
        s.draft().write(file)
        val left = Draft.read(file)!!
        file.delete()
        assertTrue(left.dirty)
        assertEquals("uno\r\ntre", left.text)
        // ripresa: si riparte da quello che si era scritto, ancora da salvare
        val again = session(left.text, original = "uno\r\ndue")
        assertTrue(again.dirty)
        assertEquals("uno\ntre", again.live!!.text)
    }

    @Test fun aNewPageStartsFromTheLastText() {
        val live = LiveText("a", "a.md", true, TextMode.LIVE, cursor = 1) {}
        live.received("abc", 99, 2, 50)
        assertEquals(3 to 2, live.selection)
        assertEquals(3, live.top)
        val page = FakePage(live).also { live.page = it }
        live.show(TextMode.CODE)
        assertEquals(listOf("mode code"), page.commands)
        assertEquals(TextMode.CODE, live.mode)
    }

    @Test fun everyFileOpensInItsMode() {
        assertEquals(TextMode.LIVE, LiveText.modeOf("a.md", 10, code = false))
        assertEquals(TextMode.CODE, LiveText.modeOf("a.md", 10, code = true))
        assertEquals(TextMode.CODE, LiveText.modeOf("a.md", LiveText.MAX_LIVE + 1, code = false))
        for (x in listOf("a.json", "a.kt", "a.html", "a.gcode", "Dockerfile")) assertEquals(x, TextMode.CODE, LiveText.modeOf(x, 10, code = false))
        for (x in listOf("a.txt", "LEGGIMI")) assertEquals(x, TextMode.PLAIN, LiveText.modeOf(x, 10, code = true))
    }

    @Test fun tablesGoToTextAndBack() = runBlocking {
        val raw = "a;\"b\nc\"\r\n1;2\n\"x\";\r\n"
        val table = CsvTable.parse(raw, ';')!!
        val s = session(raw, "a.csv", table = table)
        assertTrue(s.flipTable())
        assertEquals(TextMode.CODE, s.live!!.mode)
        assertEquals(raw, s.raw())
        // senza toccare niente non cambia niente, nemmeno per Annulla
        assertTrue(s.flipTable())
        assertTrue(s.table === table)
        assertFalse(s.dirty || s.canUndo)
        s.flipTable()
        s.live!!.received(s.live!!.text.replace("1;2", "1;9"), 0, 0, 0)
        assertEquals(';', s.draft().separator)
        s.flipTable()
        assertArrayEquals(raw.replace("1;2", "1;9").toByteArray(), s.raw().toByteArray())
        assertTrue(s.dirty)
        s.stepTable(back = true)
        assertEquals(raw, s.raw())
        // troppo grande per la griglia: resta testo
        s.flipTable()
        s.live!!.received("x;".repeat(CsvTable.MAX_COLUMNS + 5), 0, 0, 0)
        assertFalse(s.flipTable())
        assertTrue(s.live != null)
        s.end()
    }
}
