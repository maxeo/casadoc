package net.maxeo.casadoc.view

import net.maxeo.casadoc.view.card.Cards
import net.maxeo.casadoc.view.sheet.SheetBuilder
import net.maxeo.casadoc.view.sheet.Workbook
import net.maxeo.casadoc.view.sheet.formula.Calculator
import net.maxeo.casadoc.view.sheet.formula.FormulaError
import net.maxeo.casadoc.view.sheet.formula.FormulaText
import net.maxeo.casadoc.view.sheet.formula.Values
import net.maxeo.casadoc.view.text.TextReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Testi lunghissimi: si leggono in un tempo proporzionato a quanto sono lunghi. */
class LongTextTest {
    @Test(timeout = 10_000) fun descriptions() {
        Cards.plain("<script>".repeat(200_000))
        Cards.plain("<".repeat(1_000_000))
        assertEquals("a\nb & c", Cards.plain("<p class=\"x\">a</p><script>no</script>b &amp; <b>c</b>"))
    }

    @Test(timeout = 10_000) fun sharedFormulas() {
        val open = "[".repeat(300_000)
        assertEquals(open, FormulaText.shift(open, 1, 0))
        assertEquals("Tab[[#This Row],[B2]]+B4", FormulaText.shift("Tab[[#This Row],[B2]]+B3", 1, 0))
        assertEquals("[1]Dati!B4", FormulaText.shift("[1]Dati!B3", 1, 0))
    }

    @Test(timeout = 10_000) fun numbers() {
        assertNull(Values.parse("1".repeat(300_000) + "x"))
        assertEquals(listOf(1.0, 1.5, .5, 1000.0), listOf(" 1. ", "1.5", ".5", "1e3").map(Values::parse))
        val file = File.createTempFile("numeri", ".json").apply { deleteOnExit(); writeText("[" + "1".repeat(300_000) + "x, 1., 2.5]") }
        TextReader.open(file, "a.json").use { it.html(0) }
    }

    /** Ogni cella raddoppia il testo di quella prima: oltre una certa lunghezza è un errore, come in Excel. */
    @Test fun textsThatDouble() {
        val sheet = SheetBuilder().apply {
            text(1, 1, "abcdefghij")
            for (r in 2..40) formula(r, 1, "A${r - 1}&A${r - 1}")
        }.build()
        val results = Calculator(Workbook(listOf("A")) { sheet }).let { c -> (2..40).map { c.result(0, it, 1) } }
        assertEquals(20, (results.first() as String).length)
        assertTrue(results.last().toString(), results.last() is FormulaError)
    }
}
