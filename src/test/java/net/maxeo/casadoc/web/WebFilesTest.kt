package net.maxeo.casadoc.web

import net.maxeo.casadoc.backup.BackupHeader
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.format.text
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.Socket
import java.security.MessageDigest
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Gestire e aprire i file dal browser: caricamenti ripresi, annulla, cestino, visori ed editor, contro il server vero. */
class WebFilesTest {
    @get:Rule val temp = TemporaryFolder()
    private lateinit var kit: WebKit
    private lateinit var b: Browser
    private val top get() = "phone:${Memory(kit.phone, "").id}/"

    @Before fun start() {
        kit = WebKit(temp.root)
        File(kit.phone, "Foto").mkdirs()
        File(kit.phone, "nota.txt").writeText("ciao")
        b = kit.inside()
    }

    @After fun stop() = kit.close()

    private fun of(vararg all: Pair<String, JsonValue?>) = JsonObject(*all)
    private fun say(text: String) = JsonText(text)
    private fun list(vararg all: JsonValue) = JsonArray(all.toList())
    private fun number(n: Int) = JsonNumber(n.toLong())
    private fun JsonObject.number(name: String) = (this[name] as JsonNumber).raw.toLong()
    private fun phone(path: String) = File(kit.phone, path)
    private fun bin(at: String) = (b.get("/api/bin", "at" to at).json["items"] as JsonArray).items.map { it as JsonObject }
    private fun undo() = b.post("/api/undo").text.trim().lines().last().let { Json.parse(it) as JsonObject }
    private fun random(size: Int) = ByteArray(size).also { Random(3).nextBytes(it) }
    private fun zip(vararg all: Pair<String, String>) = ByteArrayOutputStream().also { out -> ZipOutputStream(out).use { z -> for ((name, text) in all) { z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry() } } }.toByteArray()
    private fun open(at: String, vararg more: Pair<String, JsonValue?>) = b.post("/api/open", of("at" to say(at), *more))
    private val leftovers get() = kit.phone.walkTopDown().filter { it.isFile && "${File.separator}.Casadoc${File.separator}" in it.path && "cestino" !in it.path }.toList() +
        kit.work.walkTopDown().filter { it.isFile } + File(kit.vault.root, "library/.temp").listFiles().orEmpty()

    /** Manda solo i primi [sent] byte di quello che annuncia, e poi cade. */
    private fun broken(id: String, bytes: ByteArray, from: Int, sent: Int) {
        Socket(HERE, kit.server.port).use { s ->
            s.getOutputStream().write(("POST /api/upload?id=$id&from=$from HTTP/1.1\r\nHost: ${kit.server.host}\r\nOrigin: ${b.origin}\r\nX-CasaDoc: ${b.sign}\r\nContent-Length: ${bytes.size - from}\r\n" +
                "Cookie: ${b.cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }}\r\n\r\n").toByteArray())
            s.getOutputStream().write(bytes, from, sent)
            Thread.sleep(200)
        }
        for (i in 1..100) if (kit.site.busy) Thread.sleep(50)
        assertFalse(kit.site.busy)
    }

    // ---------------------------------------------------------------- caricare

    /** Cade due volte, si riprende da dov'era, e finché non è intero non si vede da nessuna parte. */
    @Test fun aBrokenUploadGoesOn() {
        val bytes = random(3_000_000)
        for (at in listOf(top, "docs")) {
            val id = b.part(at, "grande.bin", bytes.size.toLong()).json["id"].text!!
            broken(id, bytes, 0, 1_000_000)
            val have = b.get("/api/part", "id" to id).json.number("have")
            assertTrue("$have", have in 1L..1_000_000L)
            assertFalse("grande.bin" in b.list(at))
            assertTrue(Browser.items(b.get("/api/search", "at" to at.substringBefore(':'), "q" to "grande")).isEmpty())
            // da un punto sbagliato non si scrive niente, e si dice quello giusto
            for (bad in listOf(0L, have + 1, 9_999_999L)) b.fill(id, bad, byteArrayOf(1)).let {
                assertEquals(409, it.status)
                assertEquals(have, it.json.number("have"))
            }
            broken(id, bytes, have.toInt(), 500_000)
            val then = b.get("/api/part", "id" to id).json.number("have").toInt()
            assertTrue(then > have)
            b.fill(id, then.toLong(), bytes.copyOfRange(then, bytes.size)).let {
                assertEquals(it.text, 200, it.status)
                assertTrue(it.json.yes("done"))
            }
            assertArrayEquals(bytes, b.get("/api/file", "at" to b.list(at).getValue("grande.bin")).bytes)
            // la risposta si è persa e il browser ci riprova: non se ne fa un altro
            assertTrue(b.fill(id, 0, ByteArray(10)).json.yes("done"))
            assertEquals(1, b.list(at).keys.count { "grande" in it })
        }
        assertTrue(leftovers.toString(), leftovers.isEmpty())
    }

    /** Il collegamento si spegne e si riaccende, per esempio cambiando rete: gli arrivi restano. */
    @Test fun anUploadOutlivesTheSite() {
        val bytes = random(100_000)
        val id = b.part(top, "a.bin", bytes.size.toLong()).json["id"].text!!
        broken(id, bytes, 0, 40_000)
        kit.site.close()
        val have = b.get("/api/part", "id" to id).json.number("have").toInt()
        assertTrue(have > 0)
        assertTrue(b.fill(id, have.toLong(), bytes.copyOfRange(have, bytes.size)).json.yes("done"))
        assertArrayEquals(bytes, phone("a.bin").readBytes())
    }

