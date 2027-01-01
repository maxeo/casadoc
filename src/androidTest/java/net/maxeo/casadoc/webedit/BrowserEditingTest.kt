package net.maxeo.casadoc.webedit

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Build
import android.os.Debug
import android.os.Environment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.RetouchTarget
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.photoedit.PhotoCommands
import net.maxeo.casadoc.photoedit.SaveFormat
import net.maxeo.casadoc.smoke.Samples
import net.maxeo.casadoc.studio.VideoCommands
import net.maxeo.casadoc.web.Access
import net.maxeo.casadoc.web.Entry
import net.maxeo.casadoc.web.Guest
import net.maxeo.casadoc.web.LocalAddress
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.DataInputStream
import java.io.File
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.util.Collections
import kotlin.concurrent.thread

/** Gli editor dal browser e dallo schermo lontano, col sito acceso davvero: foto e montaggi che si aprono, si modificano, passano di mano e non si perdono. Solo sull'emulatore. */
@RunWith(AndroidJUnit4::class)
class BrowserEditingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as CasadocApp
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var model: AppViewModel
    private lateinit var base: String
    private val folder = File(Environment.getExternalStorageDirectory(), "Prova editor")
    private val streams = ArrayList<Stream>()

    private fun shell(c: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(c)).use { String(it.readBytes()) }
    private fun <T> main(block: () -> T): T {
        var r: Result<T>? = null
        instrumentation.runOnMainSync { r = runCatching(block) }
        return r!!.getOrThrow()
    }
    private fun until(what: String, seconds: Int = 40, done: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (!main(done)) {
            assertTrue("non arriva: $what", System.currentTimeMillis() < end)
            Thread.sleep(50)
        }
    }

    @Before fun start() {
        assumeTrue("solo sull'emulatore", Build.HARDWARE in listOf("ranchu", "goldfish"))
        shell("appops set ${app.packageName} MANAGE_EXTERNAL_STORAGE allow")
        app.settings.introSeen()
        folder.mkdirs()
        shell("svc wifi enable")
        until("il Wi-Fi", 60) { LocalAddress.now(emptySet())?.link?.startsWith("wlan") == true }
        launch()
        main { app.web.choose(Entry.PASSWORD); app.web.start() }
        until("acceso") { app.web.state.value.run { address != null || problem != null || proposed != null } }
        base = app.web.state.value.run { address ?: error("$problem $proposed") }
    }

    private fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity { model = ViewModelProvider(it)[AppViewModel::class.java] }
    }

    @After fun clean() {
        if (!::scenario.isInitialized) return
        streams.forEach(Stream::close)
        main { app.web.stop(); model.taking = null; model.photoEditor.later(); model.photoEditor.close(); model.videoEditor.close() }
        until("tutto chiuso", 20) { app.browserEditing.documents().isEmpty() && model.videoEditor.session == null }
        Thread.sleep(6_000)
        scenario.close()
        app.library.list().forEach { app.library.delete(it.id) }
        app.montageDesk.projects.list().filter { it.name.startsWith("prova") }.forEach { app.montageDesk.projects.delete(it.id) }
        app.photoDesk.drafts.all().filter { it.value.first.title.startsWith("prova") }.keys.forEach(app.photoDesk.drafts::delete)
        folder.deleteRecursively()
    }

    // ---------------------------------------------------------------- un browser

    private inner class Page {
        var cookie = ""
        var sign = ""
        fun send(path: String, body: String? = null): Pair<Int, ByteArray> {
            val c = URL(base + path).openConnection() as HttpURLConnection
            c.readTimeout = 90_000
            if (cookie.isNotEmpty()) c.setRequestProperty("Cookie", cookie)
            if (body != null) {
                c.setRequestProperty("Origin", base)
                c.setRequestProperty("Content-Type", "application/json")
                c.setRequestProperty("X-CasaDoc", sign)
                c.doOutput = true
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val status = c.responseCode
            c.headerFields["Set-Cookie"]?.firstOrNull { it.startsWith("casadoc-in") }?.let { cookie = it.substringBefore(';') }
            return status to ((if (status < 400) c.inputStream else c.errorStream)?.use { it.readBytes() } ?: ByteArray(0))
        }
        fun get(path: String, vararg q: Pair<String, String>) = send(path + q.joinToString("&", "?") { "${it.first}=${URLEncoder.encode(it.second, "UTF-8")}" })
        fun post(way: String, body: String): JsonObject = send("/api/edit/$way", body).let { (s, b) -> assertEquals("$way: ${String(b)}", 200, s); Json.parse(String(b)) as JsonObject }
        fun act(id: String, order: String, live: Boolean = false) = post("do", """{"id":"$id","live":$live,"orders":[$order]}""")
        fun list(at: String) = ((Json.parse(String(get("/api/list", "at" to at).second)) as JsonObject)["items"] as JsonArray).items.associate { (it as JsonObject)["name"].text!! to it["at"].text!! }
        fun at(name: String) = list(list("phone").getValue("Prova editor")).getValue(name)
        fun open(name: String) = post("open", """{"at":${Json.compact(JsonText(at(name)))}}""")
    }

    private fun page() = Page().also { p ->
        fun attempt() = String(p.send("/api/login", Json.compact(JsonObject("password" to JsonText(app.web.state.value.password!!)))).second)
        Thread.sleep(Access.PAUSE)
        var r = attempt()
        if ("slow" in r) { Thread.sleep(Access.PAUSE); r = attempt() }
        p.sign = (Json.parse(r) as JsonObject)["sign"].text ?: error(r)
    }

    private class Shown(val about: JsonObject, val bytes: ByteArray, val at: Long)

    private inner class Stream(page: Page, id: String) {
        val pictures: MutableList<Shown> = Collections.synchronizedList(ArrayList())
        val news: MutableList<String> = Collections.synchronizedList(ArrayList())
        private val c = (URL("$base/api/edit/stream?id=$id").openConnection() as HttpURLConnection).apply { setRequestProperty("Cookie", page.cookie); readTimeout = 60_000 }
        @Volatile var over = false
        private val t = thread {
            runCatching {
                DataInputStream(c.inputStream.buffered()).use { i ->
                    while (true) {
                        val kind = i.readByte().toInt()
                        val (a, b) = i.readInt() to i.readInt()
                        val about = ByteArray(a).also(i::readFully)
                        val data = ByteArray(b).also(i::readFully)
                        if (kind == Channel.PICTURE) pictures += Shown(Json.parse(String(about)) as JsonObject, data, System.nanoTime())
                        if (kind == Channel.NEWS) news += String(about)
                    }
                }
            }
            over = true
        }
        init { streams += this }
        fun close() = c.disconnect()
        fun still(after: Long = 0): Shown {
            val end = System.currentTimeMillis() + 40_000
            while (System.currentTimeMillis() < end) {
                pictures.toList().lastOrNull { (it.about["still"] as JsonBool).value && (it.about["revision"] as JsonNumber).raw.toLong() >= after }?.let { return it }
                Thread.sleep(30)
            }
            error("nessuna immagine ferma: ${pictures.size}, $news")
        }
    }

    private fun photo(name: String, w: Int = 3200, h: Int = 2400, color: Int = Samples.GREEN) = File(folder, name).also { f ->
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565).also { it.eraseColor(color) }
        f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        b.recycle()
    }
    private fun JsonObject.number(name: String) = (this[name] as JsonNumber).raw.toLong()
    private fun JsonObject.yes(name: String) = (this[name] as? JsonBool)?.value == true
    private fun JsonObject.layer() = (((this["project"] as JsonObject)["layers"] as JsonArray).items.last() as JsonObject)["id"].text!!
    private fun middle(s: Shown) = BitmapFactory.decodeByteArray(s.bytes, 0, s.bytes.size).let { it.getPixel(it.width / 2, it.height / 2) }
    private fun near(what: String, wanted: Int, got: Int, far: Int = 12) {
        for (s in listOf(16, 8, 0)) assertEquals("$what ${Integer.toHexString(got)}", (wanted shr s and 255).toFloat(), (got shr s and 255).toFloat(), far.toFloat())
    }

    // ---------------------------------------------------------------- lo schermo lontano

    private val guest = Guest(1, "Tablet di prova", "10.0.2.2", "t", "s", 0)
    private val screens get() = app.web.screens

    /** L'app intera aperta da un altro telefono, che guarda e risponde finché [answers]; dà il suo modello. */
    private fun screen(answers: Boolean = true): AppViewModel {
        screens.start(guest, 1080, 2200, 420, false)
        thread(isDaemon = true) {
            runCatching { screens.frames(guest, object : OutputStream() {
                override fun write(b: Int) = Unit
                override fun write(b: ByteArray) {
                    val n = (Json.parse(String(b, 8, ByteBuffer.wrap(b).getInt(0))) as JsonObject)["n"] as? JsonNumber ?: JsonNumber(0L)
                    if (answers) thread { runCatching { screens.input(guest, JsonObject("seen" to n)) } }
                }
            }) }
        }
        until("lo schermo") { screens.shown?.input?.windows()?.isNotEmpty() == true }
        return main { screens.shown!!.model }
    }

    /** [asker] chiede il comando dallo schermo lontano, e chi ce l'ha risponde con [answer]. */
    private fun take(asker: AppViewModel, from: String?, answer: () -> Unit) {
        until("la domanda da lontano") { asker.taking != null }
        assertEquals(from, main { asker.taking!!.browser })
        until("si vede là") { screens.shown!!.input.windows().size == 2 }
        main { asker.taking!!.go() }
        answer()
        until("la risposta è arrivata") { asker.taking == null }
    }

    /** Chi tiene il comando su questo telefono, o su quello lontano, risponde a [by]. */
    private fun reply(holder: AppViewModel, by: String?, yes: Boolean) {
        until("la domanda a chi ce l'ha") { holder.handAsk != null }
        if (by != null) assertEquals(by, main { holder.handAsk!!.browser })
        main { holder.handAsk!!.answer(yes) }
    }

    // ---------------------------------------------------------------- foto

    @Test fun aPhotoIsEditedSeenAndSaved() {
        photo("prova mare.jpg")
        val p = page()
        val o = p.open("prova mare.jpg")
        val id = o["id"].text!!
        assertFalse("il percorso non esce", folder.path in Json.compact(o))
        val s = Stream(p, id)
        val first = s.still()
        assertEquals(2560L to 1920L, first.about.number("width") to first.about.number("height"))
        near("com'è", Samples.GREEN, middle(first))
        assertTrue("prima ne parte una leggera", s.pictures.any { it.about.number("width") == 1600L })
        // un gesto è un passo solo
        val layer = o.layer()
        for (v in 9 downTo 4) p.act(id, """{"do":"opacity","layer":"$layer","value":0.$v}""", live = true)
        val half = p.act(id, """{"do":"opacity","layer":"$layer","value":0.3}""")
        assertTrue(half.yes("undo") && half.yes("changed"))
        assertFalse(p.post("step", """{"id":"$id","way":"undo"}""").yes("undo"))
        val turned = p.act(id, """{"do":"add-empty","over":"$layer"}""")
        assertEquals(2, ((turned["project"] as JsonObject)["layers"] as JsonArray).items.size)
        p.act(id, """{"do":"select-all"}""")
        // una zona sola, a grandezza vera
        p.post("view", """{"id":"$id","box":[100,100,900,700],"side":2560}""")
        until("la zona") { s.pictures.toList().any { it.about.number("width") == 800L && it.about.number("height") == 600L } }
        assertEquals(200, p.get("/api/edit/picture", "id" to id, "layer" to layer).first)
        val (status, lines) = p.send("/api/edit/save", """{"id":"$id","format":"PNG","side":1000,"name":"prova salvata"}""")
        assertEquals(200, status)
        val saved = Json.parse(String(lines).trim().lines().last()) as JsonObject
        assertEquals("prova salvata.png" to p.at("prova salvata.png"), saved["name"].text to saved["at"].text)
        assertEquals(1000, BitmapFactory.decodeFile(File(folder, "prova salvata.png").path).width)
        assertTrue("fuori dalla cartella no", "error" in String(p.send("/api/edit/save", """{"id":"$id","format":"PNG","name":"../fuori"}""").second))
        p.post("close", """{"id":"$id","discard":true}""")
        until("il canale chiuso") { s.over }
        assertTrue(app.photoDesk.drafts.all().none { it.value.first.title == "prova mare" })
        assertEquals(410, p.get("/api/edit/state", "id" to id).first)
    }

    /** Quello che la pagina chiede per disegnare i suoi pannelli. */
    @Test fun thePageKnowsWhatIsThere() {
        photo("prova chiesta.jpg", 1000, 800)
        val p = page()
        val o = p.open("prova chiesta.jpg")
        val (id, layer) = o["id"].text!! to o.layer()
        assertEquals(p.at("prova chiesta.jpg"), o["at"].text)
        assertEquals(app.cutouts.present, o.yes("cutout"))
        fun image(way: String, vararg q: Pair<String, String>) = p.get("/api/edit/$way", "id" to id, *q).let { (s, b) -> assertEquals("$way: ${String(b).take(200)}", 200, s); BitmapFactory.decodeByteArray(b, 0, b.size)!! }
        fun json(way: String, vararg q: Pair<String, String>) = p.get("/api/edit/$way", "id" to id, *q).let { (s, b) -> assertEquals(way, 200, s); Json.parse(String(b)) as JsonObject }
        assertEquals(404, p.get("/api/edit/selection", "id" to id).first)
        p.act(id, """{"do":"select-shape","line":[100,100,500,100,500,500,100,500],"joining":"NEW"}""")
        // metà dentro e metà fuori, a metà grandezza
        val chosen = image("selection", "box" to "300,200,700,400", "side" to "200")
        assertEquals(200 to 100, chosen.width to chosen.height)
        assertEquals(listOf(255, 255, 0, 0), listOf(2, 97, 103, 197).map { Color.red(chosen.getPixel(it, 50)) })
        val spot = json("point", "x" to "50", "y" to "60")
        assertEquals(layer, spot["layer"].text)
        near("il colore", Samples.GREEN, Color.parseColor(spot["color"].text))
        assertTrue(json("point", "x" to "-5", "y" to "0").fields.isEmpty())
        val more = p.act(id, """{"do":"add-adjustment","adjustment":{"kind":"invert"}}""")
        val bars = (json("bars", "layer" to more.layer())["bars"] as JsonArray).items.map { one -> (one as JsonArray).items.map { (it as JsonNumber).raw.toLong() } }
        assertEquals(listOf(256, 256, 256, 256), bars.map { it.size })
        // sotto c'è ancora il verde di partenza
        assertEquals((Samples.GREEN shr 8 and 255).toFloat(), bars[2].indices.maxByOrNull { bars[2][it] }!!.toFloat(), 4f)
        assertEquals(404, p.get("/api/edit/bars", "id" to id, "layer" to "nessuno").first)
        val since = System.nanoTime()
        val plain = image("sample", "kind" to "filter")
        val all = net.maxeo.casadoc.retouch.Mood.entries.map { image("sample", "kind" to "filter", "name" to it.name) }
        android.util.Log.i("EditorProbe", "${all.size + 1} prove dei filtri in ${(System.nanoTime() - since) / 1_000_000} ms")
        assertEquals(180 to 144, plain.width to plain.height)
        assertTrue("qualcuno cambia", all.any { Color.green(it.getPixel(90, 70)) != Color.green(plain.getPixel(90, 70)) })
        image("sample", "kind" to "style", "name" to "PIXELS")
        assertEquals(404, p.get("/api/edit/sample", "id" to id, "kind" to "filter", "name" to "../x").first)
        p.post("close", """{"id":"$id","discard":true}""")
    }

    /** Un allegato di un documento si riscrive lì, e una copia ci va accanto: niente nelle cartelle dell'app. */
    @Test fun anAttachmentStaysInItsDocument() {
        val f = photo("prova allegata.jpg", 400, 300)
        val owner = app.library.create("prova documento").also { d -> app.library.addAttachment(d, f.inputStream(), f.name, "image/jpeg") }
        val p = page()
        val item = app.library.open(owner).manifest.attachments.single()
        val at = "docs:a/$owner/${item.id}"
        val o = p.post("open", """{"at":"$at"}""")
        val id = o["id"].text!!
        assertEquals(at, o["at"].text)
        val saved = Json.parse(String(p.send("/api/edit/save", """{"id":"$id","format":"PNG"}""").second).trim().lines().last()) as JsonObject
        assertTrue(Json.compact(saved), saved["at"].text!!.startsWith("docs:a/$owner/"))
        assertEquals(2, app.library.open(owner).manifest.attachments.size)
        p.post("close", """{"id":"$id","discard":true}""")
    }

    /** Il browser sparisce: quello che si è fatto resta, e si continua dal telefono. */
    @Test fun nothingIsLostIfTheBrowserGoes() {
        val f = photo("prova persa.jpg", 900, 600)
        val p = page()
        val o = p.open("prova persa.jpg")
        val id = o["id"].text!!
        p.act(id, """{"do":"opacity","layer":"${o.layer()}","value":0.5}""")
        // un gesto lasciato a metà
        p.act(id, """{"do":"opacity","layer":"${o.layer()}","value":0.25}""", live = true)
        main { app.web.disconnect(app.web.state.value.guests.single()) }
        until("la sessione lasciata") { app.browserEditing.seat(id) == null }
        assertEquals(1, app.photoDesk.drafts.all().count { it.value.first.title == "prova persa" })
        main { model.photoEditor.open(RetouchTarget(f, model.itemOf(f), null, Environment.getExternalStorageDirectory())) }
        until("la domanda") { model.photoEditor.unfinished != null }
        main { model.photoEditor.resume() }
        until("l'immagine") { model.photoEditor.session != null }
        assertEquals(0.25f, main { model.photoEditor.session!!.project.layers.single().opacity })
        // e al contrario: il telefono la mette da parte, e il browser la riprende
        main { model.photoEditor.aside() }
        val q = page()
        val draft = q.post("open", """{"at":${Json.compact(JsonText(q.at("prova persa.jpg")))}}""")["unfinished"].text!!
        assertTrue(draft in String(q.get("/api/edit/unfinished").second))
        val again = q.post("open", """{"draft":"$draft"}""")
        assertTrue("0.25" in Json.compact(again["project"]!!))
    }

    /** Un posto solo per volta; passando di mano restano anche i passi da annullare. */
    @Test fun theHandPassesBothWays() {
        val f = photo("prova contesa.jpg", 900, 600)
        val target = RetouchTarget(f, model.itemOf(f), null, Environment.getExternalStorageDirectory())
        val p = page()
        main { model.photoEditor.open(target) }
        // una foto semplice dal telefono passa dal ritocco: qui si apre direttamente la sua sessione
        if (main { model.photoEditor.session } == null) runCatching { until("aperta", 5) { model.photoEditor.session != null } }
        if (main { model.photoEditor.session } == null) main { model.photoEditor.openAdding(target, emptyList()) }
        until("la foto sul telefono") { model.photoEditor.session != null }
        main { model.photoEditor.session!!.let { s -> s.run(PhotoCommands.opacity(PhotoCommands.LAYER of s.project.layers.first().id, PhotoCommands.VALUE of .5f)) } }
        val at = """{"at":${Json.compact(JsonText(p.at("prova contesa.jpg")))}}"""
        assertEquals("phone", (p.post("open", at)["held"] as JsonObject)["by"].text)
        fun claim(yes: Boolean): Boolean {
            var given: Boolean? = null
            val t = thread { given = p.post("claim", at).yes("given") }
            until("la domanda") { model.handAsk != null }
            main { model.handAsk!!.answer(yes) }
            t.join()
            return given!!
        }
        assertFalse(claim(false))
        assertNotNull(main { model.photoEditor.session })
        assertTrue(claim(true))
        assertNull(main { model.photoEditor.session })
        val o = p.post("open", at)
        val id = o["id"].text!!
        assertTrue("i passi fatti sul telefono", o.yes("undo"))
        p.act(id, """{"do":"opacity","layer":"${o.layer()}","value":0.7}""")
        val s = Stream(p, id)
        s.still()
        // il telefono se la riprende
        main { model.photoEditor.openAdding(target, emptyList()) }
        until("la domanda sul telefono") { model.taking != null }
        main { model.taking!!.go() }
        until("di nuovo sul telefono") { model.photoEditor.session != null }
        until("l'avviso") { s.news.any { "taken" in it } }
        assertEquals(410, p.get("/api/edit/state", "id" to id).first)
        main {
            val e = model.photoEditor.session!!
            assertEquals(.7f, e.project.layers.last().opacity)
            e.undo()
            assertEquals(.5f, e.project.layers.last().opacity)
            e.undo()
            assertEquals(1f, e.project.layers.last().opacity)
        }
    }

    /** Telefono, schermo lontano e browser: il comando gira fra i tre, uno per volta, e i passi da annullare lo seguono. */
    @Test fun aPhotoPassesAmongThreePlaces() {
        val f = photo("prova tre posti.jpg", 900, 600)
        val target = RetouchTarget(f, model.itemOf(f), null, Environment.getExternalStorageDirectory())
        fun AppViewModel.shade(v: Float, live: Boolean = false) = main { photoEditor.session!!.let { s -> s.run(PhotoCommands.opacity(PhotoCommands.LAYER of s.project.layers.first().id, PhotoCommands.VALUE of v), live) } }
        fun AppViewModel.shade() = main { photoEditor.session?.project?.layers?.first()?.opacity }
        fun AppViewModel.edit() = main { photoEditor.openAdding(target, emptyList()) }
        val p = page()
        val far = screen()
        model.edit()
        until("sul telefono") { model.photoEditor.session != null }
        model.shade(.5f)

        // da lontano la si chiede al telefono: prima no, poi sì
        far.edit()
        take(far, null) { reply(model, "Tablet di prova", false) }
        assertEquals(.5f to null, model.shade() to far.shade())
        far.edit()
        take(far, null) { reply(model, "Tablet di prova", true) }
        until("da lontano") { far.photoEditor.session != null }
        assertEquals(null to .5f, model.shade() to far.shade())
        far.shade(.7f)

        // dal browser la si chiede a chi guarda da lontano
        val at = """{"at":${Json.compact(JsonText(p.at("prova tre posti.jpg")))}}"""
        assertEquals("Tablet di prova", (p.post("open", at)["held"] as JsonObject)["name"].text)
        var given: Boolean? = null
        val t = thread { given = p.post("claim", at).yes("given") }
        reply(far, null, true)
        t.join()
        assertEquals(true, given)
        assertNull(far.shade())
        val o = p.post("open", at)
        val id = o["id"].text!!
        p.act(id, """{"do":"opacity","layer":"${o.layer()}","value":0.3}""")
        val s = Stream(p, id)
        s.still()

        // e da lontano al browser
        far.edit()
        take(far, main { app.editors.browser("draft:${app.photoDesk.drafts.all().entries.single { it.value.first.title == "prova tre posti" }.key}")!!.browser }) {
            until("la domanda nel browser") { s.news.toList().any { "\"asks\"" in it } }
            val n = s.news.toList().firstNotNullOf { (Json.parse(it) as JsonObject)["asks"].text }
            p.post("answer", """{"id":"$id","asks":"$n","give":true}""")
        }
        until("di nuovo da lontano") { far.photoEditor.session != null }
        assertEquals(410, p.get("/api/edit/state", "id" to id).first)

        // il telefono se la riprende senza aspettare, anche a metà di un gesto
        far.shade(.2f, live = true)
        model.edit()
        until("la domanda sul telefono") { model.taking != null }
        assertEquals("Tablet di prova", main { model.taking!!.browser })
        main { model.taking!!.go() }
        until("di nuovo sul telefono") { model.photoEditor.session != null }
        assertNull(far.shade())
        for (was in listOf(.2f, .3f, .7f, .5f, 1f)) {
            assertEquals(was, model.shade())
            main { model.photoEditor.session!!.undo() }
        }
        main { model.photoEditor.close() }
    }

    /** Chi guarda da lontano chiude, o non si fa più sentire: non trattiene niente, e quello che ha fatto si ritrova. */
    @Test fun aScreenThatGoesKeepsNothing() {
        val f = photo("prova lontana.jpg", 900, 600)
        val target = RetouchTarget(f, model.itemOf(f), null, Environment.getExternalStorageDirectory())
        fun AppViewModel.shade(v: Float, live: Boolean = false) = main { photoEditor.session!!.let { s -> s.run(PhotoCommands.opacity(PhotoCommands.LAYER of s.project.layers.first().id, PhotoCommands.VALUE of v), live) } }
        var far = screen()
        main { far.photoEditor.openAdding(target, emptyList()) }
        until("da lontano") { far.photoEditor.session != null }
        far.shade(.6f)
        far.shade(.4f, live = true)
        screens.stop(guest)
        assertNull(main { app.editors.browser("file:${f.path}") })
        main { model.photoEditor.openAdding(target, emptyList()) }
        until("la modifica a metà") { model.photoEditor.unfinished != null }
        main { model.photoEditor.resume() }
        until("sul telefono") { model.photoEditor.session != null }
        assertEquals(.4f, main { model.photoEditor.session!!.project.layers.first().opacity })
        // la prende uno che guarda e poi smette di rispondere
        far = screen(answers = false)
        main { far.photoEditor.openAdding(target, emptyList()) }
        take(far, null) { reply(model, "Tablet di prova", true) }
        until("da lontano") { far.photoEditor.session != null }
        Thread.sleep(14_000)
        val p = page()
        val at = """{"at":${Json.compact(JsonText(p.at("prova lontana.jpg")))}}"""
        assertTrue("non risponde: passa da sé", p.post("claim", at).yes("given"))
        assertNull(main { far.photoEditor.session })
        val o = p.post("open", at)
        assertTrue("0.4" in Json.compact(o["project"]!!))
        p.post("close", """{"id":"${o["id"].text}","discard":true}""")
    }

    /** Con l'app non davanti non c'è a chi chiedere: il comando passa subito. */
    @Test fun nobodyAtThePhoneNobodyToAsk() {
        photo("prova sola.jpg", 900, 600)
        val f = File(folder, "prova sola.jpg")
        val p = page()
        main { model.photoEditor.openAdding(RetouchTarget(f, model.itemOf(f), null, Environment.getExternalStorageDirectory()), emptyList()) }
        until("la foto") { model.photoEditor.session != null }
        shell("input keyevent KEYCODE_HOME")
        Thread.sleep(2_000)
        assertTrue(p.post("claim", """{"at":${Json.compact(JsonText(p.at("prova sola.jpg")))}}""").yes("given"))
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        // si chiude solo un'app tornata davvero davanti
        val end = System.currentTimeMillis() + 20_000
        while (runCatching { scenario.state }.getOrNull() != Lifecycle.State.RESUMED && System.currentTimeMillis() < end) Thread.sleep(100)
    }

    /** Tre sessioni con foto da 50 milioni di punti: la memoria resta quella di una, e i tempi si leggono nel registro. */
    @Test fun largePhotosTogether() {
        val p = page()
        val ids = (1..3).map { n ->
            photo("prova grande$n.jpg", 8160, 6120, Samples.GREEN)
            p.open("prova grande$n.jpg")
        }
        Runtime.getRuntime().gc()
        val before = Debug.getPss()
        var most = before
        val streams = ids.map { Stream(p, it["id"].text!!) }
        streams.forEach { it.still() }
        val times = ArrayList<Long>()
        for (n in 1..20) for ((i, o) in ids.withIndex()) {
            val was = streams[i].pictures.size
            val start = System.nanoTime()
            p.act(o["id"].text!!, """{"do":"opacity","layer":"${o.layer()}","value":0.${10 + n}}""", live = true)
            while (streams[i].pictures.size == was) { Thread.sleep(2); check(System.nanoTime() - start < 30_000_000_000) }
            times += (streams[i].pictures[was].at - start) / 1_000_000
            if (n % 5 == 0) most = maxOf(most, Debug.getPss())
        }
        android.util.Log.i("EditorProbe", "50 MP, tre sessioni: mediana ${times.sorted()[times.size / 2]} ms, memoria $before -> $most KB")
        assertTrue("memoria: $before -> $most KB", most - before < 500_000)
    }

    // ---------------------------------------------------------------- montaggi

    @Test fun aMontageIsEditedAndContinuedOnThePhone() {
        photo("prova uno.jpg", 1280, 720, Samples.GREEN)
        photo("prova due.jpg", 1280, 720, Samples.BLUE)
        val video = app.montageDesk.projects.create("prova montaggio", listOf(net.maxeo.casadoc.video.Clip("a", File(folder, "prova uno.jpg"), 0, 3_000_000, still = true)))
        val p = page()
        val o = p.post("open", """{"project":"${video.id}"}""")
        val id = o["id"].text!!
        assertFalse("il percorso non esce", folder.path in Json.compact(o))
        val s = Stream(p, id)
        val two = p.act(id, """{"do":"add","files":[${Json.compact(JsonText(p.at("prova due.jpg")))}]}""")
        assertEquals(2, ((two["project"] as JsonObject)["clips"] as JsonArray).items.size)
        for ((at, color) in listOf(1_000_000 to Samples.GREEN, 4_000_000 to Samples.BLUE)) {
            p.post("view", """{"id":"$id","at":$at,"side":1280}""")
            until("il fotogramma $at") { s.pictures.toList().any { it.about.number("at") == at.toLong() } }
            near("a $at", color, middle(s.pictures.toList().last { it.about.number("at") == at.toLong() }), 16)
        }
        assertEquals("microfono e fotocamera no", 403, p.send("/api/edit/do", """{"id":"$id","orders":[{"do":"record"}]}""").first)
        // sul telefono lo stesso progetto: prima si chiede
        main { model.videoEditor.listOpen = true; model.studio.open = video.id }
        until("la domanda") { model.taking != null }
        main { model.taking!!.go() }
        until("il montaggio sul telefono") { model.videoEditor.session?.project?.id == video.id }
        main {
            val e = model.videoEditor.session!!
            assertEquals(2, e.project.clips.size)
            e.undo()
            assertEquals(1, e.project.clips.size)
        }
        assertEquals(410, p.get("/api/edit/state", "id" to id).first)
        assertEquals("phone", (p.post("open", """{"project":"${video.id}"}""")["held"] as JsonObject)["by"].text)
        main { model.videoEditor.close(); model.videoEditor.listOpen = false }
    }

    /** Anche un montaggio gira fra telefono, schermo lontano e browser. */
    @Test fun aMontagePassesAmongThreePlaces() {
        photo("prova uno.jpg", 1280, 720, Samples.GREEN)
        val video = app.montageDesk.projects.create("prova montaggio", listOf(net.maxeo.casadoc.video.Clip("a", File(folder, "prova uno.jpg"), 0, 3_000_000, still = true)))
        fun AppViewModel.edit() = main { videoEditor.listOpen = true; studio.open = video.id }
        fun AppViewModel.name(name: String) = main { videoEditor.session!!.run(VideoCommands.rename(VideoCommands.NAME of name)) }
        fun AppViewModel.name() = main { videoEditor.session?.project?.name }
        val p = page()
        val far = screen()
        model.edit()
        until("sul telefono") { model.videoEditor.session != null }
        model.name("prova telefono")
        far.edit()
        take(far, null) { reply(model, "Tablet di prova", false) }
        assertEquals("prova telefono" to null, model.name() to far.name())
        far.edit()
        take(far, null) { reply(model, "Tablet di prova", true) }
        until("da lontano") { far.videoEditor.session != null }
        assertEquals(null to "prova telefono", model.name() to far.name())
        far.name("prova lontana")
        val what = """{"project":"${video.id}"}"""
        assertEquals("Tablet di prova", (p.post("open", what)["held"] as JsonObject)["name"].text)
        val t = thread { p.post("claim", what) }
        reply(far, null, true)
        t.join()
        val id = p.post("open", what)["id"].text!!
        p.act(id, """{"do":"rename","name":"prova browser"}""")
        // il browser non ascolta: da lontano la si prende subito
        far.edit()
        take(far, main { app.editors.browser("project:${video.id}")!!.browser }) {}
        until("di nuovo da lontano") { far.videoEditor.session != null }
        assertEquals("prova browser", far.name())
        // il telefono se lo riprende, coi passi di tutti
        model.edit()
        until("la domanda sul telefono") { model.taking != null }
        main { model.taking!!.go() }
        until("di nuovo sul telefono") { model.videoEditor.session != null }
        assertNull(far.name())
        for (was in listOf("prova browser", "prova lontana", "prova telefono", "prova montaggio")) {
            assertEquals(was, model.name())
            main { model.videoEditor.session!!.undo() }
        }
        // quello che si stava facendo da lontano resta anche se lo schermo si chiude
        far.edit()
        take(far, null) { reply(model, "Tablet di prova", true) }
        until("da lontano") { far.videoEditor.session != null }
        far.name("prova chiusa")
        screens.stop(guest)
        until("lasciato") { app.editors.browser("project:${video.id}") == null }
        assertEquals("prova chiusa", app.montageDesk.projects.load(video.id)!!.name)
        main { model.videoEditor.listOpen = false }
    }

    /** Il montaggio che va: arriva tutto, col tipo e gli scostamenti, e saltando quello di prima smette. */
    @Test fun aMontageIsWatched() {
        photo("prova uno.jpg", 1280, 720, Samples.GREEN)
        val video = app.montageDesk.projects.create("prova montaggio", listOf(net.maxeo.casadoc.video.Clip("a", File(folder, "prova uno.jpg"), 0, 30_000_000, still = true)))
        val p = page()
        val id = p.post("open", """{"project":"${video.id}"}""")["id"].text!!
        Stream(p, id)
        fun watch(at: Long) = (URL("$base/api/edit/watch").openConnection() as HttpURLConnection).apply {
            for ((k, v) in listOf("Cookie" to p.cookie, "Origin" to base, "Content-Type" to "application/json", "X-CasaDoc" to p.sign)) setRequestProperty(k, v)
            readTimeout = 60_000
            doOutput = true
            outputStream.use { it.write("""{"id":"$id","at":$at}""".toByteArray()) }
        }
        val first = watch(0)
        val since = System.nanoTime()
        assertEquals(200, first.responseCode)
        android.util.Log.i("EditorProbe", "primi byte del montaggio in ${(System.nanoTime() - since) / 1_000_000} ms")
        assertTrue(first.contentType, first.contentType.startsWith("video/mp4; codecs=\"avc1."))
        var broken = false
        val reading = thread { try { first.inputStream.readBytes() } catch (e: java.io.IOException) { broken = true } }
        val second = watch(27_000_000)
        assertEquals(200, second.responseCode)
        assertEquals("27000000" to "26800000", second.getHeaderField("X-From") to second.getHeaderField("X-Offset"))
        assertTrue(second.inputStream.readBytes().size > 1_000)
        reading.join(20_000)
        assertTrue("quello di prima è interrotto, non finito", broken)
        assertEquals(200, p.send("/api/edit/reached", """{"id":"$id","at":28000000}""").first)
        p.post("close", """{"id":"$id"}""")
    }

    /** Miniature, formati ed esportazione: il file va dove lo mette il telefono, e si può scaricare. */
    @Test fun aMontageIsExported() {
        photo("prova uno.jpg", 1280, 720, Samples.GREEN)
        val video = app.montageDesk.projects.create("prova esportata", listOf(net.maxeo.casadoc.video.Clip("a", File(folder, "prova uno.jpg"), 0, 2_000_000, still = true)))
        val p = page()
        val o = p.post("open", """{"project":"${video.id}"}""")
        val id = o["id"].text!!
        val file = (o["files"] as JsonObject).fields.keys.single()
        val small = p.get("/api/edit/frame", "id" to id, "file" to file, "side" to "160").second.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        assertEquals(160 to 90, small.width to small.height)
        near("la miniatura", Samples.GREEN, small.getPixel(80, 45))
        assertEquals(404, p.get("/api/edit/frame", "id" to id, "file" to "0011223344556677").first)
        val formats = ((Json.parse(String(p.get("/api/edit/formats", "id" to id).second)) as JsonObject)["formats"] as JsonArray).items.map { it as JsonObject }
        assertTrue("$formats", "MP4" in formats.map { it["name"].text } && formats.none { it["name"].text == "CASADOC" || it["group"].text == "SOUND" })
        fun save(body: String) = Json.parse(String(p.send("/api/edit/save", """{"id":"$id"$body}""").second).trim().lines().last()) as JsonObject
        assertNotNull("si salva da solo", save("")["error"])
        assertNotNull("senza suono", save(""","format":"MP3"""")["error"])
        val made = save(""","format":"MP4","light":true""")
        try {
            assertTrue(Json.compact(made), made["name"].text!!.startsWith("prova esportata"))
            assertTrue(p.get("/api/file", "at" to made["at"].text!!).second.size > 1_000)
            val length = android.media.MediaMetadataRetriever().run { setDataSource(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "CasaDoc/${made["name"].text}").path); extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong().also { release() } }
            assertEquals(2000f, length.toFloat(), 100f)
            until("finito anche sul telefono") { app.files.state.value == null }
        } finally {
            made["name"].text?.let { File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "CasaDoc/$it").delete() }
        }
        p.post("close", """{"id":"$id"}""")
    }

    /** Un file coi livelli si riscrive, se nessun altro l'ha toccato. */
    @Test fun aLayeredFileIsWrittenOver() {
        photo("prova strati.jpg", 600, 400)
        val p = page()
        val o = p.open("prova strati.jpg")
        val made = String(p.send("/api/edit/save", """{"id":"${o["id"].text}","format":"ORA","name":"prova livelli"}""").second)
        assertTrue(made, "prova livelli.ora" in made)
        // da una foto del telefono i livelli vanno in Documenti
        val state = Json.parse(String(p.get("/api/edit/state", "id" to o["id"].text!!).second)) as JsonObject
        assertTrue(state.yes("over"))
        val file = app.library.list().single { it.file?.name == "prova livelli.ora" }.file!!
        val was = file.lastModified() to file.length()
        p.act(o["id"].text!!, """{"do":"add-empty","over":"${o.layer()}"}""")
        val over = String(p.send("/api/edit/save", """{"id":"${o["id"].text}"}""").second)
        assertTrue(over, "\"name\"" in over)
        assertEquals(SaveFormat.ORA, SaveFormat.ofLayers(file))
        assertTrue(was != file.lastModified() to file.length())
        assertEquals("una copia sola", 1, app.library.list().size)
    }
}
