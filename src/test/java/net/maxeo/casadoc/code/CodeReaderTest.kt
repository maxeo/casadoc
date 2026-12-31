package net.maxeo.casadoc.code

import net.maxeo.casadoc.code.CodePictures.Look
import net.maxeo.casadoc.view.card.barcode.Barcode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CodeReaderTest {
    private fun read(image: Gray, thorough: Boolean = true) = CodeReader.read(image, thorough).map { it.format to it.text }

    private fun back(code: Barcode, text: String, module: Double = 5.0) =
        assertEquals("$code «${text.take(30)}»", listOf(CodeFormat.valueOf(code.name) to text), read(CodePictures.picture(CodePictures.art(code, text), Look(module = module))))

    @Test fun ogniCodiceCreatoSiRilegge() {
        val accents = "Perché è così: «città», à la carte, Ünïcödé — 10 €"
        for (text in listOf("Ciao", "https://example.com/a?b=1&c=%20#d", accents, "Emoji 🏠📄👨‍👩‍👧 日本語", "Riga uno\nRiga due", "Lorem ipsum ".repeat(40))) back(Barcode.QR, text)
        for (code in listOf(Barcode.AZTEC, Barcode.PDF417, Barcode.DATA_MATRIX)) for (text in listOf("Ciao", "Perché è così: città, à la carte, Ünïcödé", "Lorem ipsum ".repeat(30))) back(code, text)
        back(Barcode.CODE128, "CasaDoc-2026 / abc")
        back(Barcode.CODE39, "CASADOC-39 $/+%.")
        back(Barcode.EAN13, "4006381333931")
        back(Barcode.EAN13, "5901234123457")
        back(Barcode.EAN8, "96385074")
        back(Barcode.UPCA, "036000291452")
        for (number in listOf("01234565", "04252614")) back(Barcode.UPCE, number)
        for (number in listOf("123456", "10012345678902", "12345678901234567890")) back(Barcode.ITF, number)
    }

    @Test fun piuCodiciInsieme() {
        val image = CodePictures.picture(listOf(
            CodePictures.art(Barcode.QR, "primo") to (.25 to .25),
            CodePictures.art(Barcode.QR, "secondo") to (.75 to .25),
            CodePictures.art(Barcode.EAN13, "4006381333931") to (.5 to .72),
        ), Look(module = 4.0))
        val found = CodeReader.read(image, true)
        assertEquals(setOf("primo", "secondo", "4006381333931"), found.map { it.text }.toSet())
        // il centro serve per sceglierli toccando
        assertTrue(found.single { it.text == "primo" }.x < .5f)
        assertTrue(found.single { it.text == "secondo" }.x > .5f)
        assertTrue(found.single { it.text == "4006381333931" }.y > .5f)
    }

    @Test fun nelleZoneIPuntiTornanoAlLoroPosto() {
        // un codice in basso a destra, letto dal fotogramma che guarda le zone: il centro è quello nell'immagine intera
        val image = CodePictures.picture(listOf(CodePictures.art(Barcode.QR, "in un angolo") to (.8 to .75)), Look(module = 4.0))
        val found = CodeReader.read(image, turn = 1).single()
        assertEquals("in un angolo", found.text)
        assertEquals(.8f, found.x, .05f)
        assertEquals(.75f, found.y, .05f)
    }

    @Test fun upcEChePartePerUnoNonEsiste() {
        assertTrue(BarCheck.holds(Gray(1, 1, ByteArray(1)), CodeFormat.UPCE, "01234565", emptyList()))
        assertTrue(!BarCheck.holds(Gray(1, 1, ByteArray(1)), CodeFormat.UPCE, "10140808", emptyList()))
    }

    @Test fun biancoSuNeroERuotato() {
        val art = CodePictures.art(Barcode.QR, "al contrario")
        val image = CodePictures.picture(art)
        val inverted = Gray(image.width, image.height, ByteArray(image.luma.size) { (255 - (image.luma[it].toInt() and 0xff)).toByte() })
        assertEquals(listOf(CodeFormat.QR to "al contrario"), read(inverted))
        for (quarter in 1..3) assertEquals(listOf(CodeFormat.QR to "al contrario"), read(image.turned(quarter)))
    }

    @Test fun nienteDoveNonCe() {
        assertTrue(read(Gray(640, 480, ByteArray(640 * 480) { -1 })).isEmpty())
        val random = java.util.Random(1)
        assertTrue(read(Gray(640, 480, ByteArray(640 * 480).also(random::nextBytes))).isEmpty())
    }

    @Test fun trasparenteValeBianco() {
        val gray = Gray.of(3, 1, intArrayOf(0x00000000, 0xff000000.toInt(), 0x80000000.toInt()))
        assertEquals(listOf(255, 0, 127), (0..2).map { gray.at(it, 0) })
    }

    @Test fun quartiDiGiro() {
        // 1 2 3
        // 4 5 6
        val g = Gray(3, 2, byteArrayOf(1, 2, 3, 4, 5, 6))
        assertEquals(listOf<Byte>(4, 1, 5, 2, 6, 3), g.turned(1).luma.toList())
        assertEquals(listOf<Byte>(6, 5, 4, 3, 2, 1), g.turned(2).luma.toList())
        assertEquals(listOf<Byte>(3, 6, 2, 5, 1, 4), g.turned(3).luma.toList())
    }

    @Test fun dalVivoSiRaccoglie() {
        val a = FoundCode("a", CodeFormat.QR)
        val b = FoundCode("b", CodeFormat.QR)
        val weak = FoundCode("123456", CodeFormat.ITF)
        val g = Gathering(frames = 2)
        assertNull(g.add(emptyList()))
        assertNull(g.add(listOf(a)))
        assertNull(g.add(listOf(b, weak)))
        assertEquals(listOf(a, b), g.add(emptyList()))
        // uno debole visto due volte si tiene
        assertNull(g.add(listOf(weak)))
        assertNull(g.add(listOf(weak)))
        assertEquals(listOf(weak), g.add(emptyList()))
        // visto una volta sola: niente, e si ricomincia
        assertNull(g.add(listOf(weak)))
        assertNull(g.add(emptyList()))
        assertNull(g.add(emptyList()))
    }

    @Test fun ilContenutoNonFinisceNeiTesti() {
        assertEquals("FoundCode(QR)", FoundCode("segreto", CodeFormat.QR).toString())
        assertEquals("Wifi", CodeContent.Wifi("casa", "segreto", "WPA", false).toString())
    }

    /** Quanti codici inventati si leggono, per difetto; la tabella resta in build/codes.md. Il minimo evita che si peggiori senza accorgersene. */
    @Test fun codiciDifficili() {
        val samples = listOf(
            "QR" to CodePictures.art(Barcode.QR, "https://example.com/casadoc/pagina?n=12345"),
            "Data Matrix" to CodePictures.art(CodeFormat.DATA_MATRIX, "CasaDoc Data Matrix 2026"),
            "Aztec" to CodePictures.art(Barcode.AZTEC, "CasaDoc Aztec 2026"),
            "PDF417" to CodePictures.art(Barcode.PDF417, "M1BIANCHI/ADA EABC123 RMIMXPXX 0042"),
            "EAN-13" to CodePictures.art(Barcode.EAN13, "4006381333931"),
            "EAN-8" to CodePictures.art(Barcode.EAN8, "96385074"),
            "UPC-A" to CodePictures.art(Barcode.UPCA, "036000291452"),
            "UPC-E" to CodePictures.art(CodeFormat.UPCE, "04252614"),
            "Code 128" to CodePictures.art(Barcode.CODE128, "CD-2026-000123"),
            "Code 39" to CodePictures.art(Barcode.CODE39, "CASADOC39"),
            "ITF" to CodePictures.art(CodeFormat.ITF, "12345678901231"),
        )
        val conditions = listOf(
            "dritto" to Look(),
            "ruotato 27°" to Look(degrees = 27.0),
            "ruotato 135°" to Look(degrees = 135.0),
            "di sbieco" to Look(degrees = 8.0, lean = .28),
            "piccolo (2 punti)" to Look(module = 2.0),
            "minuscolo (1,4)" to Look(module = 1.4, degrees = 4.0),
            "sfocato" to Look(blur = 2),
            "molto sfocato" to Look(blur = 4, module = 6.0),
            "poca luce" to Look(dark = 12, light = 70, noise = 6),
            "buio, sfocato, storto" to Look(degrees = 17.0, blur = 2, dark = 20, light = 85, noise = 9),
        )
        val table = StringBuilder("| Condizione | " + samples.joinToString(" | ") { it.first } + " | letti |\n")
        var right = 0
        var all = 0
        var wrong = 0
        for ((name, look) in conditions) {
            var row = 0
            val marks = samples.map { (label, art) ->
                val expected = CodeFormat.entries.single { it.label == label }
                val found = CodeReader.read(CodePictures.picture(art, look), true)
                all++
                val ok = found.size == 1 && found[0].format == expected
                if (found.isNotEmpty() && !ok) wrong++
                if (ok) {
                    right++
                    row++
                }
                if (ok) "sì" else if (found.isEmpty()) "no" else "altro: ${found.map { it.format.label }}"
            }
            table.append("| $name | ${marks.joinToString(" | ")} | $row/${samples.size} |\n")
        }
        table.append("\nLetti $right su $all, letture sbagliate $wrong.\n")
        File("build").mkdirs()
        File("build/codes.md").writeText(table.toString())
        println(table)
        assertTrue("letti $right su $all", right >= all * 8 / 10)
        assertEquals("letture sbagliate", 0, wrong)
    }
}
