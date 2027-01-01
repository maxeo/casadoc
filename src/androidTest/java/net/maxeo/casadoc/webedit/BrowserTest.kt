package net.maxeo.casadoc.webedit

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Environment
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.convert.Target
import net.maxeo.casadoc.convert.media.SoundSink
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.smoke.Samples
import net.maxeo.casadoc.web.Access
import net.maxeo.casadoc.web.Entry
import net.maxeo.casadoc.web.LocalAddress
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import java.io.DataInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Collections
import kotlin.concurrent.thread

/** Il sito acceso davvero, un browser che ci entra, e file di prova in una cartella sola. Solo sull'emulatore. */
abstract class BrowserTest {
    protected val instrumentation = InstrumentationRegistry.getInstrumentation()
    protected val app = instrumentation.targetContext.applicationContext as CasadocApp
    protected lateinit var scenario: ActivityScenario<MainActivity>
    protected lateinit var model: AppViewModel
    protected lateinit var base: String
    protected val folder = File(Environment.getExternalStorageDirectory(), "Prova editor")
    protected val streams = ArrayList<Stream>()

    protected fun shell(c: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(c)).use { String(it.readBytes()) }
    protected fun <T> main(block: () -> T): T {
        var r: Result<T>? = null
        instrumentation.runOnMainSync { r = runCatching(block) }
        return r!!.getOrThrow()
    }
    protected fun until(what: String, seconds: Int = 40, done: () -> Boolean) {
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

    protected fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity { model = ViewModelProvider(it)[AppViewModel::class.java] }
    }

    @After fun clean() {
        if (!::scenario.isInitialized) return
        streams.forEach(Stream::close)
        main { app.web.stop(); model.taking = null; model.photoEditor.later(); model.photoEditor.close(); model.videoEditor.close(); model.soundEditor.later(); model.soundEditor.close() }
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

    protected inner class Page {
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

    protected fun page() = Page().also { p ->
        fun attempt() = String(p.send("/api/login", Json.compact(JsonObject("password" to JsonText(app.web.state.value.password!!)))).second)
        Thread.sleep(Access.PAUSE)
        var r = attempt()
        if ("slow" in r) { Thread.sleep(Access.PAUSE); r = attempt() }
        p.sign = (Json.parse(r) as JsonObject)["sign"].text ?: error(r)
    }

    protected class Shown(val about: JsonObject, val bytes: ByteArray, val at: Long)

    protected inner class Stream(page: Page, id: String) {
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

    protected fun photo(name: String, w: Int = 3200, h: Int = 2400, color: Int = Samples.GREEN) = File(folder, name).also { f ->
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565).also { it.eraseColor(color) }
        f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        b.recycle()
    }
    /** Una nota che sale, per canale, in un WAV. */
    protected fun sound(name: String, seconds: Int) = File(folder, name).also { f ->
        SoundSink.open(f, Target.valueOf(f.extension.uppercase()), 44_100, 2, 192).use { to ->
            val b = ShortArray(44_100 * seconds * 2) { i -> (Math.sin((i / 2) * (200 + i / 2 / 2_000) * 2 * Math.PI / 44_100) * 12_000).toInt().toShort() }
            to.write(b, b.size)
            to.finish()
        }
    }
    protected fun JsonObject.number(name: String) = (this[name] as JsonNumber).raw.toLong()
    protected fun JsonObject.yes(name: String) = (this[name] as? JsonBool)?.value == true
    protected fun JsonObject.layer() = (((this["project"] as JsonObject)["layers"] as JsonArray).items.last() as JsonObject)["id"].text!!
    protected fun middle(s: Shown) = BitmapFactory.decodeByteArray(s.bytes, 0, s.bytes.size).let { it.getPixel(it.width / 2, it.height / 2) }
    protected fun near(what: String, wanted: Int, got: Int, far: Int = 12) {
        for (s in listOf(16, 8, 0)) assertEquals("$what ${Integer.toHexString(got)}", (wanted shr s and 255).toFloat(), (got shr s and 255).toFloat(), far.toFloat())
    }
}
