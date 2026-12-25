package net.maxeo.casadoc.view.card

import net.maxeo.casadoc.view.card.CardFiles.all
import net.maxeo.casadoc.view.card.CardFiles.file
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PassReaderTest {
    private fun zip(vararg entries: Pair<String, ByteArray>) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z ->
            for ((name, bytes) in entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
            }
        }
    }.toByteArray()

    private fun open(name: String, vararg entries: Pair<String, ByteArray>) = PassReader.open(file(name, zip(*entries)), name, ZoneId.of("Europe/Rome"), LocalDateTime.of(2026, 12, 24, 12, 0))

    private val logo = CardFiles.png(160, 50) { x, y -> if ((x - 25) * (x - 25) + (y - 25) * (y - 25) < 400 || x > 55 && y in 18..32) 0xffd34d else 0x123a6b }
    private val strip = CardFiles.png(375, 123) { x, y -> if ((x / 25 + y / 25) % 2 == 0) 0x0f766e else 0x0d6b63 }

    private val flight = """{"formatVersion":1,"organizationName":"Voli Inventati","description":"Carta d'imbarco","serialNumber":"0001","logoText":"Voli Inventati","backgroundColor":"rgb(18, 58, 107)","foregroundColor":"rgb(255,255,255)","labelColor":"#ffd34d",
        "relevantDate":"2027-01-10T08:30+01:00","barcodes":[{"format":"PKBarcodeFormatAztec","message":"M1BIANCHI/ADA         EABC123 RMIMXPXX 0042 010Y012A0001 100","messageEncoding":"iso-8859-1","altText":"ABC123"}],
        "boardingPass":{"transitType":"PKTransitTypeAir","headerFields":[{"key":"g","label":"gate","value":"B7"}],"primaryFields":[{"key":"o","label":"Rimini","value":"RMI"},{"key":"d","label":"Milano","value":"MXP"}],
        "auxiliaryFields":[{"key":"b","label":"Imbarco","value":"2027-01-10T07:50:00Z","timeStyle":"PKDateStyleShort"},{"key":"s","label":"Posto","value":"12A"},{"key":"x","label":"Data","value":"2027-01-10T08:30:00+01:00","dateStyle":"PKDateStyleMedium"}],
        "secondaryFields":[{"key":"p","label":"Passeggero","value":"Ada <Bianchi>"}],"backFields":[{"key":"i","label":"Bagaglio","value":"Regole su https://example.com/bagagli","attributedValue":"<a href='https://example.com/bagagli'>Regole</a>"}]}}"""

    @Test fun boarding() {
        val strings = "\"gate\" = \"Uscita\";\n".toByteArray(Charsets.UTF_16LE)
        val entries = arrayOf("pass.json" to flight.toByteArray(), "logo@2x.png" to logo, "it.lproj/pass.strings" to strings, "en.lproj/pass.strings" to "\"gate\" = \"Gate\";".toByteArray())
        open("Volo.pkpass", *entries).use { page ->
            val html = page.all()
            for (x in listOf("background:#123a6b", "--label:#ffd34d", "Uscita", "08:50", "10 gennaio 2027", "Ada &lt;Bianchi&gt;", "class=\"barcode aztec\"", "ABC123", "href=\"https://example.com/bagagli\"")) assertTrue(x, x in html)
            assertTrue(html.indexOf("Posto") < html.indexOf("Passeggero"))
            assertFalse("Scaduto" in html)
            assertArrayEquals(logo, page.resource("pass/logo")!!.bytes)
            assertNull(page.resource("pass/../pass.json"))
        }
        CardFiles.survives("Volo.pkpass", zip(*entries), PassReader::open)
        CardFiles.survives("Volo2.pkpass", flight.toByteArray()) { f, n -> PassReader.open(file(n, zip("pass.json" to f.readBytes())), n) }
    }

    @Test fun coupon() {
        val json = """{"organizationName":"Bottega finta","description":"Buono","serialNumber":"9","backgroundColor":"rgb(15,118,110)","expirationDate":"2026-01-01T00:00:00+01:00","barcode":{"format":"PKBarcodeFormatPDF417","message":"BUONO-0009-SCONTO"},
            "coupon":{"primaryFields":[{"key":"v","label":"di sconto","value":0.2,"numberStyle":"PKNumberStylePercent"}],"secondaryFields":[{"key":"m","label":"Spesa minima","value":1250.5,"currencyCode":"EUR"}],"auxiliaryFields":[{"key":"p","label":"Punti","value":120}]}}"""
        val html = open("Buono.pkpass", "pass.json" to json.toByteArray(), "strip.png" to strip).all()
        for (x in listOf("Scaduto: valeva fino al 1° gennaio 2026, 00:00", "20%", "1.250,50 €", "120", "barcode pdf417", "class=\"band\"")) assertTrue(x, x in html)
    }

    @Test fun others() {
        fun pass(kind: String, format: String, message: String) = """{"organizationName":"Prova","description":"Tessera","voided":true,"barcode":{"format":"$format","message":"$message"},"$kind":{"primaryFields":[{"key":"a","label":"Titolo","value":"Concerto finto"}],"secondaryFields":[{"key":"b","label":"Settore","value":"Platea"}]}}"""
        val event = open("Concerto.pkpass", "pass.json" to pass("eventTicket", "PKBarcodeFormatQR", "https://example.com/biglietto/0001").toByteArray(), "thumbnail.png" to strip).all()
        assertTrue("barcode qr" in event && "Annullato" in event && "thumbnail" in event)
        assertTrue("barcode code128" in open("Tessera.pkpass", "pass.json" to pass("storeCard", "PKBarcodeFormatCode128", "2990001234567").toByteArray()).all())
        // un codice che non si può disegnare si dà almeno scritto
        assertTrue("perché" in open("strana.pkpass", "pass.json" to pass("generic", "PKBarcodeFormatCode128", "perché").toByteArray()).all())
    }

    @Test fun broken() {
        CardFiles.unreadable { open("vuoto.pkpass", "altro.txt" to ByteArray(3)) }
        CardFiles.unreadable { open("rotto.pkpass", "pass.json" to "{".toByteArray()) }
    }
}
