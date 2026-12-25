package net.maxeo.casadoc.view.card

import net.maxeo.casadoc.view.card.CardFiles.all
import net.maxeo.casadoc.view.card.CardFiles.file
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class ContactReaderTest {
    private val png = CardFiles.png(120, 120) { x, y ->
        fun inside(cx: Int, cy: Int, r: Int) = (x - cx) * (x - cx) + (y - cy) * (y - cy) < r * r
        if (inside(60, 44, 22) || inside(60, 118, 44)) 0xffffff else 0x3b82c4
    }

    private fun folded(s: String) = s.chunked(70).joinToString("\r\n ")

    private fun open(name: String, bytes: ByteArray) = ContactReader.open(file(name, bytes), name)

    @Test fun version3() {
        val photo = Base64.getEncoder().encodeToString(png)
        val text = """
            BEGIN:VCARD
            VERSION:3.0
            N:Bianchi;Ada;;Dott.ssa;
            FN:Ada Bianchi
            ORG:Officine Inventate;Ufficio prove
            TITLE:Collaudatrice
            TEL;TYPE=CELL:+39 333 000 0001
            TEL;TYPE=WORK,FAX:0541 000002
            item1.TEL:0541 000003
            item1.X-ABLabel:Portineria
            EMAIL;TYPE=INTERNET,WORK:ada@example.com
            ADR;TYPE=HOME:;;Via dei Prati 7;Rimini;RN;47921;Italia
            URL:www.example.com
            BDAY:1985-04-01
            NOTE:Prima riga\nseconda\, con virgola <b>e segni</b> https://example.com/a?b=1&c=2.
        """.trimIndent().replace("\n", "\r\n") + "\r\n" + folded("PHOTO;ENCODING=b;TYPE=PNG:$photo") + "\r\nEND:VCARD\r\n"
        open("Ada.vcf", text.toByteArray()).use { page ->
            val html = page.all()
            for (x in listOf("Ada Bianchi", "Collaudatrice · Officine Inventate, Ufficio prove", "href=\"tel:+393330000001\"", "Fax lavoro", "Portineria", "href=\"mailto:ada@example.com\"", "Via dei Prati 7\n47921 Rimini (RN)\nItalia", "href=\"https://www.example.com\"",
                "1° aprile 1985", "seconda, con virgola &lt;b&gt;", "href=\"https://example.com/a?b=1&amp;c=2\"")) assertTrue(x, x in html)
            assertArrayEquals(png, page.resource("photo/0")!!.bytes)
            assertNull(page.resource("photo/9"))
        }
        CardFiles.survives("Ada.vcf", text.toByteArray(), ContactReader::open)
    }

    @Test fun version21() {
        val text = "BEGIN:VCARD\r\nVERSION:2.1\r\nN;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:Verdi;Nicol=C3=B2\r\nTEL;CELL;PREF:3330000004\r\n" +
            "NOTE;ENCODING=QUOTED-PRINTABLE;CHARSET=ISO-8859-1:perch=E9 la riga =\r\ncontinua=0D=0Aqui\r\nAGENT:\r\nBEGIN:VCARD\r\nFN:Un altro\r\nEND:VCARD\r\nEND:VCARD\r\n"
        val html = open("vecchio.vcf", text.toByteArray()).all()
        for (x in listOf("Nicolò Verdi", "Cellulare", "perché la riga continua", "qui")) assertTrue(x, x in html)
        assertFalse("Un altro" in html)
        // senza dirlo, con gli accenti di Windows
        assertTrue("Niccolò" in open("windows.vcf", "BEGIN:VCARD\nFN:Niccolò\nEND:VCARD\n".toByteArray(charset("windows-1252"))).all())
        assertTrue("Niccolò" in open("utf16.vcf", byteArrayOf(-1, -2) + "BEGIN:VCARD\nFN:Niccolò\nEND:VCARD\n".toByteArray(Charsets.UTF_16LE)).all())
    }

    @Test fun version4() {
        val text = "BEGIN:VCARD\nVERSION:4.0\nFN:Zoe Neri\nTEL;VALUE=uri;TYPE=\"voice,home\":tel:+39-0541-000005\nBDAY:--0229\nPHOTO:data:image/png;base64,${Base64.getEncoder().encodeToString(png)}\nEND:VCARD\n"
        open("quattro.vcf", text.toByteArray()).use { page ->
            for (x in listOf("Zoe Neri", "Telefono casa", "href=\"tel:+390541000005\"", "29 febbraio")) assertTrue(x, x in page.all())
            assertArrayEquals(png, page.resource("photo/0")!!.bytes)
        }
    }

    @Test fun addressBook() {
        val names = listOf("Ada", "Bruno", "Carla", "Dario", "Èlia", "Franca", "Gino", "Ivo", "Lia", "Mara", "Nino", "Olga", "42 Traslochi", "Zeno")
        fun book(n: Int) = (0 until n).joinToString("") { "BEGIN:VCARD\nVERSION:3.0\nFN:${names[it % names.size]} Prova $it\nTEL;TYPE=CELL:+39 333 ${1000000 + it}\nEND:VCARD\n" }.toByteArray()
        open("Rubrica.vcf", book(300)).use { page ->
            assertEquals(listOf("A", "B", "C", "D", "E", "F", "G", "I", "L", "M", "N", "O", "Z", "#"), page.info.parts)
            assertTrue("300 contatti" in page.html(0) && "data-go=\"13\"" in page.html(0))
        }
        open("grande.vcf", book(2500)).use { page ->
            assertEquals("Nel file ci sono 2.500 contatti: qui si vedono i primi 2.000.", page.info.warnings.single())
            assertEquals(2000, Regex("<article").findAll(page.all()).count())
        }
    }

    @Test fun broken() {
        CardFiles.unreadable { open("vuoto.vcf", ByteArray(0)) }
        CardFiles.unreadable { open("altro.vcf", "ciao".toByteArray()) }
    }
}
