package net.maxeo.casadoc.view.mail

import net.maxeo.casadoc.view.PageServer
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.Readers
import net.maxeo.casadoc.view.UnreadableException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Random

class MailReaderTest {
    @get:Rule val folder = TemporaryFolder()

    private fun open(bytes: ByteArray, name: String = "prova.eml"): PageSource = Readers.open(File(folder.newFolder(), name).apply { writeBytes(bytes) }, name)

    private fun PageSource.body(i: Int = 0) = String(resource("body-$i.html")!!.bytes)

    private fun PageSource.extracted(i: Int): ByteArray = folder.newFile().let { extract(i, it); it.readBytes() }

    private fun has(text: String, piece: String) = assertTrue("manca «$piece» in: $text", piece in text)

    @Test fun wholeMail() = open(MailSamples.full()).use { m ->
        val html = m.html(0)
        assertEquals("Preventivo per la città e il più", m.info.parts.single())
        has(html, "<h1>Preventivo per la città e il più</h1>")
        has(html, "Da: Rossi, Anna &lt;anna@esempio.invalid&gt;")
        has(html, "A: Bruno &lt;bruno@esempio.invalid&gt;, Carla Verdi &lt;carla@esempio.invalid&gt;")
        has(html, "Cc: Dario &lt;dario@esempio.invalid&gt;")
        assertFalse("alert" in html)
        // l'immagine che il corpo non usa resta fra gli allegati
        assertEquals(listOf("persa.png", "Preventivo città finale.pdf", "Messaggio allegato.eml"), m.info.attachments.map { it.name })
        assertTrue(m.info.attachments[1].size in 4900L..5100L)
        assertArrayEquals(MailSamples.FILE, m.extracted(1))
        open(m.extracted(2)).use {
            has(it.html(0), "Messaggio allegato")
            has(it.body(), "Testo di dentro")
        }
        val body = m.body()
        has(body, "perch&eacute;")
        has(body, "src=\"img-0-0\"")
        assertArrayEquals(MailSamples.PNG, m.resource("img-0-0")!!.bytes)
        has(body, "Le immagini su internet non si vedono")
        has(body, "href=\"https://esempio.invalid/a?b=1&amp;c=2\"")
        has(body, "<span>Foto lontana</span>")
        has(body, "href=\"#fondo\" target=\"_self\"")
        for (bad in listOf("male", "http://esempio.invalid", "_blank", "Perché no", "Titolo")) assertFalse(bad, bad in body)
        assertNull(m.resource("img-0-9"))
        assertNull(m.resource("img-7-0"))
        assertNull(m.resource("altro"))
    }

    @Test fun plainText() = open(MailSamples.PLAIN.toByteArray()).use { m ->
        has(m.html(0), "mostra l'indirizzo banca@esempio.invalid, ma l'email risulta mandata da ladro@altrove.invalid")
        val body = m.body()
        has(body, "<a href=\"http://www.esempio.invalid/pagina\">www.esempio.invalid/pagina</a>.")
        has(body, "(<a href=\"https://esempio.invalid/a_(b)\">https://esempio.invalid/a_(b)</a>) e")
        has(body, "<a href=\"mailto:info@esempio.invalid\">info@esempio.invalid</a>.")
        has(body, "&lt;script&gt;")
        has(body, "<details><summary>Testo citato</summary><div>Ti andrebbe bene domani?\n<blockquote>Prima domanda\n</blockquote>Grazie\n</div></details>")
        assertFalse("internet" in body)
    }

    @Test fun flowedText() {
        assertEquals("<div class=\"text\">Una riga lunga che continua\nfine\n</div>", MailText.html("Una riga lunga \r\nche continua\r\nfine".replace("\r", ""), true))
    }

