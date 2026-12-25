package net.maxeo.casadoc.view.sheet.format

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NumberFormatTest {
    private fun check(expected: String, value: Double, code: String?, date1904: Boolean = false) =
        assertEquals("$value con $code", expected, NumberFormat.format(value, code, date1904).text)

    @Test fun numbers() {
        check("1234,5", 1234.5, "General")
        check("0", 0.0, "General")
        check("1234,57", 1234.567, "0.00")
        check("1.234.567,89", 1234567.891, "#,##0.00")
        check("50%", 0.5, "0%")
        check("12,34%", 0.1234, "0.00%")
        check("5,", 5.0, "#.##")
        check(",5", 0.5, "#.##")
        check("007", 7.0, "000")
        check("0.001.234", 1234.0, "0,000,000")
        check("1.235", 1234567.0, "#,##0,")
        check("1,2K", 1234.0, "0.0,\"K\"")
        check("€ 1.234", 1234.0, "[$€-410] #,##0")
        check("(055) 123-4567", 551234567.0, "(000) 000-0000")
        check("1,01", 1.005, "0.00")
        check("    5", 5.0, "?????")
        check("1${"0".repeat(20)}", 1e20, "0")
    }

    @Test fun general() {
        check("1234567890", 1234567890.0, null)
        check("0,1", 0.1, "")
        check("0,3", 0.1 + 0.2, "General")
        check("0,333333333", 1 / 3.0, "General")
        check("1234,567891", 1234.567891234, "General")
        check("1,23457E+15", 1234567890123456.0, "General")
        check("1E-10", 1e-10, "General")
        check("-2,5", -2.5, "@")
        check("12 kg", 12.0, "General\" kg\"")
    }

    @Test fun scientific() {
        check("1,23E+04", 12345.678, "0.00E+00")
        check("1,23E-04", 0.000123, "0.00E+00")
        check("1,00E+01", 9.999, "0.00E+00")
        check("12,3E+3", 12345.0, "##0.0E+0")
        check("0E0", 0.0, "0E-0")
    }

    @Test fun fractions() {
        check("3 3/4", 3.75, "# ?/?")
        check(" 1/2", 0.5, "# ?/?")
        check("2    ", 2.0, "# ?/?")
        check("3 14/99", 3.0 + 14 / 99.0, "# ??/??")
        check("3  1/7 ", 3.142857142857143, "# ??/??")
        check("7/2", 3.5, "?/?")
        check("1 6/8", 1.75, "# ?/8")
        check("1 75/100", 1.75, "# ??/100")
        check("4    ", 3.999, "# ?/?")
        check("0 71/226", 355 / 1130.0, "0 #/####")
    }

    @Test fun sections() {
        check("-5", -5.0, "0")
        check("5", 5.0, "0;(0)")
        check("(5)", -5.0, "0;(0)")
        check("zero", 0.0, "0;(0);\"zero\"")
        check("alto", 150.0, "[>100]\"alto\";\"basso\"")
        check("basso", 50.0, "[>100]\"alto\";\"basso\"")
        check("", 5.0, ";;;")
        assertEquals("#FF0000", NumberFormat.format(-5.0, "0;[Red]0").color)
        assertEquals("#008000", NumberFormat.format(5.0, "[Color10]0").color)
        assertNull(NumberFormat.format(5.0, "0;[Red]0").color)
    }

    @Test fun dates1900() {
        for ((value, text) in listOf(0 to "00/01/1900", 1 to "01/01/1900", 59 to "28/02/1900", 60 to "29/02/1900", 61 to "01/03/1900", 45000 to "15/03/2023", 2958465 to "31/12/9999"))
            check(text, value.toDouble(), "dd/mm/yyyy")
        check("#####", -1.0, "dd/mm/yyyy")
        check("#####", 3e6, "dd/mm/yyyy")
        check("01/01/1904", 0.0, "dd/mm/yyyy", true)
        check("venerdì", 0.0, "dddd", true)
    }

    @Test fun datesAndTimes() {
        check("15/03/2023 12:15", 45000.5104166667, "dd/mm/yyyy hh:mm")
        check("12:15:00 PM", 45000.5104166667, "h:mm:ss AM/PM")
        check("marzo 2023", 45000.0, "mmmm yyyy")
        check("mercoledì", 45000.0, "dddd")
        check("mer 15-mar-23 M", 45000.0, "ddd d-mmm-yy mmmmm")
        check("mercoledì 15 marzo 2023", 45000.0, "[$-F800]dddd\\,\\ mmmm\\ dd\\,\\ yyyy")
        check("36:00:00", 1.5, "[h]:mm:ss")
        check("2160:00", 1.5, "[mm]:ss")
        check("01:02,5", 62.5 / 86400, "mm:ss.0")
        check("16/03/2023 00:00:00", 45000.9999999, "dd/mm/yyyy hh:mm:ss")
    }

    @Test fun texts() {
        assertEquals("ciao!", NumberFormat.formatText("ciao", "@\"!\"").text)
        assertEquals("ciao", NumberFormat.formatText("ciao", "0.00").text)
        assertEquals("ciao", NumberFormat.formatText("ciao", null).text)
        assertEquals("ciao", NumberFormat.formatText("ciao", "General;General;General;General").text)
        assertEquals("", NumberFormat.formatText("ciao", ";;;").text)
    }

    @Test fun builtIns() {
        assertEquals("dd/mm/yyyy", NumberFormat.builtIn(14))
        assertEquals("dd/mm/yyyy hh:mm", NumberFormat.builtIn(22))
        assertNull(NumberFormat.builtIn(999))
    }

    /** Un codice rovinato non fa cadere niente e non fa aspettare. */
    @Test(timeout = 20_000) fun brokenCodes() {
        val pieces = listOf("[", "]", "\"", "\\", "_", "*", "/", "0", "#", "?", ".", ",", "%", "E+", "@", ";", "General", "AM/PM", "ss", "m", "[h]", "[>1]", "8", "[$", " ")
        val random = java.util.Random(7)
        repeat(20_000) {
            val code = (0..random.nextInt(9)).joinToString("") { pieces[random.nextInt(pieces.size)] }
            for (v in doubleArrayOf(0.0, 1234.5678, -0.3, 1e300, 1e-300, 45000.7)) try {
                NumberFormat.format(v, code)
                NumberFormat.formatText("a", code)
            } catch (e: Exception) {
                throw AssertionError("«$code» con $v", e)
            }
        }
        check("#NUM!", Double.NaN, "0")
        assertTrue(NumberFormat.format(1.0, "%".repeat(1_000_000) + "0").text.length < 10)
    }
}
