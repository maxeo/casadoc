package net.maxeo.casadoc.webedit

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import net.maxeo.casadoc.files.FileOperations
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.R
import net.maxeo.casadoc.photoedit.PhotoCommands
import net.maxeo.casadoc.retouch.Box
import net.maxeo.casadoc.soundedit.SoundMix
import net.maxeo.casadoc.soundedit.SoundPiece
import net.maxeo.casadoc.soundedit.SoundProject
import net.maxeo.casadoc.soundedit.SoundSource
import net.maxeo.casadoc.soundedit.SoundStream
import net.maxeo.casadoc.web.Access
import net.maxeo.casadoc.web.Browser
import net.maxeo.casadoc.web.Entry
import net.maxeo.casadoc.web.Frames
import net.maxeo.casadoc.web.Guest
import net.maxeo.casadoc.web.HERE
import net.maxeo.casadoc.web.HttpServer
import net.maxeo.casadoc.web.Memory
import net.maxeo.casadoc.web.PhoneShelf
import net.maxeo.casadoc.web.Shelf
import net.maxeo.casadoc.web.WebSite
import net.maxeo.casadoc.files.Trashing
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.OutputStream
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/** Le strade degli editor sul server vero: chi passa, chi modifica, e che cosa parte dal canale. Le sessioni qui sono finte. */
class EditSiteTest {
    @get:Rule val temp = TemporaryFolder()
    private val hand = Executors.newSingleThreadExecutor()
    private val main = hand.asCoroutineDispatcher()
    private val time = AtomicLong(1_000_000)
    private val access = Access({ Entry.PASSWORD }, { "cavallo-pila-graffetta" }, time::get)
    private val editing = Fake()
    private lateinit var server: HttpServer
    private lateinit var site: WebSite

    private inner class FakeSeat(guest: Guest, val file: File) : Seat("s${editing.seats.size}", guest, CoroutineScope(main), time::get) {
        val done = ArrayList<String>()
        override val keys = setOf("file:${file.path}")
        override fun redraw() = channel.picture(JsonObject("still" to JsonBool(true)), byteArrayOf(1, 2, 3))
        override fun shot(): () -> Map<String, JsonValue?> = { mapOf("kind" to JsonText("photo")) }
        var slow: CompletableDeferred<Unit>? = null
        override suspend fun act(orders: List<JsonValue>, live: Boolean) {
            val all = orders.map(PhotoCommands::read)
            slow?.await()
            done += all.map { it.command.name }
        }
        val files = java.util.Collections.synchronizedList(ArrayList<String>())
        override fun save(how: JsonObject, progress: Progress): Saved {
            val name = how["name"].text!!
            files += "comincia $name"
            try {
                // quello lento si ferma solo se glielo si dice
                if (name == "lento") while (true) { progress.step(300, 1000, ""); Thread.sleep(20) }
                return Saved(name, null).also { files += "fatto $name" }
            } finally {
                files += "pulito $name"
            }
        }
        override fun selection(box: Box?, side: Int) = box?.let { byteArrayOf(it.left.toInt().toByte(), side.toByte()) }
        override fun step(way: String) = way == "undo"
        override fun view(what: JsonObject) = true.also { redraw() }
        var heard: SoundStream? = null
        override fun hear(number: Long) = heard?.takeIf { number == 3L }
        override fun wave(file: String) = byteArrayOf(1, 2).takeIf { file == "f1" }
        override fun pauses(piece: String?, floor: Float, least: Long) = JsonObject("floor" to JsonNumber(floor.toString()), "least" to JsonNumber(least)).takeIf { piece == null }
        var film: FakeFilm? = null
        override fun film(at: Long): Film? = film?.also { it.from = at }
        override fun reached(at: Long) { film?.reached = at }
        override suspend fun release(to: String?): Any? = file.also { handed(to) }
        override suspend fun close(keep: Boolean) = finish(UiText(R.string.edit_closed))
        init { origins = listOf(file) }
    }

