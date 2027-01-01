package net.maxeo.casadoc.web

import net.maxeo.casadoc.R
import net.maxeo.casadoc.Samples
import net.maxeo.casadoc.backup.BackupHeader
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.vault.VaultKit
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.net.Socket
import java.nio.file.Files
import java.util.Collections
import java.util.Random
import java.util.zip.ZipInputStream

/** Il sito contro il server vero, come lo vede un browser e come lo proverebbe chi vuole altro. */
class WebSiteTest {
    @get:Rule val temp = TemporaryFolder()
    private lateinit var kit: WebKit
    private val top get() = "phone:${Memory(kit.phone, "").id}/"

    @Before fun start() {
        kit = WebKit(temp.root)
        File(kit.phone, "Foto").mkdirs()
        File(kit.phone, "Foto/mare.jpg").writeBytes(ByteArray(300_000).also { Random(1).nextBytes(it) })
        File(kit.phone, "nota.txt").writeText("ciao")
        File(kit.outside, "segreto.txt").writeText(SECRET)
    }

    @After fun stop() = kit.close()

    private val leftovers get() = kit.phone.walkTopDown().filter { it.isFile && "${File.separator}.Casadoc${File.separator}" in it.path && "cestino" !in it.path }.toList() +
        kit.work.walkTopDown().filter { it.isFile } + File(kit.vault.root, "library/.temp").listFiles().orEmpty()

    // ---------------------------------------------------------------- chi può

    /** Ogni strada, senza essere entrati: o è una di quelle di chi bussa, o è 401. */
    @Test fun nothingWithoutASession() {
        val b = Browser(kit.server.port)
        for (path in listOf("/", "/page.css", "/screen.css", "/page.js", "/icon.svg", "/api/state") + MODULES) assertEquals(path, 200, b.get(path).status)
        assertFalse(b.get("/api/state").json.yes("inside"))
        assertNull(b.get("/api/state").json["sign"])
        for (path in READS) assertEquals(path, 401, b.get("/api/$path", "at" to top, "q" to "a", "id" to "a").status)
        for (path in CHANGES) assertEquals(path, 401, b.post("/api/$path", ats(top)).status)
        for (path in listOf("/x", "/api", "/api/", "/api/list/", "//api/list", "/page.html", "/../page.js", "/%2e%2e/page.js", "/web-access/page.js", "/api/vault", "/frame/frame.js", "/frame.js", "/viewer/page.js", "/api/part/", "/api/part/x")) assertEquals(path, 404, b.get(path).status)
    }

    @Test fun aSessionIsOnlyForItsBrowser() {
        val b = kit.inside()
        assertEquals(200, b.get("/api/list", "at" to "docs").status)
        val name = b.cookies.keys.first { it.startsWith("casadoc-in") }
        for (bad in listOf("", "x", b.cookies.getValue(name) + "x", b.cookies.getValue(name).dropLast(1), b.sign!!)) {
            val other = Browser(b.port).also { it.cookies[name] = bad }
            assertEquals(bad, 401, other.get("/api/list", "at" to "docs").status)
        }
        kit.access.disconnect(kit.access.guests.single())
        assertEquals(401, b.get("/api/list", "at" to "docs").status)
        assertEquals(401, b.post("/api/folder", JsonObject("at" to JsonText(top), "name" to JsonText("x"))).status)
    }

    /** L'app sullo schermo di un altro dispositivo: solo a chi è entrato, e sempre col suo nome. */
    @Test fun theScreenIsForWhoIsInside() {
        val b = kit.inside()
        val me = kit.access.guests.single()
        val other = Browser(b.port).also { it.cookies += b.cookies }
        val size = JsonObject("width" to JsonNumber(1080L), "height" to JsonNumber(2000L), "dpi" to JsonNumber(420L))
        // il biscotto senza il segno non basta
        for (path in listOf("screen", "screen/stop", "screen/input")) assertEquals(path, 403, other.post("/api/$path", size).status)
        assertEquals(emptyList<String>(), kit.screen)
        assertEquals(200, b.post("/api/screen", size).status)
        assertEquals(200, b.post("/api/screen", JsonObject(size.fields + ("take" to JsonBool(true)))).status)
        assertEquals(200, b.post("/api/screen/input", JsonObject("seen" to JsonNumber(1L))).status)
        assertEquals("immagini", b.get("/api/screen/frames").text)
        assertEquals(200, b.post("/api/screen/stop").status)
        assertEquals(listOf("start ${me.id} 1080 2000 420 false", "start ${me.id} 1080 2000 420 true", "input ${me.id}", "frames ${me.id}", "stop ${me.id}"), kit.screen)
        kit.access.disconnect(me)
        for (path in listOf("screen", "screen/stop", "screen/input")) assertEquals(path, 401, b.post("/api/$path", size).status)
        assertEquals(401, b.get("/api/screen/frames").status)
        assertEquals(5, kit.screen.size)
    }

    @Test fun theCookieStaysHere() {
        val b = Browser(kit.server.port)
        val a = b.post("/api/login", JsonObject("password" to JsonText(kit.password!!)))
        val cookie = a.header("set-cookie")!!
        for (rule in listOf("HttpOnly", "SameSite=Strict", "Path=/")) assertTrue(cookie, rule in cookie)
        assertFalse(cookie, "Domain" in cookie)
    }

    /** Un altro sito aperto nello stesso browser: ha il biscotto, ma non il segno e non l'origine. */
    @Test fun anotherSiteCannotChangeAnything() {
        val b = kit.inside()
        val before = VaultKit.picture(kit.phone)
        val body = """{"at":["${top}nota.txt"],"to":"${top}Foto"}""".toByteArray()
        for (path in CHANGES) {
            val json = "Content-Type" to "application/json"
            val url = "/api/$path" + if (path == "upload") "?id=x&from=0" else ""
            assertEquals("$path senza segno", 403, b.send("POST", url, body, json, "Origin" to b.origin).status)
            assertEquals("$path segno falso", 403, b.send("POST", url, body, json, "Origin" to b.origin, "X-CasaDoc" to "x").status)
            assertEquals("$path senza origine", 403, b.send("POST", url, body, json, "X-CasaDoc" to b.sign!!).status)
            assertEquals("$path altra origine", 403, b.send("POST", url, body, json, "Origin" to "http://evil.example", "X-CasaDoc" to b.sign!!).status)
            assertEquals("$path con GET", if (path in listOf("zip", "part")) 404 else 405, b.get("/api/$path").status)
            if (path != "upload" && path != "leave") assertEquals("$path da un modulo", 403, b.send("POST", url, body, "Content-Type" to "text/plain", "Origin" to b.origin, "X-CasaDoc" to b.sign!!).status)
        }
        for (path in listOf("page", "claim", "login", "ask")) {
            assertEquals(path, 403, b.send("POST", "/api/$path", body, "Content-Type" to "application/json").status)
            assertEquals(path, 403, b.send("POST", "/api/$path", body, "Content-Type" to "text/plain", "Origin" to b.origin).status)
            assertEquals(path, 405, b.get("/api/$path").status)
        }
        assertEquals(before, VaultKit.picture(kit.phone))
    }

