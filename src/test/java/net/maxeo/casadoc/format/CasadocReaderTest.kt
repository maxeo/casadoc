package net.maxeo.casadoc.format

import net.maxeo.casadoc.Samples
import net.maxeo.casadoc.Samples.Entry
import net.maxeo.casadoc.Samples.archive
import net.maxeo.casadoc.Samples.entry
import net.maxeo.casadoc.Samples.manifest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream

class CasadocReaderTest {
    @get:Rule val temp = TemporaryFolder()

    private fun open(data: ByteArray) = CasadocReader().read(data.inputStream())
    private fun refused(data: ByteArray): String = assertThrows(CasadocException::class.java) { open(data) }.message!!
    private fun check(expected: String, data: ByteArray) = refused(data).let { assertTrue("«$it» senza «$expected»", expected in it) }
    private val text = entry("testo.md", "x")

    @Test fun validArchivesOpen() {
        val c = open(Samples.valid())
        assertEquals("Domande inventate", c.manifest.title)
        assertEquals("2026-12-18", c.manifest.date)
        assertEquals(Samples.TEXT, c.text)
        assertTrue("images/pianta.jpg" in c.files)
        val full = open(Samples.full())
        assertEquals("a1", full.manifest.audio.single().id)
        assertEquals("b1", full.manifest.attachments.single().id)
        assertEquals("Persona B", open(Samples.visit()).visit!!.people[1].name)
    }

    @Test fun roundTripKeepsEveryByte() {
        for ((i, data) in listOf(Samples.full(), Samples.visit(), Samples.full(kind = "raccolta")).withIndex()) {
            val folder = temp.newFolder("a$i")
            val first = CasadocReader(folder).read(data.inputStream())
            val file = File(temp.root, "$i.casadoc")
            assertEquals(first.digest, CasadocWriter.write(folder, file))
            val again = temp.newFolder("b$i")
            val second = CasadocReader(again).read(file.inputStream())
            assertEquals(first.digest, second.digest)
            assertEquals(first.files.toSet(), second.files.toSet())
            for (name in first.files) assertArrayEquals(name, File(folder, name).readBytes(), File(again, name).readBytes())
        }
    }

    @Test fun signatureContainerAndDamage() {
        check("CASADOC", archive(manifest(), text, magic = ByteArray(0)))
        check("CASADOC", byteArrayOf(0x50, 0x4b, 3, 4, 0, 0, 0, 0, 0, 0))
        check("CASADOC", ByteArray(0))
        check("Contenitore versione 2", archive(manifest(), text, container = 2))
        check("rovinato", CasadocFormat.MAGIC + byteArrayOf(1, -1, -1, -1, 0, 0x13))
        val good = Samples.full()
        // troncato in qualunque punto: mai un'eccezione diversa, mai accettato
        for (n in listOf(9, 10, 12, 500, 600, 5000, good.size / 2, good.size - 1500, good.size - 1)) check("rovinato", good.copyOf(n))
        // un byte cambiato: o si rifiuta, o era in un contenuto; mai un altro genere di errore
        for (at in 9 until good.size step 97) {
            val b = good.copyOf().also { it[at] = (it[at] + 41).toByte() }
            try { open(b) } catch (e: CasadocException) { /* va bene */ }
        }
    }

    @Test fun brokenSourceIsNotABrokenFile() {
        val data = Samples.full()
        val source = object : InputStream() {
            var at = 0
            override fun read() = if (at < 3000) data[at++].toInt() and 0xff else throw IOException("scheda tolta")
        }
        assertTrue("non si riesce a leggere" in assertThrows(CasadocException::class.java) { CasadocReader().read(source) }.message!!)
    }

    @Test fun tarHeaders() {
        fun damaged(change: (ByteArray) -> Unit): ByteArray {
            val tar = Samples.tar(manifest(), text)
            change(tar)
            return CasadocFormat.MAGIC + 1 + java.io.ByteArrayOutputStream().also { StoredBrotliOutputStream(it).use { b -> b.write(tar) } }.toByteArray()
        }
        open(damaged {})
        check("rovinato", damaged { it[0] = 'X'.code.toByte() })   // somma di controllo
        check("rovinato", damaged { "99999999999".toByteArray().copyInto(it, 124); Samples.fixChecksum(it, 0) })
        // misura enorme o negativa nella forma binaria
        check("troppo grande", damaged { it[124] = 0x80.toByte(); for (i in 128..135) it[i] = 0; it[129] = 1; Samples.fixChecksum(it, 0) })
        check("rovinato", damaged { it[124] = 0x80.toByte(); for (i in 128..135) it[i] = -1; Samples.fixChecksum(it, 0) })
    }