    /** Due pezzi, e poi finisce o si rompe. */
    private class FakeFilm(val problem: Exception? = null) : Film {
        override var from = 0L
        override val offset get() = from - 200_000
        var reached = 0L
        var closed = false
        override fun start(alive: () -> Boolean) = if (problem is FileProblem) throw problem else "video/mp4; codecs=\"avc1.42c01f, mp4a.40.2\""
        override fun reached(at: Long) { reached = at }
        override fun write(out: OutputStream, alive: () -> Boolean) {
            repeat(2) { if (alive()) out.write(byteArrayOf(7, 7)) }
            problem?.let { throw it }
        }
        override fun close() { closed = true }
    }

    private inner class Fake : Editing {
        val seats = LinkedHashMap<String, Seat>()
        val editors = Editors()
        override suspend fun open(guest: Guest, what: JsonObject, shelf: (String) -> Shelf): Opening {
            val at = what["at"].text!!
            val file = shelf(at).serve(at).source
            editors.holder(setOf("file:${file.path}"))?.let { return Opening.Held(it.browser) }
            return Opening.Ready(FakeSeat(guest, file).also { seats[it.id] = it; editors.enter(it) })
        }
        override suspend fun claim(guest: Guest, what: JsonObject, shelf: (String) -> Shelf) = what["at"].text!!.let { at -> editors.claim(setOf("file:${shelf(at).serve(at).source.path}"), guest.name) } != Editors.Claim.Refused
        override suspend fun close(seat: Seat, keep: Boolean) { seat.close(keep); seats -= seat.id; editors.leave(seat) }
        override fun seat(id: String) = seats[id]
        override suspend fun drop(draft: String, shelf: (String) -> Shelf) = false
        override fun unfinished(shelf: (String) -> Shelf) = JsonObject("photos" to JsonArray(emptyList()))
        override fun forget(files: Collection<File>) = seats.values.filter { s -> s.origins.any { it in files } }.forEach { it.forget() }
    }

    @Before fun start() {
        val phone = File(temp.root, "phone").also { it.mkdirs() }
        File(phone, "mare.jpg").writeText("x")
        File(temp.root, "fuori.jpg").writeText("x")
        val shelves = listOf<Shelf>(PhoneShelf({ listOf(Memory(phone, "Memoria")) }, emptyList(), FileOperations({ phone }), { Trashing({ phone }, phone, null) }, {}))
        lateinit var s: HttpServer
        site = WebSite({ s.host }, access, shelves, { Entry.PASSWORD }, { true }, { ByteArray(0) }, { JsonObject() }, { null }, { _, _ -> null }, time::get, frames = Frames({ null }, { null }, { ByteArray(0) }), more = EditSite(editing, shelves, time::get, main))
        s = HttpServer(HERE, 0, handle = site::handle)
        server = s
    }

    @After fun stop() {
        server.close()
        hand.shutdownNow()
    }

    private fun inside() = Browser(server.port).also {
        time.addAndGet(Access.PAUSE)
        it.login("cavallo-pila-graffetta")
    }
    private fun at(b: Browser) = b.list("phone").getValue("mare.jpg")
    private fun open(b: Browser) = b.post("/api/edit/open", JsonObject("at" to JsonText(at(b))))
    private fun id(b: Browser) = open(b).json["id"].text!!
    private fun orders(id: String, text: String) = JsonObject("id" to JsonText(id), "orders" to Json.parse(text))

    @Test fun nobodyPassesWithoutEntering() {
        val b = Browser(server.port)
        for (p in READS) assertEquals(p, 401, b.get("/api/edit/$p", "id" to "s0", "kind" to "photo").status)
        for (p in CHANGES) assertEquals(p, 401, b.post("/api/edit/$p").status)
        for (p in listOf("", "x", "open/", "../list", "%2e%2e/list")) assertTrue(p, b.get("/api/edit/$p").status == 404)
    }

