package net.maxeo.casadoc.webedit

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import net.maxeo.casadoc.files.FileOperations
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
import net.maxeo.casadoc.web.Access
import net.maxeo.casadoc.web.Browser
import net.maxeo.casadoc.web.Entry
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
        override suspend fun act(orders: List<JsonValue>, live: Boolean) { done += orders.map(PhotoCommands::read).map { it.command.name } }
        override fun step(way: String) = way == "undo"
        override fun view(what: JsonObject) = true.also { redraw() }
        override suspend fun release(to: String?): Any? = file.also { handed(to) }
        override suspend fun close(keep: Boolean) = finish(UiText(R.string.edit_closed))
        init { origins = listOf(file) }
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
        override fun unfinished() = JsonObject("photos" to JsonArray(emptyList()))
        override fun forget(files: Collection<File>) = seats.values.filter { s -> s.origins.any { it in files } }.forEach { it.forget() }
    }

    @Before fun start() {
        val phone = File(temp.root, "phone").also { it.mkdirs() }
        File(phone, "mare.jpg").writeText("x")
        File(temp.root, "fuori.jpg").writeText("x")
        val shelves = listOf<Shelf>(PhoneShelf({ listOf(Memory(phone, "Memoria")) }, emptyList(), FileOperations({ phone }), { Trashing({ phone }, phone, null) }) {})
        lateinit var s: HttpServer
        site = WebSite({ s.host }, access, shelves, { Entry.PASSWORD }, { true }, { ByteArray(0) }, { JsonObject() }, { null }, { _, _ -> null }, time::get, EditSite(editing, shelves, time::get, main))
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

    @Test fun theListSaysWhatStaysOnThePhone() {
        val b = inside()
        val all = (Json.parse(b.get("/api/edit/commands", "kind" to "video").text) as JsonArray).items.map { it as JsonObject }
        assertEquals(mapOf("add-voice" to "microphone", "record" to "camera"), all.filter { it["phone"] != null }.associate { it["do"].text!! to it["phone"].text!! })
        assertEquals(400, b.get("/api/edit/commands", "kind" to "altro").status)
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
        val READS = listOf("commands", "unfinished", "state", "picture", "stream")
        val CHANGES = listOf("open", "claim", "answer", "do", "step", "view", "save", "close")
    }
}