    /** Uno solo non toglie il posto agli altri, e quello che lascia a metà non resta per sempre. */
    @Test fun uploadsAreCountedForEach() {
        fun begin(who: Browser, n: Int) = who.part(top, "x$n.txt", 10)
        val ids = (1..Uploads.EACH).map { begin(b, it).json["id"].text!! }
        begin(b, 0).let {
            assertEquals(409, it.status)
            assertNotNull(it.json["error"].text)
        }
        val other = kit.inside()
        assertEquals(200, begin(other, 0).status)
        b.post("/api/part/drop", of("id" to say(ids[0])))
        assertEquals("finito uno ce n'è posto per un altro", 200, begin(b, 0).status)
        // uscendo i suoi se ne vanno, quelli degli altri no
        b.post("/api/leave")
        assertEquals(404, other.get("/api/part", "id" to ids[1]).status)
        assertEquals(1, leftovers.size)
        // scollegato dal telefono: lo si aspetta un po', e rientrando riprende
        fun out() = kit.access.guests.forEach(kit.access::disconnect)
        val id = other.part(top, "a.bin", 4).json["id"].text!!
        out()
        kit.uploads.tidy()
        kit.time.addAndGet(Uploads.AWAY - 60_000)
        kit.uploads.tidy()
        val again = kit.inside()
        assertEquals(409, again.fill(id, 2, ByteArray(2)).status)
        assertTrue(again.fill(id, 0, ByteArray(4)).json.yes("done"))
        kit.time.addAndGet(120_000)
        kit.uploads.tidy()
        assertTrue(leftovers.toString(), leftovers.isEmpty())
    }

    /** Quelli di chi è uscito lasciano il posto anche prima. */
    @Test fun abandonedUploadsMakeRoom() {
        for (i in 1..5) kit.inside().let { g -> repeat(Uploads.EACH) { n -> assertEquals(200, g.part(top, "$i-$n.txt", 10).status) } }
        assertEquals(429, b.part(top, "mio.txt", 10).status)
        kit.access.guests.first { it.sign != b.sign }.let(kit.access::disconnect)
        assertEquals(200, b.part(top, "mio.txt", 10).status)
        assertEquals(100, leftovers.size)
    }

    @Test fun moreThanSaidIsRefused() {
        val id = b.part(top, "a.bin", 10).json["id"].text!!
        assertEquals(400, b.fill(id, 0, ByteArray(20)).status)
        assertFalse(phone("a.bin").exists())
        assertEquals(400, b.post("/api/part", of("at" to say(top), "name" to say("a"), "size" to number(-1), "how" to say("ask"))).status)
        assertEquals(400, b.post("/api/part", of("at" to say(top), "name" to say("a"), "size" to number(1), "how" to say("sopra"))).status)
        assertEquals(404, b.fill("x", 0, ByteArray(1)).status)
    }

    /** Un nome già preso si chiede; sostituire mette quello di prima nel Cestino. */
    @Test fun aTakenNameIsAsked() {
        for ((at, name) in listOf(top to "nota.txt", "docs" to "foglio.txt")) {
            if (at == "docs") kit.library.createFile("ciao".byteInputStream(), name, null)
            b.part(at, name, 5, "ask").json.let {
                assertTrue(it.yes("taken"))
                assertEquals(4, it.number("size"))
                assertNull(it["id"])
            }
            assertEquals("ciao", b.get("/api/file", "at" to b.list(at).getValue(name)).text)
            assertNotEquals(name, b.upload(at, name, "altra".toByteArray(), "both").json["name"].text)
            assertEquals("ciao", b.get("/api/file", "at" to b.list(at).getValue(name)).text)
            assertEquals(name, b.upload(at, name, "nuova".toByteArray(), "replace").json["name"].text)
            assertEquals("nuova", b.get("/api/file", "at" to b.list(at).getValue(name)).text)
            assertEquals("quello di prima si ritrova", listOf(name), bin(at.substringBefore(':')).map { it["name"].text })
            // annullando torna lui
            undo()
            assertEquals("ciao", b.get("/api/file", "at" to b.list(at).getValue(name)).text)
        }
    }

    /** Due arrivi insieme con lo stesso nome, tutti e due partiti quando era libero: nessuno dei due si perde. */
    @Test fun twoUploadsWithTheSameName() {
        for (at in listOf(top, "docs")) {
            val ids = List(2) { b.part(at, "uguale.txt", 1, "ask").json["id"].text!! }
            ids.mapIndexed { i, id -> Thread { b.fill(id, 0, "$i".toByteArray()) }.apply { start() } }.forEach { it.join() }
            val all = b.list(at).filterKeys { "uguale" in it }
            assertEquals(all.toString(), 2, all.size)
            assertEquals(setOf("0", "1"), all.values.map { b.get("/api/file", "at" to it).text }.toSet())
        }
    }

    /** I primi caricamenti in una memoria nuova partono insieme: la cartella di lavoro la fa uno solo, e agli altri va bene. */
    @Test fun manyStartTogether() {
        for (round in 1..5) {
            phone(".Casadoc").deleteRecursively()
            val all = java.util.Collections.synchronizedList(ArrayList<Int>())
            List(8) { i -> Thread { all += b.upload(top, "$round-$i.txt", byteArrayOf(1)).status }.apply { start() } }.forEach { it.join() }
            assertEquals(List(8) { 200 }, all)
        }
    }

    @Test fun aDroppedUploadIsGone() {
        val id = b.part(top, "a.bin", 100).json["id"].text!!
        assertEquals(1, leftovers.size)
        assertEquals(200, b.post("/api/part/drop", of("id" to say(id))).status)
        assertTrue(leftovers.isEmpty())
        assertEquals(404, b.get("/api/part", "id" to id).status)
        assertEquals(404, b.fill(id, 0, ByteArray(100)).status)
    }

