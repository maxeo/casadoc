package net.maxeo.casadoc.view.text

import net.maxeo.casadoc.view.PageServer
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.Searchable
import net.maxeo.casadoc.view.TextHit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextSearchTest {
    // circa 600 kB: tre parti
    private val long = buildString {
        append("Zafferano in cima\n")
        repeat(3000) { append("riga $it di un testo lungo abbastanza da stare in più parti, con parole qualunque\n") }
        append("in mezzo c'è lo zafferano\n")
        repeat(3000) { append("riga $it di un testo lungo abbastanza da stare in più parti, con parole qualunque\n") }
        append("ultima riga con ZAFFERANO\n")
    }

    private fun <T> open(name: String, bytes: ByteArray, use: (PageSource) -> T): T = withFile(name, bytes) { f -> TextReader.open(f, name).use(use) }

    private fun PageSource.every(query: String): List<TextHit> {
        val hits = ArrayList<TextHit>()
        var from = 0
        while (from >= 0) {
            val step = (this as Searchable).search(query, from)
            hits += step.hits
            from = step.next
        }
        return hits
    }

    /** Il testo al posto del risultato, letto da quello che la pagina disegna. */
    private fun PageSource.shown(hit: TextHit): String {
        val lines = Regex("<span class=\"l(?: i)?\">(.*?)(?:<br>)?</span>(?=<span class=\"l|</pre>)").findAll(html(hit.part)).map { plain(it.groupValues[1]) }.toList()
        return lines[hit.line].substring(hit.column, hit.column + hit.length)
    }

    @Test fun `si trova nella prima parte, in mezzo e nell'ultima, senza badare alle maiuscole`() = open("a.txt", long.toByteArray()) { s ->
        assertTrue(s.info.searchable)
        val hits = s.every("zafferano")
        assertEquals(3, hits.size)
        assertEquals(0, hits.first().part)
        assertEquals(s.info.parts.size - 1, hits.last().part)
        assertTrue(hits[1].part in 1 until s.info.parts.size - 1)
        assertEquals(listOf("Zafferano", "zafferano", "ZAFFERANO"), hits.map { s.shown(it) })
        assertEquals(emptyList<TextHit>(), s.every("introvabile"))
        assertEquals(-1, (s as Searchable).search("", 0).next)
    }

    @Test fun `un giro si ferma e il successivo riprende da dove era`() {
        var time = 0L
        // l'orologio corre: ogni giro fa una parte sola
        val first = TextSearch.step("x", 0, 3, now = { time.also { time += 1_000_000_000 } }) { listOf("x$it") }
        assertEquals(1, first.next)
        assertEquals(listOf(0), first.hits.map { it.part })
        val last = TextSearch.step("x", 2, 3) { listOf("x$it") }
        assertEquals(-1, last.next)
        assertEquals(listOf(2), last.hits.map { it.part })
    }

    @Test fun `non più di diecimila risultati`() {
        val step = TextSearch.step("a", 0, 5) { listOf("a".repeat(7000)) }
        assertEquals(TextSearch.MAX_HITS, step.hits.size)
        assertEquals(-1, step.next)
    }

    @Test fun `un testo in UTF-16`() = open("a.txt", byteArrayOf(0xff.toByte(), 0xfe.toByte()) + long.toByteArray(Charsets.UTF_16LE)) { s ->
        assertEquals(listOf("Zafferano", "zafferano", "ZAFFERANO"), s.every("zafferano").map { s.shown(it) })
    }

    @Test fun `con gli a capo di Windows e dei vecchi Mac le righe sono le stesse`() {
        for (ending in listOf("\r\n", "\r")) {
            open("a.txt", long.replace("\n", ending).toByteArray()) { s -> assertEquals(listOf("Zafferano", "zafferano", "ZAFFERANO"), s.every("zafferano").map { s.shown(it) }) }
        }
    }

    // «é» e «à» sono unite, «e\u0301» ha l'accento a parte
    private fun found(query: String, vararg lines: String) = TextSearch.step(query, 0, 1) { listOf(lines.joinToString("\n")) }.hits
        .map { it.line to lines[it.line].substring(it.column, it.column + it.length) }

    @Test fun `gli accenti non contano, né nel testo né nella parola cercata`() {
        val lines = arrayOf("perché perche", "perche\u0301, poi PERCHÉ", "PERCHE\u0301 città citta\u0300")
        val all = listOf(0 to "perché", 0 to "perche", 1 to "perche\u0301", 1 to "PERCHÉ", 2 to "PERCHE\u0301")
        for (query in listOf("perche", "perché", "perche\u0301", "PERCHÈ")) assertEquals(query, all, found(query, *lines))
        assertEquals(listOf(2 to "città", 2 to "citta\u0300"), found("citta", *lines))
    }

    @Test fun `dopo un accento staccato le colonne sono ancora quelle del testo`() {
        val hits = TextSearch.step("qui", 0, 1) { listOf("e\u0301 gia\u0300 qui e qui\nqui sotto") }.hits
        assertEquals(listOf(0 to 8, 0 to 14, 1 to 0), hits.map { it.line to it.column })
    }

    @Test fun `il greco e la ë russa sì, le lettere diverse no`() {
        assertEquals(listOf(0 to "Άλφα"), found("αλφα", "Άλφα"))
        assertEquals(listOf(0 to "ёлка", 0 to "елка"), found("елка", "ёлка елка"))
        assertEquals(emptyList<Pair<Int, String>>(), found("мои", "мой"))
        assertEquals(emptyList<Pair<Int, String>>(), found("か", "が"))
        assertEquals(listOf(0 to "𝄞 (a+b)?"), found("𝄞 (a+b)?", "𝄞 (a+b)? ab"))
    }

    @Test fun `il limite vale anche con gli accenti`() {
        val step = TextSearch.step("e", 0, 3, now = { 0L }) { listOf("é e\u0301 ".repeat(4000)) }
        assertEquals(TextSearch.MAX_HITS, step.hits.size)
        assertEquals(-1, step.next)
    }

    @Test fun `nel log una voce su più righe conta i caratteri dall'inizio della voce`() {
        val records = listOf("INFO\nniente", "ERROR\nperche\u0301 no, perché sì")
        val hits = TextSearch.step("perche", 0, 1, split = false) { records }.hits
        assertEquals(listOf(1, 1), hits.map { it.line })
        assertEquals(listOf("perche\u0301", "perché"), hits.map { records[it.line].substring(it.column, it.column + it.length) })
    }

    @Test fun `in una riga spezzata si trova nelle due parti`() = open("a.txt", ("zafferano " + "parola ".repeat(80_000) + "zafferano").toByteArray()) { s ->
        val hits = s.every("zafferano")
        assertEquals(2, hits.size)
        assertEquals(listOf(0, 0), hits.map { it.line })
        assertTrue(hits[1].part > 0)
        assertEquals(listOf("zafferano", "zafferano"), hits.map { s.shown(it) })
    }

    @Test fun `i caratteri speciali restano testo, colorati o no`() {
        val line = "if (a<b && c>\"d\") { x = '</span>' } // <img src=x onerror=alert(1)>"
        for (name in listOf("a.txt", "a.kt", "a.diff", "a.xyz.html")) open(name, "$line\n\n$line\n".repeat(2000).toByteArray()) { s ->
            for (query in listOf("<img src=x onerror=alert(1)>", "&& c>\"d\"", "</span>")) {
                val hits = (s as Searchable).search(query, 0).hits
                assertTrue("$name $query", hits.isNotEmpty())
                for (hit in hits.take(3)) assertEquals(name, query, s.shown(hit))
            }
        }
    }

    @Test fun `un file di una parte sola resta alla ricerca del browser`() = open("a.txt", "zafferano".toByteArray()) { s -> assertFalse(s.info.searchable) }

    @Test fun `nel log una riga è una voce, com'è scritta nella pagina`() {
        val log = "2026-01-01 10:00:00 ERROR guasto <grave> {\"motivo\":\"zafferano mancante nel magazzino\"}\n  at a.b(C.kt:1)\n" +
            "2026-01-01 10:00:01 INFO tutto bene\n".repeat(8000) + "2026-01-01 10:00:02 WARN poco zafferano\n"
        open("a.log", log.toByteArray()) { s ->
            val hits = s.every("zafferano")
            assertEquals(2, hits.size)
            for (hit in hits) {
                val records = s.html(hit.part).split("<div class=\"r ").drop(1).map { plain(it.substringAfter('>')) }
                assertEquals("zafferano", records[hit.line].substring(hit.column, hit.column + hit.length))
            }
        }
    }

    @Test fun `con un albero davanti le parti della pagina vengono dopo`() {
        val json = (0 until 8000).joinToString(",", "[", "]") { "\n{\"numero\": $it, \"voce\": \"parola qualunque\"}" }.replace("7999, \"voce\": \"parola qualunque\"", "7999, \"voce\": \"zafferano\"")
        open("a.json", json.toByteArray()) { s ->
            val hits = s.every("zafferano")
            assertEquals(1, hits.size)
            assertEquals(s.info.parts.size - 1, hits[0].part)
            assertEquals("zafferano", s.shown(hits[0]))
        }
    }

    @Test fun `la pagina chiede la ricerca al lettore`() = withFile("a.txt", long.toByteArray()) { f ->
        PageServer({ TextReader.open(f, "a.txt") }) { null }.use { server ->
            assertTrue("\"searchable\":true" in server.answer("open").bytes.decodeToString())
            val answer = server.answer("search", mapOf("text" to "Zafferano in", "from" to "0")).bytes.decodeToString()
            assertEquals("""{"hits":[[0,0,0,12]],"next":-1}""", answer)
        }
    }
}
