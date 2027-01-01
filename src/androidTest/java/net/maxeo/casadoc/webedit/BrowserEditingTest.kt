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
import net.maxeo.casadoc.convert.Target
import net.maxeo.casadoc.convert.media.SoundSink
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
import net.maxeo.casadoc.soundedit.SoundCommands
import net.maxeo.casadoc.web.Access
import net.maxeo.casadoc.web.Entry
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
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Collections
import kotlin.concurrent.thread

/** Gli editor dal browser col sito acceso davvero: foto e montaggi che si aprono, si modificano, passano di mano e non si perdono. Solo sull'emulatore. */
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
        main { app.web.stop(); model.taking = null; model.photoEditor.later(); model.photoEditor.close(); model.videoEditor.close(); model.soundEditor.close() }
        until("tutto chiuso", 20) { app.browserEditing.documents().isEmpty() && model.soundEditor.session == null && model.videoEditor.session == null }
        Thread.sleep(6_000)
        scenario.close()
        app.library.list().forEach { app.library.delete(it.id) }
        app.montageDesk.projects.list().filter { it.name.startsWith("prova") }.forEach { app.montageDesk.projects.delete(it.id) }
        app.photoDesk.drafts.all().filter { it.value.first.title.startsWith("prova") }.keys.forEach(app.photoDesk.drafts::delete)
        app.soundDesk.drafts.all().keys.filter { it.title.startsWith("prova") }.forEach { app.soundDesk.drafts.delete(it.id) }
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

    // ---------------------------------------------------------------- audio

    /** Una nota che sale, per canale, in un WAV. */
    private fun sound(name: String, seconds: Int) = File(folder, name).also { f ->
        SoundSink.open(f, Target.valueOf(f.extension.uppercase()), 44_100, 2, 192).use { to ->
            val b = ShortArray(44_100 * seconds * 2) { i -> (Math.sin((i / 2) * (200 + i / 2 / 2_000) * 2 * Math.PI / 44_100) * 12_000).toInt().toShort() }
            to.write(b, b.size)
            to.finish()
        }
    }

    /** Lo stesso audio tagliato dal browser e dall'app con gli stessi comandi dà lo stesso file; quello che si ascolta è quello che si salva. */
    @Test fun anAudioIsCutTheSameHereAndThere() {
        val f = sound("prova voce.wav", 30)
        val was = f.readBytes()
        val p = page()
        val o = p.open("prova voce.wav")
        val id = o["id"].text!!
        assertEquals("audio", o["kind"].text)
        assertFalse("il percorso non esce", folder.path in Json.compact(o))
        val s = Stream(p, id)
        fun state() = Json.parse(String(p.get("/api/edit/state", "id" to id).second)) as JsonObject
        until("l'onda") { app.soundDesk.maps.known(f) != null }
        val tag = (o["files"] as JsonObject).fields.keys.single()
        until("letta") { ((state()["files"] as JsonObject)[tag] as JsonObject).yes("wave") }
        assertEquals(3_000f, p.get("/api/edit/wave", "id" to id, "file" to tag).second.size.toFloat(), 2f)
        assertEquals(404, p.get("/api/edit/wave", "id" to id, "file" to "0011223344556677").first)
        // un gesto è un passo solo
        val piece = ((((o["project"] as JsonObject)["pieces"] as JsonArray).items.single()) as JsonObject)["id"].text!!
        for (end in 29 downTo 26) p.act(id, """{"do":"trim","piece":"$piece","end":${end}000000}""", live = true)
        assertEquals(25_000_000L, p.act(id, """{"do":"trim","piece":"$piece","end":25000000}""").number("length"))
        assertEquals(20_000_000L, p.act(id, """{"do":"cut","from":4000000,"to":9000000}""").number("length"))
        p.act(id, """{"do":"copy","from":1000000,"to":2000000}""")
        val last = p.act(id, """{"do":"paste","at":12000000}""")
        assertEquals(21_000_000L, last.number("length"))
        assertEquals("da togliere tutto no", 409, p.send("/api/edit/do", """{"id":"$id","orders":[{"do":"cut","from":0,"to":21000000}]}""").first)
        // l'originale è di un browser solo, e il telefono lo sa
        assertEquals("browser", (p.post("open", """{"at":${Json.compact(JsonText(p.at("prova voce.wav")))}}""")["held"] as JsonObject)["by"].text)
        val formats = Json.parse(String(p.get("/api/edit/formats", "id" to id).second)) as JsonObject
        assertEquals("WAV", formats["like"].text)
        fun save(how: String) = (Json.parse(String(p.send("/api/edit/save", """{"id":"$id",$how}""").second).trim().lines().last()) as JsonObject).also { assertNotNull(Json.compact(it), it["at"]) }
        val made = save(""""format":"WAV"""")
        val there = File(folder, made["name"].text!!)
        assertEquals("prova voce tagliato.wav", there.name)
        assertEquals("prova diversa.m4a", save(""""format":"M4A","name":"prova diversa"""")["name"].text)
        assertTrue("fuori dalla cartella no", "error" in String(p.send("/api/edit/save", """{"id":"$id","format":"WAV","name":"../fuori"}""").second))
        assertTrue("si ascolta quello che si salva", there.readBytes().contentEquals(p.get("/api/edit/hear", "id" to id, "v" to "${state().number("sound")}").second))
        assertFalse("salvato: niente da riprendere", state().yes("changed"))
        p.post("close", """{"id":"$id"}""")
        until("il canale chiuso") { s.over }
        assertTrue(was.contentEquals(f.readBytes()))

        // gli stessi comandi, dati dall'app
        val volume = Environment.getExternalStorageDirectory()
        val item = net.maxeo.casadoc.format.ManifestItem("prova", f.name, "prova voce", JsonObject())
        main { model.soundEditor.open(RetouchTarget(f, item, null, volume)) }
        until("aperto nell'app") { model.soundEditor.session != null }
        main {
            val e = model.soundEditor.session!!
            fun run(text: String) = assertTrue(text, e.run(SoundCommands.read(Json.parse(text))))
            run("""{"do":"trim","piece":"${e.project.pieces.single().id}","end":25000000}""")
            run("""{"do":"cut","from":4000000,"to":9000000}""")
            run("""{"do":"copy","from":1000000,"to":2000000}""")
            run("""{"do":"paste","at":12000000}""")
            model.soundEditor.save(net.maxeo.casadoc.video.SaveFormat.WAV, "prova dall'app")
        }
        val here = File(folder, "prova dall'app.wav")
        until("salvato dall'app") { !model.soundEditor.saving && here.isFile }
        assertTrue("lo stesso file", here.readBytes().contentEquals(there.readBytes()))
        main { model.soundEditor.close() }
    }

    /** Il browser se ne va, e il telefono riprende da dove si era; da uno all'altro passa tutto. */
    @Test fun anAudioPassesFromTheBrowserToThePhone() {
        val f = sound("prova passa.wav", 10)
        val p = page()
        val id = p.open("prova passa.wav")["id"].text!!
        Stream(p, id)
        p.act(id, """{"do":"split","at":5000000}""")
        val item = net.maxeo.casadoc.format.ManifestItem("prova", f.name, "prova passa", JsonObject())
        val target = RetouchTarget(f, item, null, Environment.getExternalStorageDirectory())
        main { model.soundEditor.open(target) }
        until("la domanda") { model.taking != null }
        main { model.taking!!.go() }
        until("sul telefono") { model.soundEditor.session != null }
        main { assertEquals(2, model.soundEditor.session!!.project.pieces.size) }
        assertEquals(410, p.get("/api/edit/hear", "id" to id, "v" to "1").first)
        // chiudendo resta la bozza: riaprendo si sceglie, e si può ricominciare
        main { model.soundEditor.close() }
        until("la bozza") { app.soundDesk.drafts.all().keys.any { it.origin.path == f.path } }
        main { model.soundEditor.open(target) }
        until("la scelta") { model.soundEditor.unfinished != null }
        main { model.soundEditor.resume() }
        until("ripreso") { model.soundEditor.session?.project?.pieces?.size == 2 }
        main { model.soundEditor.close() }
        Thread.sleep(500)
        assertNotNull(p.post("open", """{"at":${Json.compact(JsonText(p.at("prova passa.wav")))}}""")["unfinished"])
        val again = p.post("open", """{"at":${Json.compact(JsonText(p.at("prova passa.wav")))},"fresh":true}""")
        assertFalse(again.yes("changed"))
        p.post("close", """{"id":"${again["id"].text}","discard":true}""")
        until("nessuna bozza") { app.soundDesk.drafts.all().keys.none { it.origin.path == f.path } }
    }
}