    /** Il file sparisce a chi carica anche quando è un travestimento: la copia di sicurezza si riconosce da quello che c'è dentro. */
    @Test fun backupsDoNotArriveInPieces() {
        val bytes = BackupHeader.MAGIC + ByteArray(100)
        for (at in listOf(top, "docs")) {
            val id = b.part(at, "innocente.txt", bytes.size.toLong()).json["id"].text!!
            broken(id, bytes, 0, 20)
            val have = b.get("/api/part", "id" to id).json.number("have").toInt()
            assertEquals(409, b.fill(id, have.toLong(), bytes.copyOfRange(have, bytes.size)).status)
            assertNotNull(b.get("/api/part", "id" to id).json["error"].text)
            assertFalse("innocente.txt" in b.list(at))
        }
        assertTrue(leftovers.toString(), leftovers.isEmpty())
    }

    /** Più di due gigabyte, interrotto oltre il punto in cui un numero a 32 bit non basta più. */
    @Test fun aVeryLargeFileArrives() {
        val size = 2_300_000_000L
        val piece = random(1 shl 20)
        // ogni pezzo comincia col suo numero: due scambiati si vedrebbero
        fun write(from: Long, to: Long, put: (ByteArray, Int) -> Unit) {
            var at = from
            while (at < to) {
                val i = (at shr 20).toInt()
                val inside = (at and 0xfffff).toInt()
                val p = piece.copyOf().also { p -> repeat(4) { k -> p[k] = (i shr (k * 8)).toByte() } }
                val n = minOf(to - at, (p.size - inside).toLong()).toInt()
                put(if (inside == 0) p else p.copyOfRange(inside, p.size), n)
                at += n
            }
        }
        val id = b.part(top, "enorme.bin", size).json["id"].text!!
        fun send(from: Long, to: Long): Socket = Socket(HERE, kit.server.port).also { s ->
            val out = s.getOutputStream()
            out.write("POST /api/upload?id=$id&from=$from HTTP/1.1\r\nHost: ${kit.server.host}\r\nOrigin: ${b.origin}\r\nX-CasaDoc: ${b.sign}\r\nConnection: close\r\nContent-Length: ${size - from}\r\nCookie: ${b.cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }}\r\n\r\n".toByteArray())
            write(from, to) { p, n -> out.write(p, 0, n) }
        }
        send(0, 2_200_000_000L).close()
        for (i in 1..200) if (kit.site.busy) Thread.sleep(50)
        val have = b.get("/api/part", "id" to id).json.number("have")
        assertTrue("$have", have > Int.MAX_VALUE)
        send(have, size).use { s ->
            s.soTimeout = 60_000
            assertTrue(s.getInputStream().buffered().answer().json.yes("done"))
        }
        assertEquals(size, phone("enorme.bin").length())
        val wanted = MessageDigest.getInstance("SHA-256").also { d -> write(0, size) { p, n -> d.update(p, 0, n) } }.digest()
        val got = MessageDigest.getInstance("SHA-256").also { d -> phone("enorme.bin").inputStream().use { i -> val x = ByteArray(1 shl 20); while (true) { val n = i.read(x); if (n < 0) break; d.update(x, 0, n) } } }.digest()
        assertArrayEquals(wanted, got)
        b.get("/api/file", "at" to b.list(top).getValue("enorme.bin"), headers = listOf("Range" to "bytes=2299999990-")).let {
            assertEquals(206, it.status)
            assertEquals(10, it.bytes.size)
        }
    }

    // ---------------------------------------------------------------- annullare, cestino, posti

    @Test fun everythingCanBeUndone() {
        phone("a.txt").writeText("a")
        val before = b.list(top)
        val at = before.getValue("a.txt")
        fun same(what: String) {
            assertEquals(what, 1, undo().number("count"))
            assertEquals(what, before.keys, b.list(top).keys)
            assertEquals(what, "a", phone("a.txt").readText())
            assertTrue(what, phone("Foto").list()!!.isEmpty())
        }
        b.post("/api/move", ats(at, to = top + "Foto"))
        assertFalse(phone("a.txt").exists())
        same("sposta")
        b.post("/api/copy", ats(at, to = top + "Foto"))
        assertTrue(phone("Foto/a.txt").exists())
        same("copia")
        b.post("/api/trash", ats(at))
        assertFalse(phone("a.txt").exists())
        same("elimina")
        b.post("/api/rename", of("at" to say(at), "name" to say("b.txt")))
        assertTrue(phone("b.txt").exists())
        same("rinomina")
        b.post("/api/folder", of("at" to say(top), "name" to say("Nuova")))
        same("cartella")
        b.upload(top, "c.txt", "c".toByteArray())
        same("carica")
        undo().let {
            assertEquals(0, it.number("count"))
            assertNotNull(it["error"].text)
        }
        // ognuno annulla il suo
        b.post("/api/trash", ats(at))
        val other = kit.inside()
        assertTrue(""""count":0""" in other.post("/api/undo").text)
        same("il suo")
    }

    @Test fun documentsAreUndoneToo() {
        val folder = b.post("/api/folder", of("at" to say("docs"), "name" to say("Casa"))).json["at"].text!!
        val id = kit.library.create("Spesa").also { kit.library.saveText(it, "latte") }
        val at = "docs:i/$id"
        b.post("/api/move", ats(at, to = folder))
        assertTrue("Spesa" in b.list(folder))
        undo()
        assertTrue("Spesa" in b.list("docs"))
        b.post("/api/trash", ats(at))
        undo()
        assertEquals("latte", b.get("/api/text", "at" to at).text)
        b.post("/api/rename", of("at" to say(at), "name" to say("Altro")))
        undo()
        assertTrue("Spesa" in b.list("docs"))
        b.post("/api/trash", ats(folder))
        undo()
        assertTrue("Casa" in b.list("docs"))
    }