    /** Un altro sito nello stesso browser ha il biscotto, ma non il segno né l'origine. */
    @Test fun changesNeedTheSign() {
        val b = inside()
        val id = id(b)
        val body = """{"id":"$id","orders":[{"do":"select-none"}],"way":"undo"}""".toByteArray()
        val json = "Content-Type" to "application/json"
        for (p in CHANGES) {
            assertEquals(p, 403, b.send("POST", "/api/edit/$p", body, json, "Origin" to b.origin).status)
            assertEquals(p, 403, b.send("POST", "/api/edit/$p", body, json, "X-CasaDoc" to b.sign!!).status)
            assertEquals(p, 403, b.send("POST", "/api/edit/$p", body, json, "Origin" to "http://evil.example", "X-CasaDoc" to b.sign!!).status)
            assertEquals(p, 403, b.send("POST", "/api/edit/$p", body, "Content-Type" to "text/plain", "Origin" to b.origin, "X-CasaDoc" to b.sign!!).status)
            assertEquals(p, 405, b.get("/api/edit/$p").status)
        }
        for (p in READS) assertEquals(p, 405, b.post("/api/edit/$p").status)
        assertTrue((editing.seats[id] as FakeSeat).done.isEmpty())
    }

    @Test fun onlyWhatTheSiteShowsCanBeOpened() {
        val b = inside()
        val top = at(b).substringBefore('/')
        for (bad in listOf("$top/../fuori.jpg", "/etc/hosts", File(temp.root, "fuori.jpg").path, "$top/nessuno.jpg", "vault:i/x")) assertEquals(bad, 404, b.post("/api/edit/open", JsonObject("at" to JsonText(bad))).status)
        assertTrue(editing.seats.isEmpty())
    }

    @Test fun aSessionIsOfWhoOpenedIt() {
        val (a, b) = inside() to inside()
        val id = id(a)
        assertEquals("photo", a.get("/api/edit/state", "id" to id).json["kind"].text)
        assertEquals(410, b.get("/api/edit/state", "id" to id).status)
        assertEquals(410, b.post("/api/edit/do", orders(id, """[{"do":"select-none"}]""")).status)
        assertEquals(410, b.post("/api/edit/close", JsonObject("id" to JsonText(id))).status)
        assertEquals("browser", (open(b).json["held"] as JsonObject)["by"].text)
        assertEquals(200, a.post("/api/edit/close", JsonObject("id" to JsonText(id))).status)
        assertEquals("photo", open(b).json["kind"].text)
    }

    @Test fun wrongCommandsChangeNothing() {
        val b = inside()
        val id = id(b)
        val seat = editing.seats[id] as FakeSeat
        val out = b.post("/api/edit/do", orders(id, """[{"do":"opacity","layer":"a","value":2}]"""))
        assertEquals(400, out.status)
        assertEquals("opacity" to "value", out.json["command"].text to out.json["field"].text)
        assertEquals(400, b.post("/api/edit/do", orders(id, """[{"do":"rm"}]""")).status)
        assertEquals(400, b.post("/api/edit/do", orders(id, "[]")).status)
        assertTrue(seat.done.isEmpty())
        assertEquals(200, b.post("/api/edit/do", orders(id, """[{"do":"select-none"},{"do":"select-all"}]""")).status)
        assertEquals(listOf("select-none", "select-all"), seat.done)
        assertEquals(400, b.post("/api/edit/step", JsonObject("id" to JsonText(id), "way" to JsonText("boh"))).status)
    }

    /** La risposta si è persa e la richiesta torna: anche mentre la prima lavora, il comando si fa una volta. */
    @Test fun aRepeatedRequestIsDoneOnce() {
        val b = inside()
        val id = id(b)
        val seat = editing.seats[id] as FakeSeat
        fun ask(once: String, what: String = """[{"do":"select-all"}]""") = b.post("/api/edit/do", JsonObject("id" to JsonText(id), "orders" to Json.parse(what), "once" to JsonText(once)))
        seat.slow = CompletableDeferred()
        val answers = java.util.Collections.synchronizedList(ArrayList<Int>())
        val both = List(2) { thread { answers += ask("a").status } }
        Thread.sleep(300)
        assertTrue(answers.isEmpty())
        seat.slow!!.complete(Unit)
        both.forEach { it.join() }
        assertEquals(listOf(200, 200), answers.toList())
        assertEquals("photo", ask("a").json["kind"].text)
        assertEquals(listOf("select-all"), seat.done)
        ask("b")
        assertEquals(2, seat.done.size)
        assertEquals("uno sbagliato resta sbagliato", listOf(400, 400), List(2) { ask("c", """[{"do":"rm"}]""").status })
        assertEquals(400, ask("x".repeat(65)).status)
        assertEquals(2, seat.done.size)
    }

