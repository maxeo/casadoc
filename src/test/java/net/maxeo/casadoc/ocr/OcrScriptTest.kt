package net.maxeo.casadoc.ocr

import net.maxeo.casadoc.ocr.OcrScript.CHINESE
import net.maxeo.casadoc.ocr.OcrScript.JAPANESE
import net.maxeo.casadoc.ocr.OcrScript.KOREAN
import net.maxeo.casadoc.ocr.OcrScript.LATIN
import net.maxeo.casadoc.pdf.PageText
import net.maxeo.casadoc.pdf.Spot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Locale

class OcrScriptTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun scriptsComeFromTheLanguages() {
        fun wanted(vararg tags: String, extra: Set<OcrScript> = emptySet()) = OcrScript.wanted(tags.map(Locale::forLanguageTag), extra)
        assertEquals(listOf(LATIN), wanted("it-IT", "en-US"))
        assertEquals(listOf(JAPANESE), wanted("ja-JP"))
        assertEquals(listOf(LATIN, CHINESE), wanted("en", "zh-Hans-CN", "zh-TW"))
        assertEquals(listOf(KOREAN, LATIN, JAPANESE), wanted("ko", "en", extra = setOf(JAPANESE, KOREAN)))
    }

    private fun line(text: String, sure: Float) = OcrLine(listOf(OcrWord(text, List(4) { Spot(0f, 0f) })), sure)

    @Test fun theSurestReadingWins() {
        val japanese = listOf(line("ABC 2026", 0.95f), line("今日は良い天気です", 0.9f))
        // solo l'intestazione, letta benissimo, o anche il resto tirato a indovinare
        assertSame(japanese, OcrScript.best(listOf(listOf(line("ABC 2026", 0.99f)), japanese)))
        assertSame(japanese, OcrScript.best(listOf(listOf(line("ABC 2026", 0.99f), line("SBIBLIXATI", 0.3f)), japanese)))
        val same = listOf(line("Buongiorno", 0.9f))
        assertSame(same, OcrScript.best(listOf(same, listOf(line("Buongiorno", 0.9f)))))
        assertEquals(emptyList<OcrLine>(), OcrScript.best(listOf(emptyList())))
    }

    @Test fun otherScriptsReadAgain() {
        var on = listOf(LATIN)
        val store = OcrStore(temp.root) { on }
        store.write("a", 0, PageText("uno", FloatArray(12)))
        assertEquals("uno", OcrStore(temp.root).read("a").getValue(0).text)
        on = listOf(LATIN, JAPANESE)
        assertEquals(emptyMap<Int, PageText>(), store.read("a"))
        store.write("a", 1, PageText("due", FloatArray(12)))
        on = listOf(JAPANESE, LATIN)
        assertEquals("due", store.read("a").getValue(1).text)
        on = listOf(JAPANESE)
        assertEquals(emptyMap<Int, PageText>(), store.read("a"))
    }
}