    /** Una cartella intera caricata è un passo solo. */
    @Test fun oneUploadIsOneStep() {
        val folder = b.post("/api/folder", of("at" to say(top), "name" to say("Gita"), "free" to JsonBool(true), "batch" to say("g"))).json["at"].text!!
        for (i in 1..3) b.upload(folder, "$i.txt", "$i".toByteArray(), batch = "g")
        b.upload(top, "dopo.txt", "x".toByteArray(), batch = "h")
        undo()
        assertEquals(setOf("Foto", "nota.txt", "Gita"), b.list(top).keys)
        undo()
        assertEquals(setOf("Foto", "nota.txt"), b.list(top).keys)
    }

    @Test fun theBinGivesBack() {
        phone("Foto/mare.txt").writeText("mare")
        kit.library.create("Spesa").let { b.post("/api/trash", ats("docs:i/$it")) }
        b.post("/api/trash", ats(top + "Foto/mare.txt", top + "nota.txt"))
        val all = bin("phone")
        assertEquals(setOf("mare.txt", "nota.txt"), all.map { it["name"].text }.toSet())
        assertTrue(all.single { it["name"].text == "mare.txt" }["from"].text!!.endsWith("Foto"))
        val at = all.single { it["name"].text == "mare.txt" }["at"].text!!
        // dal cestino si ripristina e basta
        for (path in listOf("file", "text", "picture", "list")) assertEquals(path, 404, b.get("/api/$path", "at" to at).status)
        assertEquals(404, open(at).status)
        assertTrue(""""count":1""" in b.post("/api/restore", ats(at)).text)
        assertEquals("mare", phone("Foto/mare.txt").readText())
        assertTrue(""""count":1""" in b.post("/api/restore", ats(bin("docs").single()["at"].text!!)).text)
        assertEquals("Spesa", kit.library.list().single().title)
        for (bad in listOf("phone:bin/x", "phone:bin/../nota.txt", at, "docs:b/x", "docs:b/../..", top + "nota.txt")) b.post("/api/restore", ats(bad)).let { assertTrue("$bad ${it.text}", it.status == 404 || """"count":0""" in it.text) }
    }

    /** Un documento col lucchetto nel Cestino: da qui non si vede e non si ripristina, e si dice che c'è. */
    @Test fun lockedThingsStayInTheBin() {
        val id = kit.library.create("Analisi segrete")
        kit.library.trash(id)
        kit.locked = setOf(id)
        b.get("/api/bin", "at" to "docs").let {
            assertFalse(it.text, "Analisi" in it.text || id in it.text)
            assertTrue(it.json.yes("locked"))
        }
        assertTrue(b.post("/api/restore", ats("docs:b/$id")).let { it.status == 404 || """"count":0""" in it.text })
        assertTrue(kit.library.list().isEmpty())
    }

    @Test fun placesSayWhereThingsAre() {
        val spots = b.get("/api/spots").json
        val memory = (spots["phone"] as JsonArray).items.first() as JsonObject
        assertEquals(top, memory["at"].text)
        assertTrue(memory.number("total") >= memory.number("free") && memory.number("free") > 0)
        assertFalse("il percorso vero non serve a nessuno", kit.phone.path.replace("\\", "\\\\") in b.get("/api/spots").text)
    }

    @Test fun betweenTheTwoPartsThingsAreCopied() {
        phone("Foto/dentro").mkdirs()
        phone("Foto/dentro/a.txt").writeText("a")
        kit.library.create("Spesa").also { kit.library.saveText(it, "latte") }
        assertTrue(""""count":2""" in b.post("/api/copy", ats(top + "Foto", top + "nota.txt", to = "docs")).text)
        assertEquals(setOf("Spesa", "Foto", "nota.txt"), b.list("docs").keys)
        assertEquals("a", b.get("/api/file", "at" to b.list(b.list(b.list("docs").getValue("Foto")).getValue("dentro")).getValue("a.txt")).text)
        undo()
        assertEquals(setOf("Spesa"), b.list("docs").keys)
        assertTrue(""""count":1""" in b.post("/api/copy", ats(b.list("docs").getValue("Spesa"), to = top)).text)
        assertTrue(phone("Spesa.casadoc").length() > 0)
        assertEquals(409, b.post("/api/move", ats(top + "nota.txt", to = "docs")).status)
        assertTrue(leftovers.toString(), leftovers.isEmpty())
    }

    @Test fun aTakenFolderIsAsked() {
        for (at in listOf(top, "docs")) {
            if (at == "docs") kit.library.createFolder("Foto", null)
            val a = b.post("/api/folder", of("at" to say(at), "name" to say("Foto"), "ask" to JsonBool(true))).json
            assertEquals(b.list(at).getValue("Foto"), a["taken"].text)
            assertNotNull(b.post("/api/folder", of("at" to say(at), "name" to say("Altra"), "ask" to JsonBool(true))).json["at"].text)
        }
    }

    // ---------------------------------------------------------------- aprire