    /** Un audio si ascolta come un file qualunque: intero, a pezzi, da un punto qualsiasi; e non da chi ha un'altra sessione. */
    @Test fun anAudioIsHeardInPieces() {
        val (a, b) = inside() to inside()
        val id = id(a)
        val seat = editing.seats[id] as FakeSeat
        fun ask(x: Browser, range: String? = null, v: String = "3") = x.send("GET", "/api/edit/hear?id=$id&v=$v", null, *listOfNotNull(range?.let { "Range" to it }).toTypedArray())
        assertEquals("non c'è ancora niente", 404, ask(a).status)
        val samples = ShortArray(5_000) { (it * 7 % 2_000).toShort() }
        val file = File("a")
        seat.heard = SoundStream(SoundMix(SoundProject(listOf(SoundPiece("a", file, 0, 500_000, 500_000)))) { object : SoundSource {
            override val rate = 10_000
            override val channels = 1
            override fun read(from: Long, take: (ShortArray, Int) -> Boolean) { samples.copyOfRange(from.toInt(), samples.size).let { take(it, it.size) } }
        } })
        val whole = ask(a)
        assertEquals(200 to 44 + 10_000, whole.status to whole.bytes.size)
        assertEquals("RIFF", String(whole.bytes, 0, 4))
        val part = ask(a, "bytes=1001-1500")
        assertEquals(206 to 500, part.status to part.bytes.size)
        assertTrue(part.bytes.contentEquals(whole.bytes.copyOfRange(1_001, 1_501)))
        assertEquals("bytes 1001-1500/10044", part.headers["content-range"]?.single())
        assertEquals(44, ask(a, "bytes=10000-").bytes.size)
        assertEquals(416, ask(a, "bytes=20000-").status)
        assertEquals("un audio di prima", 404, ask(a, v = "1").status)
        assertEquals(400, ask(a, v = "x").status)
        assertEquals(410, ask(b).status)
        assertEquals(listOf(200, 404, 400), listOf("f1", "../f1", null).map { f -> a.get("/api/edit/wave", *listOfNotNull("id" to id, f?.let { "file" to it }).toTypedArray()).status })
        fun pauses(vararg q: Pair<String, String>) = a.get("/api/edit/pauses", "id" to id, *q)
        assertEquals("-35.5" to "400000", pauses("floor" to "-35.5", "least" to "400000").json.let { (it["floor"] as JsonNumber).raw to (it["least"] as JsonNumber).raw })
        assertEquals(404, pauses("floor" to "-35", "least" to "400000", "piece" to "altro").status)
        for ((floor, least) in listOf("0" to "400000", "-90" to "400000", "NaN" to "400000", "x" to "400000", "-35" to "0", "-35" to "99999999999", "-35" to "1.5")) assertEquals("$floor $least", 400, pauses("floor" to floor, "least" to least).status)
        // un originale entrato in Cassaforte: da subito non si sente più
        editing.forget(listOf(seat.file))
        assertEquals(410, ask(a).status)
    }

    /** Un salvataggio abbandonato non trattiene quello dopo: o il browser se n'è andato, o ne chiede un altro. */
    @Test fun anAbandonedSaveGivesWay() {
        val b = inside()
        val id = id(b)
        val seat = editing.seats[id] as FakeSeat
        fun save(name: String, once: String? = null) = b.post("/api/edit/save", JsonObject("id" to JsonText(id), "name" to JsonText(name), "once" to once?.let(::JsonText)))
        fun until(what: String) { val end = System.nanoTime() + 5_000_000_000; while (what !in seat.files) { assertTrue("$what: ${seat.files}", System.nanoTime() < end); Thread.sleep(10) } }
        var old = ""
        val first = thread { old = save("lento").text }
        until("comincia lento")
        // il tempo di una riga
        Thread.sleep(800)
        assertTrue("\"name\":\"nuovo\"" in save("nuovo", "a").text.trim().lines().last())
        first.join()
        assertTrue(old, "\"total\":1000" in old && "error" in old.trim().lines().last())
        assertEquals(listOf("comincia lento", "pulito lento", "comincia nuovo", "fatto nuovo", "pulito nuovo"), seat.files.toList())
        // già fatto, ma la risposta si era persa
        assertTrue("\"name\":\"nuovo\"" in save("nuovo", "a").text)
        assertEquals(5, seat.files.size)
        // il collegamento cade
        seat.files.clear()
        val body = """{"id":"$id","name":"lento"}"""
        Socket(HERE, server.port).use { s ->
            s.setSoLinger(true, 0)
            s.getOutputStream().write(("POST /api/edit/save HTTP/1.1\r\nHost: 127.0.0.1:${server.port}\r\nOrigin: ${b.origin}\r\nContent-Type: application/json\r\nX-CasaDoc: ${b.sign}\r\n" +
                "User-Agent: ${b.agent}\r\nCookie: ${b.cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }}\r\nContent-Length: ${body.length}\r\n\r\n$body").toByteArray())
            until("comincia lento")
        }
        until("pulito lento")
    }

