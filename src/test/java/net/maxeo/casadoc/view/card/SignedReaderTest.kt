package net.maxeo.casadoc.view.card

import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.view.card.CardFiles.all
import net.maxeo.casadoc.view.card.CardFiles.file
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.util.Base64

class SignedReaderTest {
    private val ada = SignedFiles.Person("Ada", "Bianchi", "BNCDAA80A41H294X", 1001)
    private val bruno = SignedFiles.Person("Bruno", "Neri", "NREBRN80A01H294X", 1002, rsa = false)
    private val pdf = "%PDF-1.4 finto ".toByteArray() + ByteArray(5000) { (it * 7).toByte() }

    private fun open(name: String, bytes: ByteArray) = SignedReader.open(file(name, bytes), name, ZoneId.of("Europe/Rome"))

    private fun good(html: String) = Regex("badge good").findAll(html).count()

    @Test fun signed() {
        val bytes = SignedFiles.envelope(pdf, ada, bruno)
        open("Contratto.pdf.p7m", bytes).use { page ->
            val html = page.all()
            assertEquals(2, good(html))
            for (x in listOf("Ada Bianchi", "BNCDAA80A41H294X", "Bruno Neri", "Ente Finto spa · Ente Finto Firma Qualificata", "dal 1° gennaio 2025 al 1° gennaio 2028", "3 marzo 2026, 10:30", "non revocato qui non si controlla", "Apri «Contratto.pdf»")) assertTrue(x, x in html)
            assertEquals("Contratto.pdf", page.info.attachments.single().name)
            assertEquals(pdf.size.toLong(), page.info.attachments.single().size)
            val target = file("estratto.pdf", "")
            page.extract(0, target)
            assertArrayEquals(pdf, target.readBytes())
        }
        CardFiles.survives("Contratto.pdf.p7m", bytes, SignedReader::open)
    }

    @Test fun otherWritings() {
        val binary = SignedFiles.envelope(pdf, ada)
        val base64 = Base64.getMimeEncoder().encode(binary)
        val all = mapOf("base64" to base64, "pem" to "-----BEGIN PKCS7-----\n".toByteArray() + base64 + "\n-----END PKCS7-----\n".toByteArray(), "ber" to SignedFiles.chunked(pdf, ada), "senza attributi" to SignedFiles.envelope(pdf, ada, attributes = false))
        for ((kind, bytes) in all) open("$kind.p7m", bytes).use { page ->
            assertEquals(kind, 1, good(page.all()))
            // l'estensione che manca si capisce dal contenuto
            assertEquals("$kind.pdf", page.info.attachments.single().name)
            val target = file("estratto.pdf", "")
            page.extract(0, target)
            assertArrayEquals(kind, pdf, target.readBytes())
        }
        CardFiles.survives("ber.p7m", all.getValue("ber"), SignedReader::open)
    }

    @Test(timeout = 5_000) fun signatureInManyPieces() {
        val scattered = SignedFiles.Person("Carla", "Verdi", "VRDCRL80A41H294X", 9).apply { pieces = 490_000 }
        open("a.pdf.p7m", SignedFiles.envelope(pdf, scattered)).use { assertEquals(0, good(it.all())) }
    }

    /** Un p7m rinominato: il PDF si riconosce, e si ricompone anche se è a pezzi. */
    @Test fun pdfWithoutTheSignedExtension() {
        for (bytes in listOf(SignedFiles.envelope(pdf, ada), SignedFiles.chunked(pdf, ada))) {
            assertEquals(FileKind.PDF, FileTypes.kindOf(bytes.copyOf(FileTypes.HEAD), "fattura.pdf"))
            assertEquals(FileKind.PAGE, FileTypes.kindOf(bytes.copyOf(FileTypes.HEAD), "fattura.pdf.p7m"))
            assertArrayEquals(pdf, Envelope(SourceBytes(bytes)).stream().use { it.readBytes() })
            assertArrayEquals(pdf, Envelope(SourceBytes(bytes)).stream().use { s -> generateSequence { s.read().takeIf { it >= 0 }?.toByte() }.toList().toByteArray() })
        }
        assertEquals(FileKind.OTHER, FileTypes.kindOf(SignedFiles.envelope("altro".toByteArray(), ada), "fattura.pdf"))
    }

    @Test fun nested() {
        val inner = SignedFiles.envelope(pdf, ada)
        for ((name, content) in listOf("doppia.pdf.p7m.p7m" to inner, "mista.pdf.p7m" to Base64.getMimeEncoder().encode(inner))) open(name, SignedFiles.envelope(content, bruno)).use { page ->
            val html = page.all()
            assertEquals(2, good(html))
            assertTrue(html.indexOf("Firma esterna") < html.indexOf("Bruno Neri") && html.indexOf("Bruno Neri") < html.indexOf("Firma sul documento") && html.indexOf("Firma sul documento") < html.indexOf("Ada Bianchi"))
            assertEquals(name.substringBefore('.') + ".pdf", page.info.attachments.single().name)
        }
    }

    @Test fun wrong() {
        val changed = open("cambiato.pdf.p7m", SignedFiles.envelope(pdf, ada, shown = pdf.copyOf().also { it[100] = 1 })).use { it.all() }
        assertTrue("Il file è cambiato dopo la firma" in changed && good(changed) == 0)
        // il certificato di un altro con gli stessi dati ma un'altra chiave
        val swapped = replace(SignedFiles.envelope(pdf, ada), ada.certificate, SignedFiles.Person("Ada", "Bianchi", "BNCDAA80A41H294X", 1001).certificate)
        assertTrue("La firma non corrisponde" in open("scambiato.pdf.p7m", swapped).use { it.all() })
        val detached = open("separata.pdf.p7m", SignedFiles.envelope(pdf, ada, shown = null)).use { it.info.attachments.size to it.all() }
        assertEquals(0, detached.first)
        assertTrue("solo la firma" in detached.second && "Firma non controllata" in detached.second)
    }

    private fun replace(all: ByteArray, old: ByteArray, new: ByteArray): ByteArray {
        assertEquals(old.size, new.size)
        val at = (0..all.size - old.size).first { i -> old.indices.all { all[i + it] == old[it] } }
        return all.copyOf().also { new.copyInto(it, at) }
    }

    @Test fun invoice() = open("IT00000000000_00001.xml.p7m", SignedFiles.envelope(InvoiceTest.ORDINARY.toByteArray(), ada)).use { page ->
        val html = page.all()
        assertTrue("Fattura n. 12/A" in html && good(html) == 1)
        assertEquals(listOf("IT00000000000_00001.xml", "rapporto.txt"), page.info.attachments.map { it.name })
        assertTrue("data-attachment=\"1\">Apri «rapporto.txt»" in html)
        assertFalse("data-attachment=\"2\"" in html)
        val target = file("rapporto.txt", "")
        page.extract(1, target)
        assertEquals("ciao", target.readText())
    }

    @Test fun broken() {
        CardFiles.unreadable { open("vuoto.p7m", ByteArray(0)) }
        CardFiles.unreadable { open("testo.p7m", "ciao".toByteArray()) }
        CardFiles.unreadable { open("zeri.p7m", byteArrayOf(0x30, 0x80.toByte()) + ByteArray(100)) }
    }
}