    @Test fun everythingOpensTheRightWay() {
        phone("pagina.html").writeText("<!doctype html><html><body><h1>Ciao</h1></body></html>")
        phone("a.zip").writeBytes(zip("dentro/uno.txt" to "uno"))
        phone("a.jpg").writeBytes(byteArrayOf(-1, -40, -1, -32) + ByteArray(50))
        phone("a.bin").writeBytes(random(500))
        phone("a.pdf").writeText("%PDF-1.4\n")
        phone("a.csv").writeText("a;b\n1;2\n")
        kit.library.create("Spesa").also { kit.library.saveText(it, "latte") }
        fun kind(at: String) = open(at).let { a -> assertEquals(a.text, 200, a.status); a.json["kind"].text to a.json.yes("edit") }
        assertEquals("page" to true, kind(top + "nota.txt"))
        assertEquals("page", kind(top + "pagina.html").first)
        assertEquals("archive" to false, kind(top + "a.zip"))
        assertEquals("image" to false, kind(top + "a.jpg"))
        assertEquals("pdf" to false, kind(top + "a.pdf"))
        assertEquals("page" to true, kind(top + "a.csv"))
        assertEquals("none" to false, kind(top + "a.bin"))
        assertEquals("note" to true, kind(b.list("docs").getValue("Spesa")))
        // conta quello che c'è dentro, non il nome
        phone("finta.jpg").writeText("%PDF-1.4\n")
        assertEquals("none", kind(top + "finta.jpg").first)
        for (bad in listOf(top, top + "Foto", top + "../outside/x", top + ".Casadoc", "docs", "phone:bin/x", "in:x", "x:y")) assertEquals(bad, 404, open(bad).status)
    }

    /** La cornice ha solo il suo biglietto: con quello legge il suo file, e nient'altro. */
    @Test fun theFrameReadsOnlyItsFile() {
        val id = open(top + "nota.txt").json["id"].text!!
        val index = b.framed(id)
        assertEquals(200, index.status)
        val rule = index.header("content-security-policy")!!
        assertTrue(rule, rule.startsWith("sandbox allow-scripts;") && "default-src 'none'" in rule && "form-action 'none'" in rule && "frame-ancestors http://${kit.server.host}" in rule)
        assertFalse("allow-same-origin" in rule)
        for (part in Regex("(?:script|connect|img|style|font|media|frame)-src ([^;]*)").findAll(rule)) assertFalse(part.value, Regex("http://[^ ]*(?<!/view/$id/)( |$)").containsMatchIn(part.groupValues[1]))
        for (path in listOf("page.js", "page.css", "host.js", "foreign.js", "texts.js", "open", "part/0")) b.framed(id, path).let {
            assertEquals(path, 200, it.status)
            assertEquals("*", it.header("access-control-allow-origin"))
            assertNull(path, it.header("set-cookie"))
        }
        assertTrue("ciao" in b.framed(id, "part/0").text)
        for (path in listOf("start.js", "../../api/list", "%2e%2e/%2e%2e/api/list", "..%2f..%2fpage.js", "index.html", "editor.js", "x")) assertTrue(path, b.framed(id, path).status in setOf(400, 404))
        for (bad in listOf("x", id.dropLast(1), "")) assertTrue(bad, b.framed(bad).status in setOf(401, 404))
        assertEquals(405, Browser(b.port).send("POST", "/view/$id/open", ByteArray(0), "Origin" to b.origin).status)
        // l'origine di nessuno vale solo lì
        for (path in listOf("/api/state", "/api/list?at=docs", "/", "/page.js")) assertEquals(path, 403, b.send("GET", path, null, "Origin" to "null").status)
        assertEquals(403, b.send("POST", "/view/$id/open", ByteArray(0), "Origin" to "null").status)
        // un altro entrato non la chiude, e uscendo il biglietto non vale più
        assertEquals(404, kit.inside().post("/api/close", of("id" to say(id))).status)
        assertEquals(200, b.framed(id, "open").status)
        b.post("/api/leave")
        assertEquals(401, b.framed(id, "open").status)
    }

    /** Una pagina scritta da altri: dei suoi script non ne parte nessuno, nemmeno sapendo com'è fatta la nostra. */
    @Test fun aHostilePageCannotRun() {
        phone("ostile.html").writeText("<!doctype html><html><head><base href='http://evil.example/'><script nonce='x'>parent.postMessage(1,'*')</script><link rel=preconnect href='http://evil.example'></head><body onload='alert(1)'>" +
            "<script>alert(1)</script><iframe src='http://evil.example'></iframe><form action='http://evil.example'><input></form><p>Testo</p></body></html>")
        val id = open(top + "ostile.html").json["id"].text!!
        assertEquals("flow", b.framed(id, "open").json["layout"].text)
        val part = b.framed(id, "part/0").text
        assertTrue(part, "sandbox=\"allow-scripts\"" in part)
        assertFalse("allow-same-origin" in part || "allow-top-navigation" in part)
        val src = Regex("<iframe[^>]* src=\"([^\"]+)\"").find(part)!!.groupValues[1]
        val a = b.framed(id, src)
        val rule = a.header("content-security-policy")!!
        val nonce = Regex("script-src 'nonce-([^']+)'").find(rule)!!.groupValues[1]
        assertTrue(rule, rule.startsWith("sandbox allow-scripts;") && "connect-src" !in rule && "default-src 'none'" in rule)
        assertEquals("uno script solo col suo numero", 1, Regex("nonce=\"${Regex.escape(nonce)}\"").findAll(a.text).count())
        assertNotEquals("ogni volta un numero nuovo", rule, b.framed(id, src).header("content-security-policy"))
        assertFalse(a.text, Regex("<link[^>]*preconnect", RegexOption.IGNORE_CASE).containsMatchIn(a.text))
        assertFalse("allow-same-origin" in rule)
    }