    @Test fun whatIsAskedAboutAPhotoIsChecked() {
        val b = inside()
        val id = id(b)
        fun status(p: String, vararg q: Pair<String, String>) = b.get("/api/edit/$p", "id" to id, *q).status
        assertTrue(byteArrayOf(10, 99).contentEquals(b.get("/api/edit/selection", "id" to id, "box" to "10,0,20.5,30", "side" to "99").bytes))
        for (bad in listOf("1,2,3", "5,0,5,9", "a,0,1,1", "0,0,NaN,1", "0,0,1,Infinity")) assertEquals(bad, 400, status("selection", "box" to bad))
        assertEquals(404, status("selection"))
        assertEquals(400, status("point", "x" to "1"))
        assertEquals(400, status("sample", "kind" to "boh"))
        assertEquals(400, status("frame", "file" to "a", "at" to "-1"))
        assertEquals(404, status("formats"))
        assertEquals("una foto senza niente da dire", 404, status("bars", "layer" to "a"))
        assertEquals(400, status("texts", "kind" to "boh"))
        assertEquals(200, status("texts", "kind" to "photo"))
    }

    @Test fun theListSaysWhatStaysOnThePhone() {
        val b = inside()
        val all = (Json.parse(b.get("/api/edit/commands", "kind" to "video").text) as JsonArray).items.map { it as JsonObject }
        assertEquals(mapOf("add-voice" to "microphone", "record" to "camera"), all.filter { it["phone"] != null }.associate { it["do"].text!! to it["phone"].text!! })
        assertEquals(400, b.get("/api/edit/commands", "kind" to "altro").status)
    }

    @Test fun aMontageIsWatched() {
        val b = inside()
        val id = id(b)
        val seat = editing.seats[id] as FakeSeat
        fun watch(at: Long, who: Browser = b) = who.post("/api/edit/watch", JsonObject("id" to JsonText(id), "at" to JsonNumber(at)))
        assertEquals("una foto non va", 400, watch(0).status)
        val film = FakeFilm().also { seat.film = it }
        val out = watch(3_000_000)
        assertEquals(200, out.status)
        assertEquals("video/mp4; codecs=\"avc1.42c01f, mp4a.40.2\"", out.header("content-type"))
        assertEquals("3000000" to "2800000", out.header("x-from") to out.header("x-offset"))
        assertTrue("blob:" in out.header("content-security-policy")!!.substringAfter("media-src").substringBefore(';'))
        assertTrue(byteArrayOf(7, 7, 7, 7).contentEquals(out.bytes))
        assertEquals(200, b.post("/api/edit/reached", JsonObject("id" to JsonText(id), "at" to JsonNumber(4_000_000L))).status)
        assertEquals(4_000_000L, film.reached)
        assertEquals(400, watch(-1).status)
        assertEquals(410, watch(0, inside()).status)
        val bad = FakeFilm(FileProblem(UiText(R.string.studio_export_failed))).also { seat.film = it }
        assertEquals("prima dei primi byte si può ancora dire", 409, watch(0).status)
        assertTrue(film.closed && !bad.closed)
        site.forget(listOf(seat.file))
        assertEquals(410, watch(0).status)
    }