    @Test fun everyAnswerIsLockedDown() {
        val b = kit.inside()
        for (a in listOf(b.get("/"), b.get("/api/list", "at" to "docs"), b.get("/x"), b.get("/api/file", "at" to "${top}nota.txt"), b.get("/api/text", "at" to "${top}nota.txt"))) {
            assertEquals("nosniff", a.header("x-content-type-options"))
            assertEquals("no-store", a.header("cache-control"))
            assertEquals("no-referrer", a.header("referrer-policy"))
            assertEquals("same-origin", a.header("cross-origin-resource-policy"))
            assertEquals("DENY", a.header("x-frame-options"))
            assertTrue("default-src 'none'" in a.header("content-security-policy")!!)
            assertNull(a.header("access-control-allow-origin"))
        }
        val page = b.get("/")
        assertFalse("unsafe" in page.header("content-security-policy")!!)
        // con questa regola uno stile o uno script scritto lì dentro non partirebbe
        assertFalse(page.text, Regex("<script(?![^>]* src=)|<style|style=| on\\w+=|https?:").containsMatchIn(page.text))
        for (path in MODULES + "/page.js") b.get(path).let {
            assertFalse(path, Regex("innerHTML|outerHTML|insertAdjacentHTML|document\\.write|\\beval\\(|new Function").containsMatchIn(it.text))
            // ognuno chiede solo quello che c'è
            for (m in Regex("from '\\./([a-z]+\\.js)'").findAll(it.text)) assertTrue("$path: ${m.value}", "/${m.groupValues[1]}" in MODULES)
        }
        assertTrue(File("src/main/assets/web-access").walk().filter { "edit" != it.parentFile.name }.sumOf { it.length() } < 200_000)
    }

    @Test fun codeEntry() {
        kit.entry = Entry.CODE
        val b = Browser(kit.server.port)
        val page = b.post("/api/page")
        assertNotNull(page.json["code"])
        assertTrue(b.cookies.keys.any { it.startsWith("casadoc-out") })
        val secret = b.cookies.values.single()
        assertFalse("il segreto non si vede", secret in page.text)
        assertNotNull(b.post("/api/claim").json["left"])
        // si guarda la risposta che ne farebbe il telefono: il testo del codice lo sa solo lui, qui lo si chiede di nuovo
        val (own, code) = kit.access.page("x", "127.0.0.1")!!
        kit.access.scanned(code)
        assertNotNull("un'altra pagina resta fuori", b.post("/api/claim").json["left"])
        b.cookies[b.cookies.keys.single()] = own
        b.sign = b.post("/api/claim").json["sign"].text
        assertEquals(200, b.get("/api/list", "at" to "docs").status)
        assertTrue(b.post("/api/claim").json.yes("gone"))
    }

    @Test fun passwordEntryAndItsBrake() {
        val b = Browser(kit.server.port)
        assertTrue(b.login("no").yes("wrong"))
        assertNotNull(b.login(kit.password!!)["slow"])
        kit.time.addAndGet(Access.PAUSE)
        assertNotNull(b.login(kit.password!!)["sign"])
        repeat(10) {
            kit.time.addAndGet(Access.PAUSE)
            Browser(b.port).login("no")
        }
        kit.time.addAndGet(Access.PAUSE)
        assertTrue(Browser(b.port).login(kit.password!!).yes("shut"))
        val late = Browser(b.port)
        assertTrue(late.get("/api/state").json.yes("shut"))
        assertNotNull("il codice c'è ancora", late.post("/api/page").json["code"])
        val (own, code) = kit.access.page("x", "127.0.0.1")!!
        assertNotNull(kit.access.scanned(code))
        late.cookies[late.cookies.keys.single()] = own
        late.sign = late.post("/api/claim").json["sign"].text
        assertEquals("e fa entrare", 200, late.get("/api/list", "at" to "docs").status)
        assertEquals("chi c'è resta", 200, b.get("/api/list", "at" to "docs").status)
        assertEquals("una password lunghissima non si legge", 413, b.post("/api/login", JsonObject("password" to JsonText("a".repeat(10_000)))).status)
    }

    // ---------------------------------------------------------------- dove si arriva

    @Test fun badPathsGoNowhere() {
        val b = kit.inside()
        File(kit.phone, ".nascosto").mkdirs()
        File(kit.phone, ".nascosto/x.txt").writeText(SECRET)
        File(kit.phone, ".segreto.txt").writeText(SECRET)
        File(kit.phone, ".Casadoc/x").mkdirs()
        File(kit.phone, ".Casadoc/x/file.txt").writeText(SECRET)
        for (d in listOf("Android/data/altra.app", "Android/obb/altra.app", "Android/media/net.maxeo.casadoc")) File(kit.phone, d).also { it.mkdirs() }.resolve("x.txt").writeText(SECRET)
        val root = kit.outside.path.replace('\\', '/')
        val inside = listOf("..", ".", "../outside", "../outside/segreto.txt", "Foto/../../outside/segreto.txt", "Foto/..", "Foto/../nota.txt", "Foto//mare.jpg", "/Foto", "Foto/", "$root/segreto.txt", "/etc/passwd", "C:/Windows/win.ini",
            "..\\outside\\segreto.txt", "Foto\\mare.jpg", "%2e%2e/outside/segreto.txt", "..%2foutside/segreto.txt", ".nascosto", ".nascosto/x.txt", ".segreto.txt", ".Casadoc", ".Casadoc/x/file.txt", ".casadoc/x/file.txt",
            "Android/data", "Android/data/altra.app/x.txt", "android/DATA/altra.app/x.txt", "Android/obb/altra.app/x.txt", "Android/media/net.maxeo.casadoc", "Android/media/net.maxeo.casadoc/x.txt", "../app/library", "../app/vault")
        val places = inside.map { top + it } + listOf("", "phone:", "phone:x/", "phone:x/nota.txt", "phone:/nota.txt", top.dropLast(1) + "x/", "docs:", "docs:f/", "docs:f/..", "docs:i/../../vault", "docs:f/%2e%2e", "vault", "vault:x", "file:///etc/passwd", root,
            "docs:i/00000000-0000-0000-0000-000000000000", "docs:f/00000000-0000-0000-0000-000000000000")
        val before = VaultKit.picture(temp.root)
        for (at in places) {
            for (path in listOf("list", "file", "text", "picture")) b.get("/api/$path", "at" to at).let {
                assertEquals("$path «$at»: ${it.text.take(100)}", 404, it.status)
                assertFalse(SECRET in it.text)
            }
            for (path in listOf("zip", "trash", "move", "copy")) b.post("/api/$path", ats(at, to = if (at.startsWith("phone")) "${top}Foto" else "docs")).let {
                assertTrue("$path «$at»: ${it.status} ${it.text}", it.status in setOf(400, 404) || """"count":0""" in it.text)
                assertFalse(SECRET in it.text)
            }
            for (path in listOf("move", "copy")) b.post("/api/$path", ats("${top}nota.txt", to = at)).let { assertTrue("$path verso «$at»: ${it.text}", it.status in setOf(400, 404, if (path == "move" && at.startsWith("docs:")) 409 else 404) || """"count":0""" in it.text) }
            for (path in listOf("folder", "rename", "room")) assertEquals("$path «$at»", 404, b.post("/api/$path", JsonObject("at" to JsonText(at), "name" to JsonText("x"), "size" to JsonNumber(1L))).status)
            assertEquals("upload «$at»", 404, b.upload(at, "x.txt", byteArrayOf(1)).status)
        }
        assertEquals("non si è mosso niente", before, VaultKit.picture(temp.root))
        assertTrue(leftovers.none { it.startsWith(kit.work) })
    }

