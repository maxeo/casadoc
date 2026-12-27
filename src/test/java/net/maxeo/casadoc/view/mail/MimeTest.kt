package net.maxeo.casadoc.view.mail

import net.maxeo.casadoc.content.content
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant
import java.time.ZoneId

class MimeTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun encodedWords() {
        assertEquals("Perché no", MimeHeaders.decodeWords("=?ISO-8859-1?Q?Perch=E9_no?="))
        assertEquals("a b", MimeHeaders.decodeWords("a =?utf-8*it?B?Yg==?="))
        assertEquals("è", MimeHeaders.decodeWords("=?utf-8?B?ww==?= =?utf-8?B?qA==?="))
        assertEquals("prezzo 5 € ok", MimeHeaders.decodeWords("prezzo =?cp-1252?Q?5_=80?= ok"))
        assertEquals("=?rotto", MimeHeaders.decodeWords("=?rotto"))
    }

    @Test fun parameters() {
        val v = MimeHeaders.parseValue("Attachment (nota); filename=\"a;b \\\"c\\\".pdf\"; size=3; x*=iso-8859-1'it'%E8")
        assertEquals("attachment", v.value)
        assertEquals(mapOf("filename" to "a;b \"c\".pdf", "size" to "3", "x" to "è"), v.params)
        assertEquals("città.pdf", MimeHeaders.parseValue("a; name=\"=?utf-8?Q?citt=C3=A0.pdf?=\"").params["name"])
    }

    @Test fun addresses() {
        val list = MimeHeaders.parseAddresses("Amici: uno@x.invalid, \"Due, D\" <due@x.invalid>;, =?utf-8?Q?Tr=C3=A8?= <tre@x.invalid>, 'quattro@x.invalid' <quattro@x.invalid>")
        assertEquals(listOf("uno@x.invalid", "Due, D <due@x.invalid>", "Trè <tre@x.invalid>", "quattro@x.invalid"), list.map { it.toString() })
        assertNull(MailPage.impostor(list[3]))
        assertEquals(emptyList<Address>(), MimeHeaders.parseAddresses(" , "))
    }

    @Test fun dates() {
        val expected = Instant.parse("2026-12-24T08:05:00Z")
        for (s in listOf("Thu, 24 Dec 2026 09:05:00 +0100 (CET)", "24 Dec 26 08:05 GMT", "Thu, 24 Dec 2026 03:05:00 EST")) assertEquals(s, expected, MimeHeaders.parseDate(s))
        for (s in listOf("", "domani", "Thu, 45 Dec 2026 09:05:00 +0100", "Thu, 24 Dec 2026 09:05:00 +9900")) assertNull(s, MimeHeaders.parseDate(s))
        assertEquals("giovedì 24 dicembre 2026, 9:05", MailPage.dateText(expected, ZoneId.of("Europe/Rome")))
    }

    @Test fun charsets() {
        assertEquals("€", MailCharsets.decode(byteArrayOf(0x80.toByte()), MailCharsets.find("iso-8859-1")))
        for (name in listOf("utf8", "UTF_8", "\"utf-8\"", "cp1252", "win-1251", "ks_c_5601-1987", "gb2312", "x-mac-roman")) assertTrue(name, MailCharsets.find(name) != null)
        assertNull(MailCharsets.find("inventata"))
        assertEquals("città", MailCharsets.decode("città".toByteArray(Charsets.ISO_8859_1)))
        assertEquals("città", MailCharsets.decode("città".toByteArray()))
    }

    @Test fun decoders() {
        val data = ByteArray(10_000) { (it * 31).toByte() }
        assertArrayEquals(data, Base64Decoder(("!" + MailSamples.base64(data).replace("=", "")).byteInputStream()).readBytes())
        assertEquals("unodue", String(Base64Decoder("dW5v ZHVl".byteInputStream()).readBytes()))
        assertEquals("a", String(Base64Decoder("YQ==".byteInputStream()).readBytes()))
        assertEquals("caffè =x lungo=", String(QuotedPrintableDecoder("caff=C3=A8 =x lun=\r\ngo=".byteInputStream()).readBytes()) + "=")
        assertEquals("a==b", String(QuotedPrintableDecoder("a==b".byteInputStream()).readBytes()))
    }

    // righe più lunghe del posto che c'è per tenerle
    @Test fun longLines() {
        val lengths = listOf(0, 10, 128 shl 10, 5, (128 shl 10) - 1, 400_000, 3)
        val file = folder.newFile().apply { writeText(lengths.joinToString("\r\n") { "x".repeat(it) }) }
        LineScanner(file.content(), 0, file.length()).use { lines ->
            for ((i, n) in lengths.withIndex()) {
                assertTrue(lines.read())
                assertEquals("riga $i", n.toLong(), lines.textEnd - lines.at)
                assertTrue(lines.bytes.all { it == 'x'.code.toByte() })
            }
            assertTrue(!lines.read())
            assertEquals(file.length(), lines.next)
        }
    }

    @Test fun sizes() {
        assertEquals(listOf("1 kB", "5 kB", "1 MB", "2,5 MB"), listOf(10L, 5000L, 1_000_000L, 2_460_000L).map(MailPage::sizeText))
    }

    @Test(timeout = 10_000) fun unclosedNotes() {
        assertEquals("(".repeat(60_000), MimeHeaders.parseAddresses("(".repeat(60_000)).single().address)
        assertEquals(listOf("Anna" to "anna@esempio.invalid"), MimeHeaders.parseAddresses("anna@esempio.invalid (Anna)").map { it.name to it.address })
    }

    /** I segni con cui la pagina riconosce i suoi pulsanti non valgono nel corpo di un'email. */
    @Test fun ownMarksOfTheBody() {
        val clean = MailHtml.clean("<div data-attachment=\"0\" DATA-X='1' title=\"a\">Ciao</div>") { null }.html
        assertEquals("<div title=\"a\">Ciao</div>", clean)
    }
}