    /** Un file ostile non apre nemmeno un collegamento in anticipo, che la regola della cornice non ferma, comunque lo scriva. */
    @Test fun aHostilePageConnectsNowhere() {
        val out = "http://evil.example"
        val tricks = listOf("<link rel=preconnect href=$out>", "<link data-x=\" rel='stylesheet'>\" rel=preconnect href='$out'>", "<LINK/rel='dns-prefetch'/href='$out'>", "<link\nrel=stylesheet rel=preconnect href='$out' x='>'>",
            "<link rel='stylesheet preconnect' href='$out'>", "<link rel=preconnect rel=stylesheet href='$out'>", "<p title=\"<link rel=stylesheet href='><link rel=preconnect href=$out>'>\">", "<!-- <link rel=stylesheet href='--><link rel=preconnect href=$out>'> -->",
            "<iframe srcdoc=\"&lt;link rel=preconnect href='$out'&gt;\"></iframe>", "<IFRAME =x srcdoc='&#60;link rel=preconnect href=$out>'></iframe>", "<meta http-equiv=refresh content='0;url=$out'>", "<link http-equiv=refresh content='0;url=$out'>",
            "<svg><link rel=preconnect href='$out'/></svg>", "<template shadowrootmode=open><link rel=preconnect href='$out'></template>", "<link rel=preconnect href='$out'")
        for (where in listOf<(String) -> String>({ "<!doctype html><html><head>$it</head><body><p>Testo</p></body></html>" }, { "$it<html><head></head><body><p>Testo</p></body></html>" }, { "<p>Testo</p>$it" })) for (trick in tricks) {
            phone("ostile.html").writeText(where(trick))
            val id = open(top + "ostile.html").json["id"].text!!
            b.framed(id, "open")
            val text = b.framed(id, Regex("<iframe[^>]* src=\"([^\"]+)\"").find(b.framed(id, "part/0").text)!!.groupValues[1]).text
            // un link è nostro o non c'è; una cornice ha già il suo contenuto, e un meta il suo ordine
            for (m in Regex("<(link|iframe|meta)[\\s/>]", RegexOption.IGNORE_CASE).findAll(text)) assertTrue("$trick\n$text", listOf("<link rel=\"stylesheet\" href=\"", "<iframe srcdoc=&#32; ", "<meta http-equiv=x ").any { text.startsWith(it, m.range.first) })
            for (m in Regex("<link rel=\"stylesheet\" href=\"([^\"]*)\"([^>]*)>").findAll(text)) assertTrue(trick, '<' !in m.groupValues[1] && '>' !in m.groupValues[1] && m.groupValues[2].isEmpty())
            b.post("/api/close", of("id" to say(id)))
        }
    }

    /** I fogli di stile restano, scritti da noi. */
    @Test fun styleSheetsAreKept() {
        assertEquals("<link rel=\"stylesheet\" href=\"m1?a=1&amp;b\" media=\"print\"><p>", ForeignPage.closed("<link type='text/css' media=print href='m1?a=1&amp;b' rel=StyleSheet /><p>"))
        assertEquals("<link rel=\"stylesheet\" href=\"m1\">", ForeignPage.closed("<link rel=stylesheet href=m1 media='x\"onload'>"))
        assertEquals("<p>a<b</p>", ForeignPage.closed("<p>a<b</p>"))
        // tanti tag mai chiusi non devono costare
        val since = System.nanoTime()
        for (tag in listOf("<link a ", "<link a=", "<link a='", "<link a=\"", "<link a='<link b=\"", "<link/")) ForeignPage.closed(tag.repeat(500_000))
        assertTrue(System.nanoTime() - since < 20_000_000_000)
    }

    @Test fun whatEntersTheVaultCloses() {
        val file = kit.library.createFile("riga".byteInputStream(), "a.txt", null)
        val id = open("docs:i/$file").json["id"].text!!
        b.framed(id, "open")
        assertTrue("riga" in b.framed(id, "part/0").text)
        kit.site.forget(listOf(kit.library.file(file)!!))
        assertTrue(b.framed(id, "part/0").status in setOf(401, 404))
        phone("a.zip").writeBytes(zip("uno.txt" to "uno"))
        val archive = open(top + "a.zip").json["id"].text!!
        val inner = b.post("/api/inside", of("id" to say(archive), "path" to say("uno.txt"))).json["at"].text!!
        assertEquals("uno", b.get("/api/file", "at" to inner).text)
        kit.site.forget(listOf(phone("a.zip")))
        assertEquals(404, b.get("/api/archive", "id" to archive).status)
        assertEquals(404, b.get("/api/file", "at" to inner).status)
        // cancellato sul telefono, non si legge più nemmeno da qui
        val note = open(top + "nota.txt").json["id"].text!!
        phone("nota.txt").delete()
        assertEquals(404, b.framed(note, "part/0").status)
        for (i in 1..40) if (leftovers.isNotEmpty()) Thread.sleep(50)
        assertTrue(leftovers.toString(), leftovers.isEmpty())
    }

    @Test fun archivesAreLookedInto() {
        phone("a.zip").writeBytes(zip("uno.txt" to "uno", "sotto/due.html" to "<script>alert(1)</script>", "sotto/copia.casadocbackup" to "x", "../fuori.txt" to "fuori", "innocente.jpg" to String(BackupHeader.MAGIC, Charsets.ISO_8859_1)))
        val id = open(top + "a.zip").json["id"].text!!
        fun inside(path: String) = b.get("/api/archive", "id" to id, "path" to path).json.let { a -> (a["items"] as JsonArray).items.map { (it as JsonObject)["name"].text!! } }
        assertTrue(inside("").containsAll(listOf("uno.txt", "sotto")))
        assertEquals(listOf("due.html"), inside("sotto"))
        fun take(path: String) = b.post("/api/inside", of("id" to say(id), "path" to say(path)))
        val at = take("sotto/due.html").json["at"].text!!
        // è un file come gli altri: una pagina si scarica o si apre chiusa, e non si modifica
        assertTrue(b.get("/api/file", "at" to at).header("content-disposition")!!.startsWith("attachment"))
        assertFalse(open(at).json.yes("edit"))
        for (path in listOf("trash", "move", "rename", "zip")) b.post("/api/$path", of("at" to if (path == "rename") say(at) else list(say(at)), "to" to say(top), "name" to say("x"))).let { assertTrue("$path ${it.text}", it.status in setOf(404, 409) || """"count":0""" in it.text) }
        for (bad in listOf("sotto", "x", "", "../../nota.txt")) assertEquals(bad, 404, take(bad).status)
        assertEquals("solo chi l'ha aperto", 404, kit.inside().get("/api/archive", "id" to id).status)
        assertEquals(setOf("Foto", "nota.txt", "a.zip"), b.list(top).keys)
    }