    @Test fun appleMail() {
        val mail = MailSamples.full()
        open("${mail.size}      \n".toByteArray() + mail + "<?xml version=\"1.0\"?><plist><string>coda finta</string></plist>".toByteArray(), "1.emlx").use {
            assertEquals(3, it.info.attachments.size)
            assertEquals("Preventivo per la città e il più", it.info.parts.single())
        }
        open("90\nSubject: Corta\nFrom: a@esempio.invalid\n\n${"x".repeat(50)}<plist>".toByteArray(), "2.emlx").use { assertFalse("plist" in it.body()) }
    }

    @Test fun archive() {
        open(MailSamples.mbox(3), "posta.mbox").use { m ->
            assertEquals(listOf("Messaggio 1", "Messaggio 2", "Messaggio 3"), m.info.parts)
            has(m.html(1), "<summary><b>Messaggio 2</b><span>Anna</span>")
            has(m.body(1), "Prima riga 2\n\nFrom qui non comincia niente\n\nFrom Roma con affetto")
        }
        open(MailSamples.mbox(501), "tanta.mbox").use {
            assertEquals(500, it.info.parts.size)
            assertEquals(1, it.info.warnings.size)
            has(it.body(499), "Prima riga 500\n")
        }
    }

    @Test fun outlook() = open(MailSamples.msg(), "prova.msg").use { m ->
        val html = m.html(0)
        has(html, "<h1>Riunione di città</h1>")
        has(html, "Da: Anna Rossi &lt;anna@esempio.invalid&gt;")
        has(html, "A: Bruno &lt;bruno@esempio.invalid&gt;</div>")
        has(html, "Cc: Carla</div>")
        has(html, " 2025, ")
        has(m.body(), "<b>Perché да €</b><img src=\"img-0-0\">")
        assertEquals(listOf("Relazione più lunga.docx", "Il messaggio di prima 😀, con un oggetto abbastanza lungo da andare a capo.eml"), m.info.attachments.map { it.name })
        assertArrayEquals(MailSamples.FILE, m.extracted(0))
        open(m.extracted(1)).use { inner ->
            assertEquals("Il messaggio di prima 😀, con un oggetto abbastanza lungo da andare a capo", inner.info.parts.single())
            has(inner.html(0), "carla@esempio.invalid")
            has(inner.html(0), " 2025, ")
            has(inner.body(), "Testo di dentro è qui")
            assertEquals("dentro.bin", inner.info.attachments.single().name)
            assertArrayEquals(MailSamples.FILE, inner.extracted(0))
        }
    }

    /** I messaggi inoltrati tante volte si aprono uno dentro l'altro, ma quello che se ne estrae resta di una misura ragionevole. */
    @Test fun outlookInsideOutlook() {
        open(MailSamples.nested(5), "prova.msg").use { m ->
            var inner = m.extracted(1)
            repeat(4) { inner = open(inner).use { it.extracted(1) } }
            open(inner).use {
                assertEquals("Messaggio 5", it.info.parts.single())
                assertArrayEquals(MailSamples.FILE, it.extracted(0))
            }
        }
        open(MailSamples.nested(18), "prova.msg").use { m -> assertTrue(m.extracted(1).size < 2_000_000) }
    }

    @Test fun halfAttachmentsDoNotStay() {
        val broken = Content(100) { java.io.SequenceInputStream(ByteArray(50).inputStream(), object : java.io.InputStream() { override fun read() = throw java.io.IOException() }) }
        val target = folder.newFile()
        MailPage(listOf(Mail("", emptyList(), emptyList(), emptyList(), emptyList(), null, emptyList(), listOf(MailFile("a", "", "", broken))))).use { m ->
            assertThrows(UnreadableException::class.java) { m.extract(0, target) }
        }
        assertFalse(target.exists())
    }

    @Test fun outlookBodies() {
        open(MailSamples.msg("__substg1.0_10130102" to "<p>Così</p>".toByteArray()), "a.msg").use { has(it.body(), "<p>Così</p>") }
        open(MailSamples.msg("__substg1.0_1000001F" to "Solo testo più".toByteArray(Charsets.UTF_16LE)), "b.oft").use { has(it.body(), "Solo testo più") }
        open(MailSamples.msg("__substg1.0_10090102" to MailSamples.rtf("{\\rtf1\\ansi{\\fonttbl{\\f0 Arial;}}{\\*\\generator Riched;}\\b Uno\\b0\\par Due}")), "c.msg").use { has(it.body(), "<div class=\"text\">Uno\nDue\n</div>") }
    }

