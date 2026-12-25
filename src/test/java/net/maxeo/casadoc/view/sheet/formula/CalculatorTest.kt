package net.maxeo.casadoc.view.sheet.formula

import net.maxeo.casadoc.view.sheet.Sheet
import net.maxeo.casadoc.view.sheet.CellRange
import net.maxeo.casadoc.view.sheet.SheetBuilder
import net.maxeo.casadoc.view.sheet.Workbook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CalculatorTest {
    private fun sheet(fill: SheetBuilder.() -> Unit): Sheet = SheetBuilder().apply {
        number(1, 1, 10.0)
        text(1, 2, "ciao")
        number(2, 1, 20.0)
        number(3, 1, 30.0)
        fill()
    }.build()

    private fun calculate(formula: String, fill: SheetBuilder.() -> Unit = {}): Any? {
        val sheet = sheet { fill(); formula(4000, 10, formula) }
        return Calculator(Workbook(listOf("Dati")) { sheet }).result(0, 4000, 10)
    }

    @Test fun calculates() {
        val expected = mapOf(
            "SUM(A1:A3)" to 60.0,
            "=A1+A2*2" to 50.0,
            "(A1+A2)*2" to 60.0,
            "-A1^2" to 100.0,
            "AVERAGE(A1:A3)" to 20.0,
            "MAX(A1:A3)-MIN(A1:A3)" to 20.0,
            "COUNT(A1:B3)" to 3.0,
            "COUNTA(A1:B3)" to 4.0,
            "SUM(A:A)" to 60.0,
            "SUM(\$A\$1:A2)" to 30.0,
            "IF(A1>5;\"alto\";\"basso\")" to "alto",
            "IF(A1>50,1,2)" to 2.0,
            "IF(FALSE,1)" to false,
            "ROUND(2.567,2)" to 2.57,
            "ROUND(2.675,2)" to 2.68,
            "ROUND(-1250,-2)" to -1300.0,
            "ROUNDDOWN(2.99,1)" to 2.9,
            "ROUNDUP(2.01,1)" to 2.1,
            "MOD(-7,3)" to 2.0,
            "A1/0" to FormulaError.DIV0,
            "IFERROR(A1/0;-1)" to -1.0,
            "B1&\" \"&A1" to "ciao 10",
            "\"dice \"\"sì\"\"\"" to "dice \"sì\"",
            "UPPER(B1)" to "CIAO",
            "LEFT(B1;2)&RIGHT(B1)" to "cio",
            "MID(B1,2,9)" to "iao",
            "A1=10" to true,
            "B1=\"CIAO\"" to true,
            "50%" to 0.5,
            "1.5E+2" to 150.0,
            "SUMIF(A1:A3;\">15\")" to 50.0,
            "SUMIF(A1:A3,\">=20\",A1:A3)" to 50.0,
            "COUNTIF(A1:A3;\">=20\")" to 2.0,
            "_xlfn.CONCAT(A1,B1)" to "10ciao",
            "Dati!A2" to 20.0,
            "'Dati'!A1:A3" to FormulaError.VALUE,
            "Altro!A1" to Calculator.PENDING,
            "ZZZZ1" to FormulaError.REF,
            "SCONOSCIUTA(1)" to Calculator.PENDING,
            "SQRT(-1)" to FormulaError.NUM,
            "Z99" to null,
        ) + listOf("", "(", "1+", "SUM(", "SUM(1", "A1 A2", "1.2.3", "{1}", "#REF!", ")", "nome", "\"aperto", "MID(1,1)", "IFERROR(SCONOSCIUTA(1),2)").associateWith { null }
        for ((formula, value) in expected) {
            val result = calculate(formula)
            if (value == null && formula != "Z99") assertTrue("$formula: $result", result is FormulaError || result === Calculator.PENDING)
            else if (value is Double) assertEquals(formula, value, result as Double, 1e-9)
            else assertEquals(formula, value, result)
        }
    }

    @Test fun usesOtherFormulasAndRefusesCircles() {
        assertEquals(61.0, calculate("A5+1") { formula(5, 1, "SUM(A1:A3)") })
        assertEquals(FormulaError.REF, calculate("J4000+1"))
        assertEquals(Calculator.PENDING, calculate("(".repeat(5000) + "1" + ")".repeat(5000)))
    }

    @Test fun anUnknownResultIsNotAnError() {
        val unknown: SheetBuilder.() -> Unit = { formula(5, 1, "SCONOSCIUTA(1)") }
        for (f in listOf("A5+1", "IFERROR(A5,2)", "COUNT(A5)", "SUM(A1:A9)")) assertSame(f, Calculator.PENDING, calculate(f, unknown))
    }

    @Test fun sharedFormulasMove() {
        val moved = mapOf("A1+\$A1+A\$1+\$A\$1" to "C4+\$A4+C\$1+\$A\$1", "SUM(A:B)+SUM(2:\$3)" to "SUM(C:D)+SUM(5:\$3)", "LOG10(A1)&\"A1\"&'A1'!B2&Q1!A1" to "LOG10(C4)&\"A1\"&'A1'!D5&Q1!C4", "Tab[A1]+nome1+ABCD1" to "Tab[A1]+nome1+ABCD1", "XFD1" to "B4")
        for ((from, to) in moved) assertEquals(to, FormulaText.shift(from, 3, 2))
        assertEquals(null, FormulaText.references("INDIRECT(\"A1\")"))
        assertEquals(null, FormulaText.references("tasso*2"))
        assertEquals(listOf(null to CellRange(1, 1, 3, 1), "Altro" to CellRange(2, 2, 2, 2)), FormulaText.references("SUM(A1:A3)+Altro!\$B\$2"))
    }

    @Test fun longChainsDoNotOverflow() {
        assertEquals(3027.0, calculate("A3000") { for (r in 4..3000) formula(r, 1, "A${r - 1}+1") })
        // al contrario, ogni cella ne aspetta un'altra più in basso
        assertEquals(3000.0, calculate("C1") { for (r in 1..2999) formula(r, 3, "C${r + 1}+1"); number(3000, 3, 1.0) })
        val sheet = sheet { for (r in 1..30_000) formula(r, 3, "C${r + 1}+1") }
        assertTrue(Calculator(Workbook(listOf("S")) { sheet }).result(0, 1, 3) != null)
    }

    @Test(timeout = 30_000) fun neverCalculatesForever() {
        val sheet = SheetBuilder().apply {
            for (r in 1..200) for (c in 1..200) number(r, c, 1.0)
            for (r in 201..100_000) formula(r, 1, "SUMIF(A1:GR200,\">0\")")
        }.build()
        val calculator = Calculator(Workbook(listOf("S")) { sheet }, maxTime = 3_000_000_000)
        assertEquals(40_000.0, calculator.result(0, 201, 1))
        assertSame(Calculator.PENDING, calculator.result(0, 100_000, 1))
    }
}