    @Test fun pagesOfAPdfWithoutAReader() {
        phone("a.pdf").writeText("%PDF-1.4\n")
        var closed = false
        kit.leaves = {
            object : Leaves {
                override val count = 2
                override fun size(index: Int) = if (index == 0) 100 to 200 else null
                override fun image(index: Int, side: Int) = if (index == 0) byteArrayOf(9) else null
                override fun close() { closed = true }
            }
        }
        val id = open(top + "a.pdf", "leaves" to JsonBool(true)).json.also { assertEquals("leaves", it["kind"].text) }["id"].text!!
        b.get("/api/leaf", "id" to id, "n" to "0").let {
            assertEquals("image/webp", it.header("content-type"))
            assertArrayEquals(byteArrayOf(9), it.bytes)
        }
        for (n in listOf("1", "2", "-1")) assertEquals(n, 404, b.get("/api/leaf", "id" to id, "n" to n).status)
        assertEquals(400, b.get("/api/leaf", "id" to id, "n" to "x").status)
        b.post("/api/close", of("id" to say(id)))
        for (i in 1..40) if (!closed) Thread.sleep(50)
        assertTrue(closed)
    }

    // ---------------------------------------------------------------- modificare

    private fun edit(at: String, asText: Boolean = false) = b.post("/api/edit", of("at" to say(at), "text" to JsonBool(asText)))
    private fun save(at: String, digest: String, vararg more: Pair<String, JsonValue?>) = b.post("/api/save", of("at" to say(at), "digest" to say(digest), *more))

    @Test fun aTextIsSavedAsItWas() {
        val at = top + "nota.txt"
        phone("nota.txt").writeBytes(byteArrayOf(-1, -2) + "uno\r\ndue\r\n".toByteArray(Charsets.UTF_16LE))
        val e = edit(at).json
        val index = b.framed(e["id"].text!!)
        assertEquals(200, index.status)
        assertTrue("start.js" in index.text)
        assertTrue("uno\\ndue" in b.framed(e["id"].text!!, "start.js").text)
        val s = save(at, e["digest"].text!!, "text" to say("uno\ndue\ntre\n")).json
        assertEquals("codifica e a capo restano", "uno\r\ndue\r\ntre\r\n", phone("nota.txt").readBytes().let { String(it, 2, it.size - 2, Charsets.UTF_16LE) })
        assertEquals("uno\r\ndue\r\ntre\r\n", s["base"].text)
        // ancora, con l'impronta nuova
        assertNotNull(save(at, s["digest"].text!!, "text" to say("x\n")).json["digest"].text)
        assertTrue(save(at, e["digest"].text!!, "text" to say("vecchia\n")).json.yes("conflict"))
    }

    /** Cambiato sul telefono mentre lo si modificava qui: nessuna delle due versioni si perde. */
    @Test fun bothVersionsAreKept() {
        val note = "docs:i/" + kit.library.create("Spesa").also { kit.library.saveText(it, "latte") }
        val file = "docs:i/" + kit.library.createFile("ciao".byteInputStream(), "foglio.txt", null)
        for (at in listOf(top + "nota.txt", note, file)) {
            val e = edit(at).json
            when (at) {
                note -> kit.library.saveText(at.drop(7), "dal telefono")
                file -> kit.library.replaceFile(at.drop(7), "dal telefono".toByteArray()) { true }
                else -> phone("nota.txt").writeText("dal telefono")
            }
            assertTrue(at, save(at, e["digest"].text!!, "text" to say("dal browser")).json.yes("conflict"))
            assertEquals("dal telefono", b.get("/api/text", "at" to at).text)
            val s = save(at, e["digest"].text!!, "text" to say("dal browser"), "both" to JsonBool(true), "base" to e["base"]).json
            assertEquals("dal telefono", b.get("/api/text", "at" to at).text)
            assertNotEquals(at, s["at"].text)
            assertEquals("dal browser", b.get("/api/text", "at" to s["at"].text!!).text)
            // da lì in poi si scrive in quella
            assertNotNull(save(s["at"].text!!, s["digest"].text!!, "text" to say("ancora")).json["digest"].text)
            assertEquals("ancora", b.get("/api/text", "at" to s["at"].text!!).text)
        }
        assertTrue(leftovers.toString(), leftovers.isEmpty())
    }

    @Test fun aTableKeepsWhatIsNotTouched() {
        val at = top + "a.csv"
        phone("a.csv").writeText("nome;\"età\"\r\nAda;36\r\nBice;41\r\n")
        val e = edit(at).json
        assertEquals("""[["nome","età"],["Ada","36"],["Bice","41"]]""", Json.compact((e["table"] as JsonObject)["rows"]!!))
        val steps = list(list(say("set"), number(1), number(1), say("37;5")), list(say("row"), number(3)), list(say("set"), number(3), number(0), say("Carlo")), list(say("no_row"), number(2)))
        val s = save(at, e["digest"].text!!, "steps" to steps, "separator" to say(";")).json
        assertEquals("nome;\"età\"\r\nAda;\"37;5\"\r\nCarlo;\r\n", phone("a.csv").readText())
        assertEquals(phone("a.csv").readText(), s["base"].text)
        for (bad in listOf(list(say("set"), number(9), number(0), say("x")), list(say("set"), number(0), number(500), say("x")), list(say("no_row"), number(-1)), list(say("boh")), list())) assertEquals(Json.compact(bad), 400, save(at, s["digest"].text!!, "steps" to list(bad), "separator" to say(";")).status)
        // come testo
        assertNotNull(edit(at, asText = true).json["id"].text)
    }

