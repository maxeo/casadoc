package net.maxeo.casadoc.code

import net.maxeo.casadoc.view.card.barcode.Barcode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeCaptionTest {
    private val samples = mapOf(Barcode.CODE128 to listOf("123456789012", "Ab", "x".repeat(40)), Barcode.CODE39 to listOf("CASADOC-39", "1", "9".repeat(48)),
        Barcode.EAN13 to listOf("4006381333931"), Barcode.EAN8 to listOf("96385074"), Barcode.UPCA to listOf("036000291452"),
        Barcode.UPCE to listOf("01234565"), Barcode.ITF to listOf("123456", "10012345678902", "12".repeat(40)))

    @Test fun ogniScrittaStaNelDisegnoSenzaToccareLeAltre() {
        // una lettera a larghezza fissa è larga sei decimi della sua altezza
        for ((code, texts) in samples) for (text in texts) {
            val width = checkNotNull(CodeMaking.modules(code, text)).width
            val words = CodeCaption.words(code, text, width)
            assertEquals(text, words.joinToString("") { it.text })
            var edge = 0f
            for (word in words) {
                val half = word.text.length * CodeCaption.SIZE * .6f / 2
                assertTrue("$code «${word.text}»", word.center - half >= edge)
                edge = word.center + half
            }
            assertTrue("$code $text", edge <= width + 2 * code.quiet)
        }
    }

    @Test fun ogniCodiceStaInUnGruppoSolo() {
        assertEquals(Barcode.entries.toSet(), (CodeMaking.SQUARE + CodeMaking.BARS).toSet())
        assertEquals(Barcode.entries.size, (CodeMaking.SQUARE + CodeMaking.BARS).size)
        assertEquals(samples.keys, CodeMaking.BARS.toSet())
    }
}
