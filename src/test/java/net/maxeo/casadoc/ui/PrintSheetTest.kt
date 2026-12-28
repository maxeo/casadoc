package net.maxeo.casadoc.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PrintSheetTest {
    // millesimi di pollice, come li dà Android
    private val upright = PrintSheet(8268, 11693)
    private val across = PrintSheet(11693, 8268)

    @Test fun wholeAndCentered() {
        for (sheet in listOf(upright, across)) for ((w, h) in listOf(4000 to 3000, 3000 to 4000, 2000 to 2000, 10_000 to 900, 900 to 10_000)) {
            val at = sheet.place(w, h)
            assertEquals("proporzioni", w.toFloat() / h, at.width / at.height, 0.01f)
            assertEquals("al centro", (at.pageWidth - at.width) / 2, at.x, 0.01f)
            assertEquals("al centro", (at.pageHeight - at.height) / 2, at.y, 0.01f)
            // mezzo pollice sono 36 settantaduesimi: da una parte il margine è quello, dall'altra di più
            assertEquals("margine", 36f, minOf(at.x, at.y), 0.01f)
        }
    }

    @Test fun pageIsThePaper() {
        val at = across.place(4000, 3000)
        assertEquals(841.9f, at.pageWidth, 0.1f)
        assertEquals(595.3f, at.pageHeight, 0.1f)
    }

    @Test fun printerMarginsWin() {
        // il margine più largo vale da tutte e due le parti, così resta al centro
        val at = PrintSheet(8268, 11693, left = 200, top = 1000, right = 700, bottom = 100).place(1, 10_000)
        assertEquals(72f, at.y, 0.01f)
        assertEquals(50.4f, PrintSheet(8268, 11693, right = 700).place(8000, 8000).x, 0.01f)
    }

    @Test fun smallPaperHasSmallerMargins() {
        val at = PrintSheet(4000, 6000).place(4000, 6000)
        assertEquals(24f, minOf(at.x, at.y), 0.1f)
    }

    @Test fun smallPictureIsNotBlownUp() {
        val at = upright.place(100, 50)
        assertEquals(100f, at.width, 0.01f)
        assertEquals((at.pageWidth - 100) / 2, at.x, 0.01f)
    }

    @Test fun threeHundredDotsPerInch() {
        assertEquals(3207, upright.longest)
        assertEquals(upright.longest, across.longest)
        val at = upright.place(2405, 3207)
        assertTrue(3207 / (at.height / 72) >= 299)
    }
}