    /** Quello che non si apre in modifica non si riscrive nemmeno chiedendolo a mano. */
    @Test fun onlyTextsAreSaved() {
        val pdf = "%PDF-1.4\n1 0 obj<</Type/Catalog>>endobj\ntrailer<</Root 1 0 R>>\n%%EOF\n"
        phone("contratto.pdf").writeText(pdf)
        val inside = "docs:i/" + kit.library.createFile(pdf.byteInputStream(), "contratto.pdf", null)
        for (at in listOf(top + "contratto.pdf", inside)) {
            assertEquals(409, edit(at).status)
            for (more in listOf(arrayOf(), arrayOf("both" to JsonBool(true), "base" to say(pdf)))) assertEquals(409, save(at, digest(pdf.toByteArray()), "text" to say("perso"), *more).status)
            assertEquals(pdf, b.get("/api/file", "at" to at).text)
        }
        assertEquals(1, b.list(top).keys.count { "contratto" in it })
        assertTrue(bin("phone").isEmpty() && bin("docs").isEmpty())
    }

    /** Quello che c'era prima si ritrova nel Cestino: una volta sola, finché a riscriverlo è chi l'ha scritto. */
    @Test fun whatIsRewrittenGoesToTheBin() {
        val note = "docs:i/" + kit.library.create("Spesa").also { kit.library.saveText(it, "prima") }
        val file = "docs:i/" + kit.library.createFile("prima".byteInputStream(), "foglio.txt", null)
        phone("Foto/riga.txt").writeText("prima")
        for (at in listOf(top + "Foto/riga.txt", note, file)) {
            val side = at.substringBefore(':')
            val before = bin(side).size
            var s = save(at, edit(at).json["digest"].text!!, "text" to say("uno")).json
            s = save(at, s["digest"].text!!, "text" to say("due")).json
            assertEquals(at, before + 1, bin(side).size)
            // l'ha cambiato qualcun altro: anche la sua versione resta
            when (at) {
                note -> kit.library.saveText(at.drop(7), "telefono")
                file -> kit.library.replaceFile(at.drop(7), "telefono".toByteArray()) { true }
                else -> phone("Foto/riga.txt").writeText("telefono")
            }
            save(at, digest("telefono".toByteArray()), "text" to say("tre"))
            assertEquals("tre", b.get("/api/text", "at" to at).text)
            val all = bin(side)
            assertEquals(at, before + 2, all.size)
            // ripristinati stanno accanto a quello di adesso
            val folder = if (side == "docs") "docs" else top + "Foto"
            b.post("/api/restore", ats(*all.map { it["at"].text!! }.toTypedArray()))
            val texts = (b.get("/api/list", "at" to folder).json["items"] as JsonArray).items.map { it as JsonObject }.filter { !it.yes("folder") }.map { b.get("/api/text", "at" to it["at"].text!!).text }
            assertTrue("$at $texts", texts.containsAll(listOf("prima", "telefono", "tre")))
        }
        assertTrue(leftovers.toString(), leftovers.isEmpty())
    }

    /** I passi sulla tabella sono contati, e così quanto può crescere: una richiesta piccola non dà ore di lavoro. */
    @Test fun tableStepsHaveALimit() {
        val at = top + "a.csv"
        phone("a.csv").writeText("a;b\n")
        val digest = edit(at).json["digest"].text!!
        fun ask(steps: List<JsonValue>) = save(at, digest, "steps" to JsonArray(steps), "separator" to say(";"))
        val pair = listOf(list(say("column"), number(0)), list(say("no_column"), number(0)))
        ask(List(2_501) { pair }.flatten()).let {
            assertEquals(409, it.status)
            assertNotNull(it.json["error"].text)
        }
        // 4000 righe di 2 caselle ci stanno, di 6 no
        ask(List(4_000) { list(say("row"), number(0)) } + List(4) { list(say("column"), number(0)) }).let {
            assertEquals(409, it.status)
            assertNotNull(it.json["error"].text)
        }
        assertEquals("a;b\n", phone("a.csv").readText())
        // il peggio che si può chiedere, e quello che fa chi lavora tanto
        val since = System.nanoTime()
        assertEquals(200, ask(List(4_990) { list(say("row"), number(0)) } + List(5) { pair }.flatten()).status)
        assertTrue(System.nanoTime() - since < 20_000_000_000)
    }

    @Test fun onlyTextsAreEdited() {
        phone("a.bin").writeBytes(random(500))
        phone("a.zip").writeBytes(zip("uno.txt" to "uno"))
        phone("lungo.txt").writeText("x".repeat(5_000_000))
        for (name in listOf("a.bin", "a.zip", "lungo.txt")) {
            assertEquals(name, 409, edit(top + name).status)
            assertFalse(name, open(top + name).json.yes("edit"))
        }
        for (bad in listOf(top, top + "Foto", top + "../outside/x.txt", top + ".Casadoc/x", "docs", "phone:bin/x")) {
            assertEquals(bad, 404, edit(bad).status)
            assertEquals(bad, 404, save(bad, "x", "text" to say("x")).status)
        }
        assertEquals(400, save(top + "nota.txt", edit(top + "nota.txt").json["digest"].text!!).status)
        assertEquals("ciao", phone("nota.txt").readText())
        kit.held = { net.maxeo.casadoc.l10n.UiText.plain("in uso") }
        val id = kit.library.create("Spesa")
        val e = edit("docs:i/$id").json
        assertEquals("aperto sul telefono", 409, save("docs:i/$id", e["digest"].text!!, "text" to say("x")).status)
    }
}