    /** Un originale che entra in Cassaforte: da lì in poi la sessione non dà più niente. */
    @Test fun theVaultEndsTheSession() {
        val b = inside()
        val id = id(b)
        site.forget(listOf(File(temp.root, "phone/mare.jpg")))
        for (p in listOf("state", "stream", "picture")) assertEquals(p, 410, b.get("/api/edit/$p", "id" to id, "layer" to "x").status)
        assertEquals(410, b.post("/api/edit/do", orders(id, """[{"do":"select-none"}]""")).status)
    }

    // ---------------------------------------------------------------- il comando

    private inner class Hand(override val browser: String?, val answer: suspend () -> Boolean) : Holder {
        var open = true
        override fun holds(keys: Set<String>) = open && "file:a" in keys
        override suspend fun asked(by: String) = answer()
        override suspend fun release(to: String?): Any? = "lavoro".also { open = false }
    }

    @Test fun whoHoldsDecides() = runBlocking(main) {
        val e = Editors()
        assertEquals(Editors.Claim.Free, e.claim(setOf("file:a"), "Firefox"))
        e.enter(Hand(null) { false })
        assertEquals(Editors.Claim.Refused, e.claim(setOf("file:a"), "Firefox"))
        assertEquals(Editors.Claim.Free, e.claim(setOf("file:b"), "Firefox"))
        val yes = Editors().also { it.enter(Hand(null) { true }) }
        assertEquals("lavoro", (yes.claim(setOf("file:a"), "Firefox") as Editors.Claim.Given).work)
        assertNull(yes.holder(setOf("file:a")))
    }

    @Test fun whileItOpensNobodyElseCan() = runBlocking(main) {
        val e = Editors()
        val go = CompletableDeferred<Unit>()
        val first = async { e.opening(setOf("file:a"), "Chrome") { go.await() } }
        yield()
        assertEquals("Chrome", e.holder(setOf("file:a"))?.browser)
        assertEquals(Editors.Claim.Refused, e.claim(setOf("file:a"), "Firefox"))
        go.complete(Unit)
        first.await()
        assertNull(e.holder(setOf("file:a")))
    }

    @Test fun oneBrowserAsksTheOther() {
        val (a, b) = inside() to inside()
        val id = id(a)
        val seat = editing.seats[id] as FakeSeat
        val out = ByteArrayOutputStream()
        val reading = thread { seat.channel.write(out, { true }) {} }
        while (!seat.channel.listening) Thread.sleep(10)
        var given: Boolean? = null
        val asking = thread { given = (b.post("/api/edit/claim", JsonObject("at" to JsonText(at(b)))).json["given"] as JsonBool).value }
        while ("asks" !in out.toString()) Thread.sleep(10)
        a.post("/api/edit/answer", JsonObject("id" to JsonText(id), "asks" to JsonText("1"), "give" to JsonBool(true)))
        asking.join()
        reading.join()
        assertEquals(true, given)
        assertTrue("taken" in out.toString())
        assertEquals("chi l'ha passato non modifica più", 410, a.post("/api/edit/do", orders(id, """[{"do":"select-none"}]""")).status)
    }

    /** Una pagina che se ne va può essere solo ricaricata: la sessione resta, ma non trattiene nessuno. */
    @Test fun whoLeavesCanComeBack() {
        val (a, b) = inside() to inside()
        val id = id(a)
        val seat = editing.seats[id] as FakeSeat
        val reading = thread { seat.channel.write(ByteArrayOutputStream(), { true }) {} }
        while (!seat.channel.listening) Thread.sleep(10)
        assertEquals(200, a.post("/api/edit/close", JsonObject("id" to JsonText(id), "leaving" to JsonBool(true))).status)
        reading.join(3_000)
        assertFalse(reading.isAlive)
        assertTrue(seat.leaving && seat.gone == null && editing.seats[id] === seat)
        assertEquals(200, a.get("/api/edit/state?id=$id").status)
        assertFalse("è tornata", seat.leaving)
        a.post("/api/edit/close", JsonObject("id" to JsonText(id), "leaving" to JsonBool(true)))
        assertEquals(true, (b.post("/api/edit/claim", JsonObject("at" to JsonText(at(b)))).json["given"] as JsonBool).value)
    }

