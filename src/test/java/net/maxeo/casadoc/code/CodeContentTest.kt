package net.maxeo.casadoc.code

import net.maxeo.casadoc.view.card.barcode.Barcode
import net.maxeo.casadoc.view.card.barcode.Ean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeContentTest {
    private fun of(text: String) = CodeContent.of(text, CodeFormat.QR)

    @Test fun siApreSoloHttpEHttps() {
        assertEquals(CodeContent.Link("https://example.com/a?b=1"), of("https://example.com/a?b=1"))
        assertEquals(CodeContent.Link("HTTP://EXAMPLE.COM"), of("  HTTP://EXAMPLE.COM\n"))
        assertEquals(CodeContent.Link("https://example.com"), of("URLTO:Sito:https://example.com"))
        for (other in listOf("javascript:alert(1)", "file:///sdcard/a", "content://a/b", "intent://x#Intent;end", "ftp://example.com", "market://details?id=a",
            "data:text/html,ciao", "https://exa\u202Emple.com", "https://a.com https://b.com", "https://", "https://a.com\u0000x")) {
            assertTrue(other, of(other) !is CodeContent.Link)
        }
        for (plain in listOf("www.example.com", "Nota: ciao a tutti", "due parole", "http:", "12345")) assertTrue(plain, of(plain) !is CodeContent.Link)
        assertEquals("a\uFFFDb\nc", CodeContent.visible("a\u202Eb\nc"))
        for (sign in listOf("\u00AD", "\u061C", "\u200B", "\u200C", "\u200D", "\u2060", "\uFEFF", "\uDB40\uDC01"))
            assertEquals("a\uFFFDb", CodeContent.visible("a${sign}b"))
        // le emoji composte restano intere: la pompiera, l'arcobaleno, la bandiera della Scozia
        for (emoji in listOf("\uD83D\uDC69\uD83C\uDFFD\u200D\uD83D\uDE92", "\uD83C\uDFF3\uFE0F\u200D\uD83C\uDF08",
            "\uD83C\uDFF4\uDB40\uDC67\uDB40\uDC62\uDB40\uDC73\uDB40\uDC63\uDB40\uDC74\uDB40\uDC7F"))
            assertEquals(emoji, CodeContent.visible(emoji))
        assertEquals(CodeContent.Address("https://exa\uDB40\uDC01mple.com"), of("https://exa\uDB40\uDC01mple.com"))
    }

    @Test fun wifi() {
        assertEquals(CodeContent.Wifi("Casa;mia", "a\\b:c,d\"e", "WPA", true), of("WIFI:T:WPA;S:Casa\\;mia;P:a\\\\b\\:c\\,d\\\"e;H:true;;"))
        assertEquals(CodeContent.Wifi("bar", "", "", false), of("wifi:S:bar;T:nopass;;"))
        assertTrue(of("WIFI:T:WPA;;") is CodeContent.Text)
        for ((name, password) in listOf("Casa; \"mia\": 5,0\\GHz" to "p;a:s,s\\\"", "Ufficio" to "perché 🏠")) {
            assertEquals(CodeContent.Wifi(name, password, "WPA", true), of(CodeMaking.wifi(name, password, open = false, hidden = true)))
        }
        assertEquals(CodeContent.Wifi("aperta", "", "", false), of(CodeMaking.wifi("aperta", "ignorata", open = true, hidden = false)))
    }

    @Test fun contatti() {
        val made = of(CodeMaking.contact("Ada Bianchi", "+39 02 1234", "ada@example.com", "Ditta; SpA, Milano")) as CodeContent.Contact
        assertEquals(CodeContent.Contact("Ada Bianchi", listOf("+39 02 1234"), listOf("ada@example.com"), "Ditta; SpA, Milano"), made)
        val card = of("BEGIN:VCARD\nVERSION:3.0\nN:Verdi;Ugo\nitem1.TEL;TYPE=cell:333\nTEL:444\nADR:;;Via Roma 1;Milano;;20100;Italia\nNOTE:una\n  nota\\nsu due righe\nEND:VCARD") as CodeContent.Contact
        assertEquals("Ugo Verdi", card.name)
        assertEquals(listOf("333", "444"), card.phones)
        assertEquals("Via Roma 1, Milano, 20100, Italia", card.address)
        assertEquals("una nota\nsu due righe", card.note)
        assertEquals(CodeContent.Contact("Ada Bianchi", listOf("12"), listOf("a@example.com")), of("MECARD:N:Bianchi,Ada;TEL:12;EMAIL:a@example.com;;"))
    }

    @Test fun eventiEmailTelefonoPosizione() {
        val event = of("BEGIN:VCALENDAR\nBEGIN:VEVENT\nSUMMARY:Cena\\, da Ada\nDTSTART:20260315T190000Z\nDTEND:20260315T210000Z\nLOCATION:Casa\nEND:VEVENT\nEND:VCALENDAR") as CodeContent.Event
        assertEquals("Cena, da Ada", event.summary)
        assertEquals(1773601200000L, event.start)
        assertEquals(7200000L, event.end!! - event.start!!)
        val day = of("BEGIN:VEVENT\nDTSTART;VALUE=DATE:20260101\nEND:VEVENT") as CodeContent.Event
        assertTrue(day.allDay)
        assertEquals(1767225600000L, day.start)
        assertNull((of("BEGIN:VEVENT\nDTSTART:ieri\nEND:VEVENT") as CodeContent.Event).start)

        assertEquals(CodeContent.Email("a@example.com", "Ciao a tutti", "1+1=2"), of("mailto:a@example.com?subject=Ciao%20a%20tutti&body=1+1=2&attach=/sdcard/x&bcc=c@example.com"))
        assertEquals(CodeContent.Email("a@example.com", "Oggetto", "Testo"), of("MATMSG:TO:a@example.com;SUB:Oggetto;BODY:Testo;;"))
        assertTrue(of("mailto:non un indirizzo") is CodeContent.Text)
        assertEquals(CodeContent.Phone("+39 333-12"), of("tel:+39 333-12"))
        assertTrue(of("tel:chiama me") is CodeContent.Text)
        assertEquals(CodeContent.Sms("333", "arrivo"), of("SMSTO:333:arrivo"))
        assertEquals(CodeContent.Sms("333", "sono qui"), of("sms:333?body=sono%20qui"))
        assertEquals(CodeContent.Location(45.5, 9.25), of("geo:45.5,9.25,120?q=x"))
        assertTrue(of("geo:100,9") is CodeContent.Text)
        assertEquals(CodeContent.Product("4006381333931"), CodeContent.of("4006381333931", CodeFormat.EAN13))
        assertEquals(CodeContent.Text("4006381333931"), CodeContent.of("4006381333931", CodeFormat.CODE128))
    }

    @Test fun cifreDiControllo() {
        assertEquals(1, Ean.check("400638133393"))
        assertEquals(7, Ean.check("590123412345"))
        assertEquals(4, Ean.check("9638507"))
        assertEquals(2, Ean.check("03600029145"))
        fun ready(d: String) = CodeMaking.Number.Ready(d)
        assertEquals(ready("4006381333931"), CodeMaking.product(Barcode.EAN13, "400638133393"))
        assertEquals(ready("4006381333931"), CodeMaking.product(Barcode.EAN13, "4006381 33393-1"))
        assertEquals(CodeMaking.Number.Wrong(1), CodeMaking.product(Barcode.EAN13, "4006381333932"))
        assertEquals(ready("96385074"), CodeMaking.product(Barcode.EAN8, "9638507"))
        assertEquals(CodeMaking.Number.Wrong(4), CodeMaking.product(Barcode.EAN8, "96385070"))
        assertEquals(ready("036000291452"), CodeMaking.product(Barcode.UPCA, "03600029145"))
        assertEquals(ready("01234565"), CodeMaking.product(Barcode.UPCE, "0123456"))
        assertEquals(CodeMaking.Number.Wrong(5), CodeMaking.product(Barcode.UPCE, "01234560"))
        assertEquals(CodeMaking.Number.Incomplete, CodeMaking.product(Barcode.UPCE, "2123456"))
        for (bad in listOf("", "123", "40063813339312", "40063813339a", "١٢٣٤٥٦٧")) assertEquals(bad, CodeMaking.Number.Incomplete, CodeMaking.product(Barcode.EAN13, bad))
        assertNull(Barcode.EAN13.modules("4006381333932".toByteArray()))
        assertNull(Barcode.EAN8.modules("4006381333931".toByteArray()))
    }

    @Test fun quandoNonCiSta() {
        assertEquals(listOf(Barcode.QR), CodeMaking.fitting("ciao 🏠"))
        assertEquals(listOf(Barcode.QR, Barcode.AZTEC, Barcode.PDF417, Barcode.DATA_MATRIX), CodeMaking.fitting("perché"))
        assertEquals(listOf(Barcode.QR, Barcode.AZTEC, Barcode.PDF417, Barcode.DATA_MATRIX, Barcode.CODE128), CodeMaking.fitting("minuscole"))
        assertEquals(CodeMaking.TEXT - Barcode.ITF, CodeMaking.fitting("MAIUSCOLE 1"))
        assertEquals(CodeMaking.TEXT, CodeMaking.fitting("10012345678902"))
        assertEquals(CodeMaking.TEXT - Barcode.ITF, CodeMaking.fitting("1234567"))
        assertEquals(emptyList<Barcode>(), CodeMaking.fitting("x".repeat(5000)))
        assertNull(Barcode.CODE39.modules("a".toByteArray()))
        assertNull(Barcode.CODE39.modules("A".repeat(49).toByteArray()))
    }
}