    // l'esempio della specifica MS-OXRTFCP
    @Test fun compressedRtf() {
        val data = "2d0000002b0000004c5a4675f1c5c7a703000a007263706731323542320af32068656c090020627705b06c647d0a800fa0".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertEquals("{\\rtf1\\ansi\\ansicpg1252\\pard hello world}\r\n", String(CompressedRtf.expand(data, 1000)))
        assertEquals(207, CompressedRtf.START.length)
    }

    @Test fun winmail() = open(MailSamples.tnef(MailSamples.tnef()), "winmail.dat").use { m ->
        has(m.html(0), "<h1>Verifica di giovedì</h1>")
        has(m.body(), "Buongiorno dal <b>winmail</b>")
        assertEquals(listOf("Nome lungo è questo.pdf", "Inoltrata.tnef"), m.info.attachments.map { it.name })
        assertArrayEquals(MailSamples.FILE, m.extracted(0))
        open(m.extracted(1), "Inoltrata.tnef").use { assertEquals("Nome lungo è questo.pdf", it.info.attachments.single().name) }
        assertEquals(emptyList<String>(), m.info.warnings)
    }

    @Test fun notMails() {
        for (bytes in listOf(ByteArray(0), "ciao, non sono un'email\nproprio no".toByteArray(), ByteArray(3000) { it.toByte() })) assertThrows(UnreadableException::class.java) { open(bytes) }
        assertThrows(UnreadableException::class.java) { open(net.maxeo.casadoc.view.cfb.CompoundBuilder.build("WordDocument" to ByteArray(10)), "falso.msg") }
    }

    @Test fun unfinishedMail() {
        val mail = MailSamples.full()
        // tagliata a metà del pdf: manca ogni confine finale
        open(mail.copyOf(String(mail, Charsets.ISO_8859_1).indexOf("filename*0*") + 2000)).use {
            has(it.body(), "brochure")
            assertTrue(it.extracted(1).size in 500..2000)
        }
        open("Subject: x\nContent-Type: multipart/mixed; boundary=mai\n\nsolo testo".toByteArray()).use { has(it.body(), "solo testo") }
        open("Subject: x\nContent-Type: multipart/mixed\n\nsolo testo".toByteArray()).use { has(it.body(), "solo testo") }
    }

    @Test(timeout = 60_000) fun damagedFiles() {
        val random = Random(3)
        val samples = listOf(MailSamples.full() to "a.eml", MailSamples.mbox(4) to "b.mbox", MailSamples.msg() to "c.msg", MailSamples.tnef(MailSamples.tnef()) to "winmail.dat")
        for ((good, name) in samples) repeat(150) {
            val bad = if (it % 3 == 0) good.copyOf(random.nextInt(good.size)) else good.clone()
            if (bad.isNotEmpty()) repeat(1 + random.nextInt(12)) { bad[random.nextInt(bad.size)] = random.nextInt(256).toByte() }
            // ogni volta un file nuovo: quello di prima Windows può averlo ancora in mano, per l'antivirus
            val file = File(folder.newFolder(), name).apply { writeBytes(bad) }
            // come lo chiede la pagina: gli errori diventano un messaggio, qui non deve uscire altro
            var source: PageSource? = null
            PageServer({ Readers.open(file, name).also { s -> source = s } }) { null }.use { server ->
                server.answer("open")
                source?.let { s ->
                    for (i in s.info.parts.indices) {
                        s.html(i)
                        s.body(i)
                    }
                    for (i in s.info.attachments.indices) try {
                        s.extract(i, File(folder.root, "allegato"))
                    } catch (_: UnreadableException) {
                    }
                }
            }
        }
    }
}
