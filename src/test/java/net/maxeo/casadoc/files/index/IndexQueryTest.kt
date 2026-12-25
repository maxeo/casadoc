package net.maxeo.casadoc.files.index

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IndexQueryTest {
    @Test fun everyWordFromItsStart() {
        assertEquals("\"rossi*\"", IndexQuery.match("rossi"))
        assertEquals("\"mario*\" \"rossi*\"", IndexQuery.match("  mario \n rossi "))
        // un segno in mezzo le tiene in fila
        assertEquals("\"l albero*\"", IndexQuery.match("l’albero"))
        assertEquals("\"12 5\"", IndexQuery.match("12,5"))
        assertEquals("\"anna esempio it*\"", IndexQuery.match("anna@esempio.it"))
        assertEquals("\"perché*\"", IndexQuery.match("perche\u0301"))
    }

    @Test fun tooLittleToSearch() {
        for (q in listOf("", "  ", "a", "\"", "*", "- ( )", "«»", "😀", "a b")) assertNull(q, IndexQuery.match(q))
        assertEquals("\"rossi*\"", IndexQuery.match("m rossi"))
        assertEquals("\"capitolo*\" \"3\"", IndexQuery.match("capitolo 3"))
    }

    /** Fuori dalle virgolette solo spazi, dentro solo lettere, cifre e l'asterisco finale: niente può valere come comando di FTS. */
    @Test fun nothingRawArrives() {
        val good = Regex("\"[\\p{L}\\p{N} ]+\\*?\"( \"[\\p{L}\\p{N} ]+\\*?\")*")
        for (q in listOf("\"uno", "uno\" OR \"due", "uno OR due", "uno NEAR/2 due", "NOT uno", "-uno", "text:uno", "uno*", "^uno", "(uno", "uno'; DROP TABLE files; --", "a\u0000bc", "%_uno", "x".repeat(5000), "uno ".repeat(500)))
            IndexQuery.match(q)!!.let { assertTrue(it, good.matches(it) && it.length < 700) }
    }

    /** Cinese, giapponese e coreano: segno per segno, così si trova anche quello che sta in mezzo. */
    @Test fun wideLettersOneByOne() {
        assertEquals("\"会 議\"", IndexQuery.match("会議"))
        assertEquals("\"회 의\" \"PDF 資 料\"", IndexQuery.match("회의 PDF資料"))
        assertEquals("\"山\"", IndexQuery.match("山"))
        assertEquals("\"第 10 回\"", IndexQuery.match("第10回"))
        val text = "来週の会議はPDF資料と 회의록、plain text"
        val raw = IndexQuery.apart(text)
        assertEquals("plain text", IndexQuery.apart("plain text"))
        assertEquals(text, IndexQuery.snippet(raw).text)
        val s = IndexQuery.snippet("の\u200b\u0001会\u0002\u200b\u0001議\u0002\u200bは")
        assertEquals("の会議は", s.text)
        assertEquals(listOf("会議"), s.marks.map { s.text.substring(it) })
    }

    @Test fun snippetsAndWhatTheViewerLooksFor() {
        val s = IndexQuery.snippet("…il signor \u0001Mario\u0002 \u0001Rossi\u0002 abita…")
        assertEquals("…il signor Mario Rossi abita…", s.text)
        assertEquals(listOf("Mario", "Rossi"), s.marks.map { s.text.substring(it) })
        assertEquals("mario rossi", IndexQuery.forViewer("mario  rossi", s))
        assertEquals("signora", IndexQuery.forViewer("mario signora", s))
        assertEquals(0, IndexQuery.snippet("\u0002niente\u0001").marks.size)
    }
}