    @Test fun maliciousPaths() {
        for (name in listOf("../fuori.md", "images/../../chiave", "/etc/passwd", "images\\pianta.jpg", "C:/Windows/x.jpg", "extensions/x/../../chiave",
            "images/pi\u00e0nta.jpg", "images/a\nb.jpg", ""))
            check("Percorso non ammesso", archive(manifest(), text, Entry(name, Samples.JPEG)))
    }

    @Test fun linksAndDevices() {
        for (type in listOf('1', '2', '3', '4', '6', '7', 'x', 'g', 'L', 'K'))
            check("solo file normali e cartelle", archive(manifest(), text, Entry("images/pianta.jpg", ByteArray(0), type)))
    }

    @Test fun unexpectedAndRepeatedEntries() {
        for (name in listOf("script.js", "images/disegno.svg", "images/sotto/pianta.jpg", "mimetype", "extensions/Maiuscolo/x.json", "extensions/x",
            "audio/a.exe", "attachments/sotto/x.pdf", "extensions/a/b/c/d/e/f/g/h/i.txt"))
            check("Voce non prevista", archive(manifest(), text, Entry(name, Samples.JPEG)))
        check("Cartella non prevista", archive(manifest(), text, Entry("altro/", ByteArray(0), '5')))
        check("Voce ripetuta", archive(manifest(), text, text))
        check("Voce ripetuta", archive(manifest(), text, Entry("extensions/x/a", ByteArray(3)), Entry("extensions/x/A", ByteArray(3))))
        // un file che fa anche da cartella
        check("Voce ripetuta", archive(manifest(), text, Entry("extensions/x/a", ByteArray(3)), Entry("extensions/x/a/b", ByteArray(3))))
        check("Voce ripetuta", archive(manifest(), text, Entry("extensions/x/a/b", ByteArray(3)), Entry("extensions/x/a", ByteArray(3))))
        open(archive(Entry("images/", ByteArray(0), '5'), Entry("extensions/x/vuota/", ByteArray(0), '5'), manifest(), text))
    }

    @Test fun limitsAndSpace() {
        check("troppo grande: oltre 1 MB", archive(manifest(), Entry("testo.md", ByteArray(1024 * 1024 + 1) { 'a'.code.toByte() })))
        check("troppo grande: oltre 1 MB", archive(Entry("casadoc.json", ByteArray(2 * 1024 * 1024))))
        val big = Entry("images/a.jpg", Samples.JPEG + ByteArray(11 * 1024 * 1024))
        check("superano 20 MB", archive(manifest(), text, big, Entry("images/b.jpg", big.data)))
        // lo spazio si guarda prima di scrivere, sulla misura dichiarata
        val folder = temp.newFolder()
        val reader = CasadocReader(folder, freeSpace = { CasadocReader.RESERVE + 2000 })
        assertTrue("spazio" in assertThrows(StorageException::class.java) { reader.read(Samples.full().inputStream()) }.message!!)
        assertTrue(folder.walkTopDown().filter { it.isFile }.all { it.length() <= 2000 })
        assertThrows(CasadocCancelled::class.java) { CasadocReader(progress = { it < 5000 }).read(Samples.full().inputStream()) }
    }