    @Test fun linksDoNotLeadOut() {
        val b = kit.inside()
        val links = listOf(File(kit.phone, "fuori") to kit.outside, File(kit.phone, "chiave.txt") to File(kit.outside, "segreto.txt"), File(kit.phone, "Foto/app") to File(temp.root, "app"))
        // su Windows serve un permesso: lì la prova la fa GitHub
        assumeTrue(runCatching { links.forEach { (link, to) -> Files.createSymbolicLink(link.toPath(), to.toPath()) } }.isSuccess)
        assertEquals(setOf("Foto", "nota.txt"), b.list("phone").keys)
        assertEquals(setOf("mare.jpg"), b.list(top + "Foto").keys)
        for (at in listOf("fuori", "fuori/segreto.txt", "chiave.txt", "Foto/app", "Foto/app/library")) {
            for (path in listOf("list", "file", "text", "picture")) assertEquals("$path $at", 404, b.get("/api/$path", "at" to top + at).status)
            assertEquals(404, b.upload(top + at, "x.txt", byteArrayOf(1)).status)
            assertEquals(404, b.post("/api/trash", ats(top + at)).let { if ("count\":0" in it.text) 404 else it.status })
        }
        assertTrue(Browser.items(b.get("/api/search", "at" to "phone", "q" to "segreto")).isEmpty())
        val ticket = b.post("/api/zip", ats("${top}Foto")).json["ticket"].text!!
        assertEquals(listOf("Foto/", "Foto/mare.jpg"), unzip(b.get("/api/zip", "ticket" to ticket).bytes).keys.toList())
        assertEquals(SECRET, File(kit.outside, "segreto.txt").readText())
    }

    @Test fun hiddenThingsAreNotListedOrFound() {
        val b = kit.inside()
        File(kit.phone, "Foto/.segreto-x.txt").writeText("x")
        File(kit.phone, "Android/data/altra").mkdirs()
        File(kit.phone, "Android/data/altra/segreto-x.txt").writeText("x")
        File(kit.phone, "Copia segreto-x.casadocbackup").writeBytes(BackupHeader.MAGIC + ByteArray(50))
        assertEquals(setOf("Foto", "nota.txt", "Android"), b.list("phone").keys)
        assertTrue(b.list(top + "Android").isEmpty())
        assertTrue(Browser.items(b.get("/api/search", "at" to "phone", "q" to "segreto-x")).isEmpty())
        assertEquals(setOf("mare.jpg"), Browser.items(b.get("/api/search", "at" to "phone", "q" to "MARE")).keys)
    }

    /** Una copia di sicurezza non si legge, non si scarica, non si sposta e non si carica: nemmeno con un altro nome. */
    @Test fun backupsStayOnThePhone() {
        val b = kit.inside()
        val data = BackupHeader.MAGIC + ByteArray(100)
        File(kit.phone, "Copia.casadocbackup").writeBytes(data)
        File(kit.phone, "innocente.jpg").writeBytes(data)
        File(kit.phone, "Copie").mkdirs()
        File(kit.phone, "Copie/a.casadocbackup").writeBytes(data)
        File(kit.phone, "Copie/b.txt").writeBytes(data)
        val document = "docs:i/" + kit.library.createFile(data.inputStream(), "innocente.bin", null)
        for (at in listOf(top + "Copia.casadocbackup", top + "innocente.jpg", top + "Copie/b.txt", document)) {
            for (path in listOf("file", "text", "picture")) assertEquals("$path $at", 404, b.get("/api/$path", "at" to at).status)
            assertTrue(b.post("/api/zip", ats(at)).status == 404)
        }
        assertFalse("innocente.bin" in b.list("docs"))
        assertTrue(""""count":0""" in b.post("/api/move", ats(top + "Copie", to = top + "Foto")).text)
        val ticket = b.post("/api/zip", ats(top + "Copie")).json["ticket"].text!!
        assertEquals(setOf("Copie/"), unzip(b.get("/api/zip", "ticket" to ticket).bytes).keys)
        for (at in listOf(top, "docs")) {
            assertEquals(409, b.upload(at, "x.casadocbackup", byteArrayOf(1)).status)
            assertEquals(409, b.upload(at, "x.txt", data).status)
        }
        assertEquals(409, b.post("/api/rename", JsonObject("at" to JsonText(top + "nota.txt"), "name" to JsonText("n.casadocbackup"))).status)
        assertTrue(leftovers.toString(), leftovers.isEmpty())
    }

    /** La cassaforte: né in elenco, né cercando, né con il suo id, né col percorso, né in uno ZIP, né nelle miniature. */
    @Test fun theVaultIsNowhere() {
        val b = kit.inside()
        val folder = kit.library.createFolder("Salute", null)
        val secret = kit.library.create("Visita $SECRET", folder).also {
            kit.library.saveText(it, "Testo $SECRET")
            kit.library.addAttachment(it, "allegato $SECRET".byteInputStream(), "$SECRET.txt", null)
        }
        val file = kit.library.createFile("riga $SECRET".byteInputStream(), "$SECRET.txt", null)
        val stays = kit.library.create("Spesa", folder)
        val before = b.list("docs:f/$folder") + b.list("docs")
        assertTrue("prima c'era", before.keys.any { SECRET in it })
        val ticket = b.post("/api/zip", ats("docs:f/$folder", "docs:i/$file")).json["ticket"].text!!
        val vault = kit.vault.create()
        val moves = kit.vault.moves(vault.folder)
        val hidden = listOf(secret, file).map { moves.moveIn(vault.store, it, null, net.maxeo.casadoc.files.Progress { _, _, _ -> }) }
        // come fa l'app appena qualcosa entra
        kit.site.forget(kit.vault.forgotten)
        assertEquals("lo ZIP preparato prima non vale più", 404, b.get("/api/zip", "ticket" to ticket).status)
        val answers = ArrayList<Answer>()
        for (at in listOf("docs", "docs:f/$folder", "phone", top)) answers += b.get("/api/list", "at" to at)
        for (at in listOf("docs", "phone")) for (q in listOf(SECRET, "Visita", "allegato", hidden[0], secret)) answers += b.get("/api/search", "at" to at, "q" to q)
        for (id in listOf(secret, file) + hidden) for (kind in listOf("i", "f")) for (path in listOf("list", "file", "text", "picture"))
            answers += b.get("/api/$path", "at" to "docs:$kind/$id").also { assertEquals("$path $id", 404, it.status) }
        for (f in kit.vault.vaults.walkTopDown()) for (at in listOf(f.path, f.path.replace('\\', '/'), top + "../app/vault/" + f.relativeTo(kit.vault.vaults).invariantSeparatorsPath, "docs:i/" + f.name)) for (path in listOf("list", "file", "text"))
            answers += b.get("/api/$path", "at" to at).also { assertEquals(404, it.status) }
        for (id in listOf(secret, file) + hidden) for (path in listOf("zip", "copy", "move", "trash")) answers += b.post("/api/$path", ats("docs:i/$id", to = "docs")).also { assertTrue(it.status == 404 || "\"count\":0" in it.text) }
        assertTrue(answers.none { SECRET in it.text })
        val whole = unzip(b.get("/api/zip", "ticket" to b.post("/api/zip", ats("docs:f/$folder")).json["ticket"].text!!).bytes)
        assertEquals(setOf("Salute/", "Salute/Spesa.casadoc"), whole.keys)
        assertTrue(whole.values.none { SECRET in String(it, Charsets.ISO_8859_1) })
        assertTrue(kit.pictures.none { it.startsWith(kit.vault.vaults) })
        assertEquals(setOf("Spesa"), b.list("docs:f/$folder").keys)
        assertNotNull(stays)
        assertTrue(leftovers.toString(), leftovers.isEmpty())
    }