    // ---------------------------------------------------------------- il canale

    private class Message(val kind: Int, val about: JsonObject?, val data: ByteArray)
    private fun read(bytes: ByteArray) = DataInputStream(bytes.inputStream()).let { i -> buildList {
        while (i.available() > 0) {
            val kind = i.readByte().toInt()
            val (a, b) = i.readInt() to i.readInt()
            val text = ByteArray(a).also(i::readFully)
            add(Message(kind, if (a == 0) null else Json.parse(text.decodeToString()) as JsonObject, ByteArray(b).also(i::readFully)))
        }
    } }

    /** Finché il collegamento è fermo se ne disegnano cinquanta: ne parte una, l'ultima. */
    @Test fun aSlowBrowserSkipsTheOldOnes() {
        val c = Channel(time::get)
        val out = ByteArrayOutputStream()
        val gate = Object()
        var stuck = true
        val slow = object : OutputStream() {
            override fun write(b: Int) = out.write(b)
            override fun write(b: ByteArray, off: Int, len: Int) {
                if (b[off].toInt() == Channel.PICTURE) synchronized(gate) { while (stuck) gate.wait() }
                synchronized(out) { out.write(b, off, len) }
            }
        }
        val t = thread { c.write(slow, { true }) { c.picture(JsonObject("n" to JsonNumber(0L)), byteArrayOf(0)) } }
        Thread.sleep(200)
        for (n in 1L..50) c.picture(JsonObject("n" to JsonNumber(n)), byteArrayOf(n.toByte()))
        synchronized(gate) { stuck = false; gate.notifyAll() }
        while (synchronized(out) { read(out.toByteArray()).count { it.kind == Channel.PICTURE } } < 2) Thread.sleep(10)
        c.end(JsonObject("closed" to JsonBool(true)))
        t.join()
        val all = read(out.toByteArray())
        assertEquals(Channel.EMPTY, all[0].kind)
        assertEquals(listOf(0, 50), all.filter { it.kind == Channel.PICTURE }.map { it.data[0].toInt() })
        assertEquals(listOf("1", "2"), all.filter { it.kind == Channel.PICTURE }.map { (it.about!!["number"] as JsonNumber).raw })
        assertEquals("closed", all.last().about!!.fields.keys.single())
    }

    @Test fun tooManyOnTheirWayWait() {
        val c = Channel(time::get)
        val out = ByteArrayOutputStream()
        val t = thread { c.write(out, { true }) { c.seen(0) } }
        fun count() = synchronized(c) { read(out.toByteArray()).count { it.kind == Channel.PICTURE } }
        while (!c.listening) Thread.sleep(5)
        Thread.sleep(100)
        for (n in 1..8) { c.picture(JsonObject(), byteArrayOf(n.toByte())); Thread.sleep(40) }
        assertEquals(Channel.AHEAD, count())
        c.seen(1)
        Thread.sleep(150)
        assertEquals("una arrivata, una parte: l'ultima", Channel.AHEAD + 1, count())
        c.picture(JsonObject(), byteArrayOf(9))
        time.addAndGet(2_000)
        Thread.sleep(700)
        assertEquals("se il browser tace si riprova", Channel.AHEAD + 2, count())
        c.end()
        t.join()
    }

    @Test fun aNewReaderTakesTheOldPlace() {
        val c = Channel(time::get)
        val old = thread { c.write(ByteArrayOutputStream(), { true }) {} }
        while (!c.listening) Thread.sleep(5)
        val out = ByteArrayOutputStream()
        val new = thread { c.write(out, { true }) {} }
        old.join(3_000)
        assertFalse(old.isAlive)
        assertTrue(c.listening)
        c.tell(JsonObject("said" to JsonText("ciao")))
        c.end()
        new.join()
        assertTrue("ciao" in out.toString())
        assertFalse(c.listening)
    }

    private companion object {
        val READS = listOf("commands", "texts", "unfinished", "state", "picture", "selection", "point", "bars", "sample", "frame", "formats", "hear", "wave", "pauses", "stream")
        val CHANGES = listOf("open", "claim", "answer", "do", "step", "view", "watch", "reached", "save", "drop", "close")
    }
}