    @Test fun manifestTypesAndLists() {
        check("versione 2", Samples.archive(manifest(version = "2"), text))
        check("versione dev'essere", archive(manifest(version = "\"1\""), text))
        check("titolo", archive(entry("casadoc.json", """{"formato":"casadoc","versione":1}"""), text))
        check("formato", archive(entry("casadoc.json", """{"formato":"epub","versione":1,"titolo":"x"}"""), text))
        check("JSON non valido", archive(entry("casadoc.json", "{'formato':1}"), text))
        check("JSON non valido", archive(entry("casadoc.json", "[".repeat(5000)), text))
        check("un oggetto", archive(entry("casadoc.json", "[]"), text))
        check("Manca casadoc.json", archive(text))
        check("Manca testo.md", archive(manifest()))
        assertNull(open(archive(manifest(kind = "raccolta"), entry("voci.json", "{}"))).text)
        check("non è JSON", archive(manifest(), text, entry("voci.json", "{")))
        check("non è davvero un'immagine", archive(manifest(), text, entry("images/finta.png", "<svg onload=alert(1)>")))
        val audio = ""","audio":[{"id":"a","file":"audio/a.webm","titolo":"x","inizio":"2026-12-18T10:00:00Z","durata_s":1}]"""
        check("non è davvero un audio", archive(manifest(audio), text, entry("audio/a.webm", "MZ")))
        check("non è nell'elenco audio", archive(manifest(), text, Entry("audio/b.webm", Samples.WEBM)))
        check("non è nell'elenco allegati", archive(manifest(), text, Entry("attachments/b.webm", Samples.WEBM)))
        check("manca il file audio/a.webm", archive(manifest(audio), text))
        check("UTF-8", archive(manifest(), Entry("testo.md", byteArrayOf(0xc3.toByte(), 0x28))))
        check("richiede dev'essere un elenco", Samples.valid(extra = ""","richiede":"caselle""""))
        check("inizio come", archive(manifest(audio.replace("2026-12-18T10:00:00Z", "ieri")), text, Entry("audio/a.webm", Samples.WEBM)))
        check("durata_s", archive(manifest(audio.replace("\"durata_s\":1", "\"durata_s\":1e999")), text, Entry("audio/a.webm", Samples.WEBM)))
        check("file come", archive(manifest(audio.replace("audio/a.webm", "audio/../a.webm")), text))
        check("data come", archive(entry("casadoc.json", """{"formato":"casadoc","versione":1,"titolo":"x","data":"2026-02-30"}"""), text))
        assertEquals(listOf("lavagna"), open(Samples.valid(extra = ""","richiede":["caselle","lavagna"]""")).manifest.unknownFeatures)
    }

    @Test fun wrongVisits() {
        fun wrong(reason: String, from: String, to: String) {
            assertTrue(from, from in Samples.VISIT)
            check(reason, Samples.visit(Samples.VISIT.replaceFirst(from, to)))
        }
        wrong("version 2", "\"version\":1", "\"version\":2")
        wrong("version", "\"version\":1", "\"version\":\"1\"")
        wrong("non è fra le persone", "\"person\":\"a\"", "\"person\":\"nessuno\"")
        wrong("people.1: id", "\"id\":\"a\"", "\"id\":\"../a\"")
        wrong("people.1: un oggetto", "\"people\":[", "\"people\":[null,")
        wrong("color", "#112233", "red;background:url(x)")
        wrong("audio: l'id", "\"audio\":\"prima\"", "\"audio\":\"altro\"")
        wrong("obbligatorio con più d'uno", "\"audio\":\"prima\",", "")
        wrong("end non prima di start", "\"start\":0", "\"start\":9")
        wrong("un numero", "\"end\":5", "\"end\":1e999")
        wrong("un numero", "\"start\":0", "\"start\":-1")
        wrong("turns.1.clean", "Nella prima parte.", "x".repeat(20_001))
        wrong("summary", "\"Tutto bene.\"", "[\"x\"]")
        wrong("ripetuto", "\"id\":\"t2\"", "\"id\":\"t1\"")
        wrong("todos.1.when", "2026-12-23T10:30", "domani")
        wrong("listening «x»", "\"prima\":\"audio/uno-ascolto.ogg\"", "\"x\":\"audio/uno-ascolto.ogg\"")
        wrong("listening «prima»", "\"audio/uno-ascolto.ogg\"", "\"../documento.json\"")
        wrong("listening «prima»", "\"audio/uno-ascolto.ogg\"", "\"audio/due.webm\"")
        wrong("vaccinations.1.date", "\"version\":1", "\"version\":1,\"vaccinations\":[{\"date\":\"ieri\",\"vaccine\":\"x\"}]")
        wrong("works.1.kind", "\"version\":1", "\"version\":1,\"works\":[{\"date\":\"2026-11-14\",\"kind\":\"x\",\"description\":\"y\"}]")
        check("manca il file audio/uno-ascolto.ogg", Samples.visit(listening = null))
        check("«lavagna»", Samples.visit(extra = Samples.VISIT_AUDIO + ""","richiede":["lavagna"]"""))
        for (x in listOf(Entry("images/pianta.jpg", Samples.JPEG), entry("extensions/lavagna/x.json", "{}"), entry("altro.json", "{}")))
            check("una visita può avere solo", Samples.visit(more = listOf(x)))
        check("Manca visit.json", archive(manifest(kind = "visita")))
    }
}