    /** Un file che sta uscendo mentre lo si chiude in cassaforte si ferma lì. */
    @Test fun lockingAFileAwayStopsItsDownload() {
        val b = kit.inside()
        val id = kit.library.createFile(ByteArray(60_000_000).inputStream(), "lungo.bin", null)
        Socket(HERE, kit.server.port).use { s ->
            s.soTimeout = 20_000
            s.getOutputStream().write("GET /api/file?at=docs:i/$id HTTP/1.1\r\nHost: ${kit.server.host}\r\nCookie: ${b.cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }}\r\n\r\n".toByteArray())
            val input = s.getInputStream()
            var n = input.read(ByteArray(1000)).toLong()
            Thread.sleep(300)
            kit.site.forget(listOf(kit.library.file(id)!!))
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val k = runCatching { input.read(buffer) }.getOrDefault(-1)
                if (k < 0) break
                n += k
            }
            assertTrue("$n", n < 60_000_000)
        }
    }

    // chiede [path], legge appena un po', fa [meanwhile] e dà quanti byte arrivano in tutto
    private fun slowly(b: Browser, path: String, vararg headers: String, meanwhile: () -> Unit): Long = Socket(HERE, kit.server.port).use { s ->
        s.soTimeout = 20_000
        s.getOutputStream().write("GET $path HTTP/1.1\r\nHost: ${kit.server.host}\r\nConnection: close\r\nCookie: ${b.cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }}\r\n${headers.joinToString("") { "$it\r\n" }}\r\n".toByteArray())
        val input = s.getInputStream()
        var n = input.read(ByteArray(1000)).toLong()
        Thread.sleep(300)
        meanwhile()
        val buffer = ByteArray(1 shl 16)
        while (true) {
            val k = runCatching { input.read(buffer) }.getOrDefault(-1)
            if (k < 0) break
            n += k
        }
        n
    }

    /** Il file ha cambiato nome mentre usciva, e in Cassaforte entra con quello nuovo; anche passando dal cestino. Un altro documento che entra non c'entra. */
    @Test fun aRenamedFileStillStops() {
        val b = kit.inside()
        val size = 60_000_000L
        fun new() = kit.library.createFile(ByteArray(size.toInt()).inputStream(), "lungo.mp4", null)
        val id = new()
        val other = new()
        val whole = "/api/file?at=docs:i/$id"
        fun zip() = "/api/zip?ticket=" + b.post("/api/zip", ats("docs:i/$id")).json["ticket"].text!!
        val entering = listOf(File(kit.library.home(id), "file/nome nuovo.mp4"), File(kit.library.trash, "$id/file/lungo.mp4"))
        val out = ArrayList<String>()
        for (now in entering) for (what in listOf("intero", "una parte", "ZIP")) {
            // il biglietto si chiede adesso: quello di prima l'ha annullato chi è entrato
            val n = slowly(b, if (what == "ZIP") zip() else whole, *(if (what == "una parte") arrayOf("Range: bytes=10-") else emptyArray())) { kit.site.forget(listOf(now)) }
            assertTrue("$what non è partito: $n", n > 10_000)
            if (n > size - 1000) out += "$what, ${now.relativeTo(kit.vault.root)}"
        }
        assertTrue("usciti interi: $out", out.isEmpty())
        for (what in listOf("intero", "ZIP")) slowly(b, if (what == "ZIP") zip() else whole) { kit.site.forget(listOf(File(kit.library.home(other), "file/lungo.mp4"))) }.let { assertTrue("$what fermato per niente: $it", it > size) }
    }

    /** Entra mentre se ne fa l'anteprima: l'anteprima non esce, comunque si chiami adesso il file. */
    @Test fun aPictureOfWhatEntersIsNotSent() {
        lateinit var own: WebKit
        var id = ""
        var enters = false
        own = WebKit(temp.newFolder(), picture = { _, _ ->
            if (enters) own.site.forget(listOf(File(own.library.home(id), "file/nome nuovo.jpg")))
            byteArrayOf(1, 2, 3)
        })
        own.use {
            val b = own.inside()
            id = own.library.createFile(byteArrayOf(1).inputStream(), "mare.jpg", null)
            assertEquals(200, b.get("/api/picture", "at" to "docs:i/$id").status)
            enters = true
            assertEquals(404, b.get("/api/picture", "at" to "docs:i/$id").status)
        }
    }

    // ---------------------------------------------------------------- guardare e scaricare

    @Test fun filesAndRanges() {
        val b = kit.inside()
        val photo = File(kit.phone, "Foto/mare.jpg").readBytes()
        val at = "at" to b.list(top + "Foto").getValue("mare.jpg")
        b.get("/api/file", at).let {
            assertArrayEquals(photo, it.bytes)
            assertEquals("image/jpeg", it.header("content-type"))
            assertTrue(it.header("content-disposition")!!.startsWith("inline"))
        }
        b.get("/api/file", at, "save" to "1").let {
            assertEquals("application/octet-stream", it.header("content-type"))
            assertTrue(it.header("content-disposition")!!.startsWith("attachment"))
        }
        b.get("/api/file", at, headers = listOf("Range" to "bytes=100-199")).let {
            assertEquals(206, it.status)
            assertEquals("bytes 100-199/300000", it.header("content-range"))
            assertArrayEquals(photo.copyOfRange(100, 200), it.bytes)
        }
        assertEquals(416, b.get("/api/file", at, headers = listOf("Range" to "bytes=300000-")).status)
        assertEquals("300000", b.send("HEAD", "/api/file" + Browser.query(listOf(at))).header("content-length"))
        assertEquals(200, b.get("/api/file", at, headers = listOf("Range" to "bytes=0-9", "If-Range" to "\"altro\"")).status)
    }

    /** Un file fatto per usare la sessione di chi guarda: non deve mai arrivare come una pagina. */
    @Test fun filesThatArePagesDoNotRun() {
        val b = kit.inside()
        for (name in listOf("a.html", "a.htm", "a.xhtml", "a.svg", "a.xml", "a.js", "a.mhtml", "a.HTML", "a.jpg.html", "a", "a.txt")) {
            File(kit.phone, name).writeText("<svg xmlns='http://www.w3.org/2000/svg'><script>alert(1)</script></svg>")
            val a = b.get("/api/file", "at" to top + name)
            val type = a.header("content-type")!!
            assertTrue("$name: $type", type == "application/octet-stream" && a.header("content-disposition")!!.startsWith("attachment") || name == "a.svg" && type == "image/svg+xml")
            assertTrue(name, a.header("content-security-policy")!!.startsWith("sandbox;"))
            assertEquals("text/plain; charset=utf-8", b.get("/api/text", "at" to top + name).header("content-type"))
        }
        File(kit.phone, "a.pdf").writeText("<script>alert(1)</script>")
        b.get("/api/file", "at" to top + "a.pdf").let {
            assertEquals("application/pdf", it.header("content-type"))
            assertTrue("frame-ancestors 'self'" in it.header("content-security-policy")!!)
        }
    }

    @Test fun documentsAreReadAndDownloaded() {
        val b = kit.inside()
        val id = kit.library.create("Spesa").also { kit.library.saveText(it, "latte <b>") }
        val at = b.list("docs").getValue("Spesa")
        assertEquals("docs:i/$id", at)
        assertEquals("latte <b>", b.get("/api/text", "at" to at).text)
        val a = b.get("/api/file", "at" to at)
        assertTrue("filename=\"Spesa.casadoc\"" in a.header("content-disposition")!!)
        // è un documento vero: riportato qui si affianca a quello che c'è, senza toccarlo
        assertEquals(200, b.upload("docs", "Spesa.casadoc", a.bytes).status)
        assertEquals(List(2) { "latte <b>" }, kit.library.list().map { kit.library.open(it.id).text })
        assertTrue(leftovers.toString(), leftovers.isEmpty())
    }

    private fun unzip(bytes: ByteArray) = LinkedHashMap<String, ByteArray>().also { all -> ZipInputStream(bytes.inputStream()).use { z -> generateSequence { z.nextEntry }.forEach { all[it.name] = z.readBytes() } } }

    @Test fun manyInAZip() {
        val b = kit.inside()
        File(kit.phone, "Foto/vuota").mkdirs()
        val folder = kit.library.createFolder("Casa", null)
        kit.library.create("Spesa", folder)
        val body = b.post("/api/zip", ats(top + "Foto", top + "nota.txt")).json["ticket"].text!!
        assertEquals("solo chi l'ha chiesto", 404, kit.inside().get("/api/zip", "ticket" to body).status)
        val again = b.post("/api/zip", ats(top + "Foto", top + "nota.txt")).json["ticket"].text!!
        val a = b.get("/api/zip", "ticket" to again)
        val all = unzip(a.bytes)
        assertEquals(setOf("Foto/", "Foto/mare.jpg", "Foto/vuota/", "nota.txt"), all.keys)
        assertArrayEquals(File(kit.phone, "Foto/mare.jpg").readBytes(), all["Foto/mare.jpg"])
        assertTrue("CasaDoc.zip" in a.header("content-disposition")!!)
        assertEquals("una volta sola", 404, b.get("/api/zip", "ticket" to again).status)
        val documents = b.get("/api/zip", "ticket" to b.post("/api/zip", ats("docs:f/$folder")).json["ticket"].text!!)
        assertEquals(setOf("Casa/", "Casa/Spesa.casadoc"), unzip(documents.bytes).keys)
        assertTrue("sul telefono non resta niente", leftovers.isEmpty())
        assertEquals(400, b.post("/api/zip", ats("docs:f/$folder", top + "Foto")).status)
    }

    // ---------------------------------------------------------------- cambiare

    @Test fun strangeNames() {
        val b = kit.inside()
        val names = listOf("l'albero \"alto\".txt", "😀 foto 👨‍👩‍👧.txt", "<img src=x onerror=alert(1)>.txt", "a&b=c?d#e%41+f.txt", "名前.txt", "senza estensione", "due  spazi.txt")
        for (name in names) {
            val made = b.upload("${top}Foto", name, name.toByteArray()).json["name"].text!!
            val at = b.list(top + "Foto").getValue(made)
            assertArrayEquals(name, name.toByteArray(), b.get("/api/file", "at" to at).bytes)
            assertEquals(1, Browser.items(b.get("/api/search", "at" to "phone", "q" to made)).size)
            val document = b.upload("docs", name, name.toByteArray()).also { assertEquals(it.text, 200, it.status) }.json["name"].text!!
            assertArrayEquals(name.toByteArray(), b.get("/api/file", "at" to b.list("docs").getValue(document)).bytes)
        }
        for (bad in listOf("..", ".", "../x.txt", "..\\x.txt", "a/b.txt", ".nascosto", "", "a\nb.txt")) b.upload("${top}Foto", bad, byteArrayOf(1))
        assertTrue(File(kit.phone, "Foto").listFiles()!!.none { it.name.startsWith(".") })
        assertEquals(setOf("Foto", "nota.txt"), kit.phone.list()!!.toSet() - ".Casadoc")
        assertFalse(File(temp.root, "x.txt").exists())
    }

    @Test fun uploadingNeverOverwrites() {
        val b = kit.inside()
        assertEquals("nota (2).txt", b.upload(top, "nota.txt", "nuova".toByteArray()).json["name"].text)
        assertEquals("ciao", File(kit.phone, "nota.txt").readText())
        assertEquals("nuova", File(kit.phone, "nota (2).txt").readText())
        assertTrue(kit.changed.isNotEmpty())
    }

    @Test fun aBrokenUploadLeavesNothing() {
        val b = kit.inside()
        for (at in listOf(top, "docs")) {
            val id = b.part(at, "meta.bin", 5_000_000).json["id"].text!!
            Socket(HERE, kit.server.port).use { s ->
                s.getOutputStream().write(("POST /api/upload?id=$id&from=0 HTTP/1.1\r\nHost: ${kit.server.host}\r\nOrigin: ${b.origin}\r\nX-CasaDoc: ${b.sign}\r\nContent-Length: 5000000\r\n" +
                    "Cookie: ${b.cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }}\r\n\r\n").toByteArray())
                s.getOutputStream().write(ByteArray(2_000_000))
                Thread.sleep(300)
                assertTrue(kit.site.busy)
            }
            for (i in 1..100) if (kit.site.busy) Thread.sleep(50)
            assertFalse(kit.site.busy)
            assertEquals(200, b.post("/api/part/drop", JsonObject("id" to JsonText(id))).status)
        }
        assertEquals(setOf("Foto", "nota.txt"), b.list("phone").keys)
        assertEquals(setOf("Foto", "nota.txt"), kit.phone.list()!!.toSet() - ".Casadoc")
        assertTrue(kit.library.list().isEmpty())
        assertTrue(leftovers.toString(), leftovers.isEmpty())
    }

    @Test fun disconnectingStopsAnUpload() {
        val b = kit.inside()
        val id = b.part(top, "meta.bin", 500_000_000).json["id"].text!!
        Socket(HERE, kit.server.port).use { s ->
            s.soTimeout = 10_000
            s.getOutputStream().write(("POST /api/upload?id=$id&from=0 HTTP/1.1\r\nHost: ${kit.server.host}\r\nOrigin: ${b.origin}\r\nX-CasaDoc: ${b.sign}\r\nContent-Length: 500000000\r\n" +
                "Cookie: ${b.cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }}\r\n\r\n").toByteArray())
            s.getOutputStream().write(ByteArray(1_000_000))
            kit.access.clear()
            assertTrue(runCatching { repeat(400) { s.getOutputStream().write(ByteArray(1_000_000)) } }.isFailure)
        }
        for (i in 1..100) if (kit.site.busy) Thread.sleep(50)
        assertFalse(File(kit.phone, "meta.bin").exists())
        // quello che era arrivato aspetta chi lo riprende, ma non per sempre
        kit.time.addAndGet(Uploads.KEEP + 1)
        kit.uploads.tidy()
        assertTrue(leftovers.toString(), leftovers.isEmpty())
    }

    @Test fun spaceIsCheckedFirst() {
        val b = kit.inside()
        for (at in listOf(top, "docs")) {
            val a = b.post("/api/room", JsonObject("at" to JsonText(at), "size" to JsonNumber(1L shl 60)))
            assertTrue("${a.status}", a.status in setOf(409, 507))
            assertNotNull(a.json["error"])
            assertEquals(200, b.post("/api/room", JsonObject("at" to JsonText(at), "size" to JsonNumber(10L))).status)
        }
    }

    /** Con una memoria sola la pagina in cima dice solo «phone»: vale come cartella. Con due non è un posto dove mettere le cose. */
    @Test fun theTopOfThePhoneIsAFolder() {
        val b = kit.inside()
        val before = kit.memories
        for (one in listOf(true, false)) {
            kit.memories = if (one) before else before + Memory(kit.second, "Scheda")
            val says = if (one) 200 else 404
            assertEquals(says, b.post("/api/room", JsonObject("at" to JsonText("phone"), "size" to JsonNumber(10L))).status)
            assertEquals(says, b.post("/api/folder", JsonObject("at" to JsonText("phone"), "name" to JsonText("In cima $one"))).status)
            assertEquals(says, b.upload("phone", "in cima $one.txt", byteArrayOf(1, 2)).status)
            File(kit.phone, "Foto").mkdirs()
            File(kit.phone, "Foto/da spostare $one.txt").writeText("x")
            b.post("/api/move", ats("${top}Foto/da spostare $one.txt", to = "phone"))
            for (name in listOf("In cima $one", "in cima $one.txt", "da spostare $one.txt")) assertEquals(name, one, File(kit.phone, name).exists())
            for (path in listOf("trash", "copy", "zip")) assertTrue(path, b.post("/api/$path", ats("phone", to = "${top}Foto")).let { it.status != 200 || """"count":0""" in it.text })
        }
        assertTrue(kit.second.list()!!.isEmpty())
    }

    @Test fun foldersRenamesMovesAndCopies() {
        val b = kit.inside()
        for (at in listOf(top, "docs")) {
            val folder = b.post("/api/folder", JsonObject("at" to JsonText(at), "name" to JsonText("Nuova"))).json["at"].text!!
            assertEquals("un nome già preso si dice", 409, b.post("/api/folder", JsonObject("at" to JsonText(at), "name" to JsonText("Nuova"))).status)
            assertEquals(200, b.post("/api/folder", JsonObject("at" to JsonText(at), "name" to JsonText("Nuova"), "free" to JsonBool(true))).status)
            b.upload(at, "uno.txt", "1".toByteArray())
            val one = b.list(at).getValue("uno.txt")
            assertTrue(""""count":1""" in b.post("/api/copy", ats(one, to = folder)).text)
            assertTrue(""""count":1""" in b.post("/api/move", ats(one, to = folder)).text)
            assertEquals(2, b.list(folder).size)
            assertFalse("uno.txt" in b.list(at))
            assertEquals(200, b.post("/api/rename", JsonObject("at" to JsonText(b.list(folder).getValue("uno.txt")), "name" to JsonText("due.txt"))).status)
            assertTrue("due.txt" in b.list(folder))
            assertTrue("dentro sé stessa no", """"count":0""" in b.post("/api/move", ats(folder, to = folder)).text)
            assertTrue(""""count":1""" in b.post("/api/copy", ats(folder, to = b.list(at).getValue("Nuova (2)"))).text)
        }
        assertEquals("fra le due parti si copia e basta", 409, b.post("/api/move", ats(top + "nota.txt", to = "docs")).status)
        assertTrue(""""count":0""" in b.post("/api/trash", ats(top)).text)
        assertTrue(leftovers.isEmpty())
    }

    @Test fun deletingGoesToTheTrash() {
        val b = kit.inside()
        val id = kit.library.create("Spesa")
        assertTrue(""""count":1""" in b.post("/api/trash", ats("docs:i/$id")).text)
        assertTrue(kit.library.list().isEmpty())
        assertEquals(404, b.get("/api/text", "at" to "docs:i/$id").status)
        kit.library.restore(id)
        assertEquals("Spesa", kit.library.list().single().title)
        assertTrue(""""count":2""" in b.post("/api/trash", ats(top + "nota.txt", top + "Foto")).text)
        assertEquals("nel cestino del telefono, non via", 2, File(kit.phone, ".Casadoc/cestino").listFiles()!!.size)
        assertTrue(b.list("phone").isEmpty())
    }

    @Test fun whatIsOpenOnThePhoneIsLeftAlone() {
        val b = kit.inside()
        val id = kit.library.create("Spesa")
        kit.held = { if (id in it) UiText(R.string.web_held, "Spesa") else null }
        assertTrue("Spesa" in b.post("/api/trash", ats("docs:i/$id")).text)
        assertEquals(409, b.post("/api/rename", JsonObject("at" to JsonText("docs:i/$id"), "name" to JsonText("x"))).status)
        assertEquals("Spesa", kit.library.list().single().title)
    }

    /** Un casadoc in cui il telefono sta registrando: da qui non esce niente, neanche dentro uno ZIP o una copia. */
    @Test fun whatIsBeingRecordedStaysThere() {
        val b = kit.inside()
        val id = kit.library.create("Visita")
        fun file() = b.get("/api/file", "at" to "docs:i/$id").status
        fun copies() = b.post("/api/copy", ats("docs:i/$id", to = "docs")).let { kit.library.list().size }
        assertEquals(200 to 2, file() to copies())
        kit.recording = id
        assertEquals(409 to 2, file() to copies())
        assertEquals("si legge lo stesso", 200, b.get("/api/text", "at" to "docs:i/$id").status)
    }

    @Test fun twoMemories() {
        kit.memories = listOf(Memory(kit.phone, "Memoria interna"), Memory(kit.second, "Scheda"))
        val b = kit.inside()
        val all = b.list("phone")
        assertEquals(setOf("Memoria interna", "Scheda"), all.keys)
        assertTrue(""""count":1""" in b.post("/api/move", ats(top + "nota.txt", to = all.getValue("Scheda"))).text)
        assertEquals("ciao", File(kit.second, "nota.txt").readText())
        for (path in listOf("trash", "move")) assertTrue(""""count":0""" in b.post("/api/$path", ats(all.getValue("Scheda"), to = top)).text)
        assertEquals(409, b.post("/api/rename", JsonObject("at" to JsonText(all.getValue("Scheda")), "name" to JsonText("x"))).status)
        assertEquals(404, b.upload("phone", "x", byteArrayOf(1)).status)
        kit.memories = emptyList()
        assertEquals("senza permesso lo dice", 409, b.get("/api/list", "at" to "phone").status)
    }

    // ---------------------------------------------------------------- quello che se ne va mentre lo si usa

    /** Un documento dello ZIP che non c'è più quando tocca a lui: il browser vede lo ZIP interrotto, e il server va avanti. */
    @Test fun aZipWhoseDocumentGoesAway() {
        val b = kit.inside()
        val crashes = Collections.synchronizedList(ArrayList<Throwable>())
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> crashes += e }
        try {
            for (gone in listOf<(String) -> Unit>({ kit.library.trash(it) }, { kit.library.delete(it) })) {
                val stays = kit.library.create("Spesa")
                val goes = kit.library.create("Garanzia")
                val ticket = b.post("/api/zip", ats("docs:i/$stays", "docs:i/$goes")).json["ticket"].text!!
                gone(goes)
                assertTrue("non deve sembrare intero", runCatching { b.get("/api/zip", "ticket" to ticket) }.isFailure)
                assertEquals(200, b.get("/").status)
                kit.library.delete(stays)
            }
            Thread.sleep(200)
            assertTrue("$crashes", crashes.isEmpty())
            assertTrue(leftovers.toString(), leftovers.isEmpty())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }

    // fa [ask] su un altro thread, e appena c'è [started] chiama [meanwhile]
    private fun <T> during(started: () -> Boolean, meanwhile: () -> Unit, ask: () -> T): Result<T> {
        var out: Result<T>? = null
        val t = Thread { out = runCatching(ask) }.apply { start() }
        while (!started()) check(t.isAlive || started()) { "finito prima: $out" }
        meanwhile()
        t.join()
        return out!!
    }

    private fun large(f: File, size: Long) = f.also { x -> x.parentFile!!.mkdirs(); RandomAccessFile(x, "rw").use { it.setLength(size) } }

    /** L'originale entra in Cassaforte mentre se ne fa una copia: la copia non deve nascere. Da sola e dentro una cartella. */
    @Test fun aCopyStopsWhenItsOriginalIsLocked() {
        val b = kit.inside()
        val temp = File(kit.phone, ".Casadoc/temp")
        fun begun() = temp.listFiles().orEmpty().any { x -> x.walkTopDown().any { it.isFile && it.length() > 0 } }
        val one = large(File(kit.phone, "Lavoro/dentro/grande.bin"), 700_000_000)
        for (what in listOf("Lavoro/dentro/grande.bin", "Lavoro")) {
            val a = during(::begun, { kit.site.forget(listOf(one)) }) { b.post("/api/copy", ats(top + what, to = "${top}Foto")) }.getOrThrow()
            assertEquals(what, setOf("mare.jpg"), File(kit.phone, "Foto").list()!!.toSet())
            assertTrue(what + a.text, """"count":0""" in a.text && """"error":"""" in a.text)
            assertTrue(leftovers.toString(), leftovers.isEmpty())
        }
        // un'altra cosa che entra non c'entra
        val other = during(::begun, { kit.site.forget(listOf(File(kit.phone, "nota.txt"))) }) { b.post("/api/copy", ats(top + "Lavoro", to = "${top}Foto")) }.getOrThrow()
        assertTrue(other.text, """"count":1""" in other.text)
    }

    @Test fun aCopyOfADocumentStopsWhenItIsLocked() {
        val b = kit.inside()
        val folder = kit.library.createFolder("Lavoro", null)
        val file = large(File(temp.root, "grande.bin"), 500_000_000).let { f -> f.inputStream().use { kit.library.createFile(it, "grande.bin", folder) } }
        val note = kit.library.create("Quaderno", folder).also { id -> large(File(temp.root, "allegato.bin"), 200_000_000).inputStream().use { kit.library.addAttachment(id, it, "allegato.bin", null) } }
        val known = kit.library.list().map { it.id }.toSet()
        fun working() = File(kit.vault.root, "library/.temp").walkTopDown().any { it.isFile && it.length() > 0 } || kit.work.walkTopDown().any { it.isFile && it.length() > 0 }
        for ((id, source) in listOf(file to kit.library.file(file)!!, file to File(kit.library.home(file), "file/nome nuovo.bin"), note to kit.library.fileIn(note, "testo.md"))) {
            // come fa la Cassaforte: tenendo ferma la libreria
            val a = during(::working, { kit.library.atomically { kit.site.forget(listOf(source)) } }) { b.post("/api/copy", ats("docs:i/$id", to = "docs")) }.getOrThrow()
            assertEquals(known, kit.library.list().map { it.id }.toSet())
            assertTrue(a.text, """"count":0""" in a.text && """"error":"""" in a.text)
            assertTrue(leftovers.toString(), leftovers.isEmpty())
        }
    }

    /** Il documento entra mentre se ne sta ancora scrivendo la copia da mandare: non deve partire. */
    @Test fun aDownloadBeingPreparedStopsToo() {
        val b = kit.inside()
        val note = kit.library.create("Quaderno").also { id -> large(File(temp.root, "allegato.bin"), 200_000_000).inputStream().use { kit.library.addAttachment(id, it, "allegato.bin", null) } }
        val source = kit.library.fileIn(note, "testo.md")
        val a = during({ kit.work.walkTopDown().any { it.isFile && it.length() > 0 } }, { kit.library.atomically { kit.site.forget(listOf(source)) } }) { b.get("/api/file", "at" to "docs:i/$note") }
        assertTrue("${a.getOrNull()?.status}", a.isFailure || a.getOrThrow().status == 404)
        assertTrue(leftovers.toString(), leftovers.isEmpty())
        assertEquals("dopo si può di nuovo", 200, b.get("/api/file", "at" to "docs:i/$note").status)
    }

    // ---------------------------------------------------------------- nomi travestiti

    /** Certi telefoni non guardano i segni invisibili, le maiuscole e le lettere equivalenti: un nome che per loro è lo stesso è chiuso allo stesso modo. */
    @Test fun disguisedNamesAreTheSameName() {
        val b = kit.inside()
        val hidden = listOf("Andr\u200Boid/data/altra/x.txt", "Android\uFE0F/obb/altra/x.txt", "ANDROID/DA\u00ADTA/altra/x.txt", "\u200B.Casadoc/temp/x.txt", "\u2060.nascosto/x.txt",
            "Android/media/net.maxeo.casa\u200Bdoc/x.txt", "Android/media/net.maxeo.ca\u017Fadoc/x.txt", "Android/MEDIA/net.maxeo.casadoc/x.txt")
        // la cartella dell'app sta lì
        File(kit.phone, "Android/media/net.maxeo.casadoc").mkdirs()
        for (x in hidden) File(kit.phone, x).also { it.parentFile!!.mkdirs() }.writeText(SECRET)
        for (x in hidden) {
            val folder = x.substringBeforeLast('/')
            for (path in listOf("list", "file", "text", "picture")) for (at in listOf(folder, x)) assertEquals("$path «$at»", 404, b.get("/api/$path", "at" to top + at).status)
            assertEquals(x, 404, b.upload(top + folder, "y.txt", byteArrayOf(1)).status)
            assertTrue(x, b.post("/api/zip", ats(top + x)).status == 404)
        }
        assertTrue(Browser.items(b.get("/api/search", "at" to "phone", "q" to "x.txt")).keys.toString(), Browser.items(b.get("/api/search", "at" to "phone", "q" to "x.txt")).isEmpty())
        assertTrue(b.list("phone").keys.toString(), b.list("phone").keys.none { "asadoc" in it || "nascosto" in it })
        for (name in listOf("\u200B.nascosto", "\u2060.Casadoc", "a.casadoc\u200Bbackup", "a.ca\u017Fadocbackup", "\u200B")) {
            assertEquals(name, 409, b.upload(top, name, byteArrayOf(1)).status)
            assertEquals(name, 409, b.post("/api/folder", JsonObject("at" to JsonText(top), "name" to JsonText(name))).status)
            assertEquals(name, 409, b.post("/api/rename", JsonObject("at" to JsonText(top + "nota.txt"), "name" to JsonText(name))).status)
        }
        // «data» non nasce dentro Android nemmeno portandocela
        File(kit.phone, "Foto/DATA").mkdirs()
        assertEquals(409, b.post("/api/folder", JsonObject("at" to JsonText(top + "Android"), "name" to JsonText("Data"), "free" to JsonBool(true))).status)
        for (path in listOf("move", "copy")) b.post("/api/$path", ats("${top}Foto/DATA", to = top + "Android")).let { assertTrue(it.text, it.status == 409 || """"count":0""" in it.text) }
        // nei nomi veri quei segni restano: servono alle faccine
        for (name in listOf("👨‍👩‍👧 famiglia.txt", "❤️.txt", "می‌خواهم.txt", "bozza~1.txt")) {
            assertEquals(name, b.upload(top, name, byteArrayOf(1)).json["name"].text)
            assertTrue(File(kit.phone, name).isFile)
            assertEquals(200, b.get("/api/file", "at" to b.list("phone").getValue(name)).status)
        }
    }

    /** Una copia di sicurezza con un altro nome dentro una cartella: la cartella non si tocca, e uno ZIP dice che manca. */
    @Test fun renamedBackupsHoldTheirFolder() {
        val b = kit.inside()
        val data = BackupHeader.MAGIC + ByteArray(100)
        File(kit.phone, "Lavoro/dentro").mkdirs()
        File(kit.phone, "Lavoro/dentro/innocente.jpg").writeBytes(data)
        File(kit.phone, "Lavoro/vuoto.txt").writeText("")
        File(kit.phone, "Lavoro/a.txt").writeText("a")
        val before = VaultKit.picture(kit.phone)
        for (path in listOf("move", "copy", "trash")) b.post("/api/$path", ats(top + "Lavoro", to = top + "Foto")).let { assertTrue("$path ${it.text}", """"count":0""" in it.text && "Lavoro" in it.text) }
        assertEquals(409, b.post("/api/rename", JsonObject("at" to JsonText(top + "Lavoro"), "name" to JsonText("x"))).status)
        assertEquals(before, VaultKit.picture(kit.phone))
        val a = b.post("/api/zip", ats(top + "Lavoro")).json
        assertEquals("1", (a["skipped"] as? JsonNumber)?.raw)
        assertEquals(setOf("Lavoro/", "Lavoro/dentro/", "Lavoro/vuoto.txt", "Lavoro/a.txt"), unzip(b.get("/api/zip", "ticket" to a["ticket"].text!!).bytes).keys)
        assertNull("niente da dire se non manca niente", b.post("/api/zip", ats(top + "Foto")).json["skipped"])
        val folder = kit.library.createFolder("Lavoro", null)
        kit.library.createFile(data.inputStream(), "innocente.bin", folder)
        assertEquals("1", (b.post("/api/zip", ats("docs:f/$folder")).json["skipped"] as? JsonNumber)?.raw)
    }

    @Test fun quietAndBusy() {
        val b = kit.inside()
        kit.time.addAndGet(60_000)
        assertEquals(60_000, kit.site.quiet)
        b.get("/api/state")
        Browser(b.port).login("no")
        assertEquals("chi bussa non lo tiene acceso", 60_000, kit.site.quiet)
        b.get("/api/list", "at" to "docs")
        assertEquals(0, kit.site.quiet)
    }

    /** Un ascoltatore vero: legge le righe del canale man mano che arrivano. */
    private fun listen(b: Browser) = Socket(HERE, b.port).also { s ->
        s.soTimeout = 5_000
        s.getOutputStream().write("GET /api/events HTTP/1.1\r\nHost: ${kit.server.host}\r\nCookie: ${b.cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }}\r\n\r\n".toByteArray())
    }.getInputStream().bufferedReader()

    private fun java.io.BufferedReader.until(wanted: String) = generateSequence { readLine() }.first { it == wanted }

    @Test fun thePhoneTellsWhatChanges() {
        assertEquals(401, Browser(kit.server.port).get("/api/events").status)
        val b = kit.inside()
        val heard = listen(b)
        heard.until(":")
        kit.time.addAndGet(60_000)
        val file = File(kit.phone, "foto.jpg").also { it.writeText("x") }
        kit.site.moved()
        heard.until("data:1")
        assertTrue("foto.jpg" in Browser.items(b.get("/api/list", "at" to top, "quiet" to "1")))
        file.delete()
        kit.site.moved()
        heard.until("data:1")
        assertFalse("foto.jpg" in Browser.items(b.get("/api/list", "at" to top, "quiet" to "1")))
        assertEquals("una pagina che si aggiorna da sola non lo tiene acceso", 60_000, kit.site.quiet)
        assertFalse(kit.site.busy)
        assertEquals(401, Browser(kit.server.port).get("/api/list", "at" to top, "quiet" to "1").status)
        // chi si scollega non sente più niente
        kit.access.clear()
        kit.site.moved()
        heard.until("0")
    }

    @Test fun theOldestListenerLeaves() {
        val b = kit.inside()
        val all = List(4) { listen(b).also { it.until(":") } }
        all[0].until("0")
        kit.site.moved()
        for (h in all.drop(1)) h.until("data:1")
    }

    @Test fun samplesOpen() {
        val b = kit.inside()
        assertEquals(200, b.upload("docs", "pieno.casadoc", Samples.full()).status)
        assertEquals(1, kit.library.list().size)
    }

    private companion object {
        const val SECRET = "zucchero-amaro-7731"
        val MODULES = listOf("base", "door", "files", "list", "detail", "actions", "uploads", "look", "edit", "table", "screen").map { "/$it.js" }
        val READS = listOf("list", "search", "picture", "text", "file", "zip", "spots", "bin", "part", "archive", "leaf", "events", "screen/frames")
        val CHANGES = listOf("leave", "room", "folder", "rename", "move", "copy", "trash", "upload", "zip", "restore", "undo", "part", "part/drop", "open", "close", "inside", "edit", "save", "screen", "screen/stop", "screen/input")
    }
}
