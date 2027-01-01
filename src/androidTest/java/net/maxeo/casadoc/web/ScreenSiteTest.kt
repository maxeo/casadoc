package net.maxeo.casadoc.web

import android.Manifest
import android.os.Environment
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.R
import net.maxeo.casadoc.Section
import net.maxeo.casadoc.archive.ArchiveFormat
import net.maxeo.casadoc.archive.CompressionLevel
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.ui.files.FilesViewModel
import net.maxeo.casadoc.ui.files.Place
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.DataInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipFile
import kotlin.concurrent.thread

/** L'app a schermo intero parlando col sito acceso, come un browser che è entrato con la password: quello che la pagina chiude non si apre da lì. Solo sull'emulatore. */
@RunWith(AndroidJUnit4::class)
class ScreenSiteTest : ScreenKit() {
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var base: String
    private val folder = File(Environment.getExternalStorageDirectory(), "Prova schermo")
    private var cookie = ""
    private var sign = ""
    private var stream: HttpURLConnection? = null
    private val files get() = ViewModelProvider(screens.shown!!.owner)[FilesViewModel::class.java]

    @Before fun enter() {
        instrumentation.uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.RECORD_AUDIO)
        folder.mkdirs()
        shell("svc wifi enable")
        until("il Wi-Fi", 60) { LocalAddress.now(emptySet())?.link?.startsWith("wlan") == true }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        ask {
            app.web.choose(Entry.PASSWORD)
            app.web.start()
        }
        until("acceso", 30) { app.web.state.value.run { address != null || problem != null || proposed != null } }
        base = app.web.state.value.run { address ?: error("$problem $proposed") }
        fun attempt(): String {
            Thread.sleep(Access.PAUSE)
            return String(request("/api/login", Json.compact(JsonObject("password" to JsonText(app.web.state.value.password!!)))).second)
        }
        val answer = attempt().let { if ("slow" in it) attempt() else it }
        sign = (Json.parse(answer) as JsonObject)["sign"].text ?: error(answer)
    }

    @After fun leave() {
        if (!::scenario.isInitialized) return
        stream?.disconnect()
        ask { app.web.stop() }
        scenario.close()
        folder.deleteRecursively()
    }

    // ---------------------------------------------------------------- un browser che è entrato

    private fun request(path: String, body: String? = null): Pair<Int, ByteArray> {
        val c = URL(base + path).openConnection() as HttpURLConnection
        c.readTimeout = 60_000
        if (cookie.isNotEmpty()) c.setRequestProperty("Cookie", cookie)
        if (body != null) {
            for ((k, v) in listOf("Origin" to base, "Content-Type" to "application/json", "X-CasaDoc" to sign)) c.setRequestProperty(k, v)
            c.doOutput = true
            c.outputStream.use { it.write(body.toByteArray()) }
        }
        val status = c.responseCode
        c.headerFields["Set-Cookie"]?.firstOrNull { it.startsWith("casadoc-in") }?.let { cookie = it.substringBefore(';') }
        return status to ((if (status < 400) c.inputStream else c.errorStream)?.use { it.readBytes() } ?: ByteArray(0))
    }

    private fun get(path: String, at: String) = request("$path?at=${URLEncoder.encode(at, "UTF-8")}")

    /** I nomi di una cartella della pagina, e dove stanno. */
    private fun list(at: String) = ((Json.parse(String(get("/api/list", at).second)) as JsonObject)["items"] as JsonArray).items.associate { (it as JsonObject)["name"].text!! to it["at"].text!! }

    override fun send(vararg events: JsonObject) = assertEquals(200, request("/api/screen/input", Json.compact(JsonObject("events" to JsonArray(events.toList())))).first)

    private fun screen() {
        assertEquals(200, request("/api/screen", """{"width":1080,"height":2200,"dpi":420}""").first)
        val c = (URL("$base/api/screen/frames").openConnection() as HttpURLConnection).apply { setRequestProperty("Cookie", cookie); readTimeout = 60_000 }
        stream = c
        thread(isDaemon = true) {
            runCatching {
                DataInputStream(c.inputStream.buffered()).use { i ->
                    while (true) {
                        val (head, picture) = i.readInt() to i.readInt()
                        val f = Json.parse(String(ByteArray(head).also(i::readFully))) as JsonObject
                        i.readFully(ByteArray(picture))
                        f["n"]?.let { request("/api/screen/input", """{"seen":${Json.compact(it)}}""") }
                    }
                }
            }
        }
        until("la schermata") { said().size > 3 }
    }

    // ---------------------------------------------------------------- le prove

    /** Una registrazione vera, messa in pausa sul telefono: da lontano non riparte, non si ferma e non si scarica. */
    @Test fun aPausedRecordingStaysPaused() {
        val before = list("docs").keys
        scenario.onActivity { app.recordings.start(Reserved(it), null, "Prova riservata") }
        val end = System.currentTimeMillis() + 10_000
        while (app.recordings.state.value == null && System.currentTimeMillis() < end) Thread.sleep(100)
        assumeTrue("questo emulatore non ha un microfono", app.recordings.state.value != null)
        val known = app.library.list().map { it.id }.toSet()
        val seen = runCatching {
            Thread.sleep(1_500)
            scenario.onActivity { app.recordings.togglePause(Reserved(it)) }
            until("in pausa") { app.recordings.state.value?.paused == true }
            val length = app.recordings.state.value!!.elapsed()
            shell("input keyevent KEYCODE_HOME")
            screen()
            Thread.sleep(1_500)
            val said = ask { said() }
            for (id in listOf(R.string.audio_recording_resume, R.string.audio_recording_stop)) assertFalse("si comanda: $said", text(id) in said)
            assertFalse("il titolo: $said", said.any { "Prova riservata" in it })
            assertEquals("si scarica", before, list("docs").keys)
            assertTrue("è ancora in pausa", app.recordings.state.value!!.run { paused && elapsed() == length })
        }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { s ->
                s.onActivity { app.recordings.stop(Reserved(it)) }
                until("salvata") { app.recordings.state.value == null }
                until("fra i documenti") { app.library.list().any { it.id !in known } }
            }
        } finally {
            documents += app.library.list().map { it.id }.filter { it !in known }
            // quello che si è visto da lontano conta più di come finisce la registrazione
            seen.getOrThrow()
        }
    }

    /** Una copia di sicurezza la pagina non la mostra e non la dà: non si vede nemmeno sullo schermo, e non esce dentro un archivio. */
    @Test fun aBackupDoesNotLeaveInsideAnArchive() {
        val backup = File(folder, "prova.casadocbackup").also { it.writeBytes(byteArrayOf(0x89.toByte(), 'C'.code.toByte(), 'D'.code.toByte(), 'B'.code.toByte(), 13, 10, 26, 10) + ByteArray(5_000) { i -> (i * 7).toByte() }) }
        File(folder, "nota.txt").writeText("x")
        val at = list("phone").getValue(folder.name)
        assertEquals(setOf("nota.txt"), list(at).keys)
        assertEquals(404, get("/api/file", "$at/${backup.name}").first)
        screen()
        press(text(Section.PHONE.label))
        ask { files.go(Place.Folder(folder)) }
        until("la cartella") { said().any { "nota" in it } }
        assertFalse(ask { said() }.any { "casadocbackup" in it })
        for ((name, what) in listOf("sola" to listOf(backup), "insieme" to folder.listFiles()!!.toList())) {
            ask { files.compress(what, name, ArchiveFormat.ZIP, CompressionLevel.NORMAL, null) }
            Thread.sleep(800)
            until("finito") { app.files.state.value == null }
        }
        val inside = folder.listFiles { f -> f.extension == "zip" }!!.flatMap { f -> ZipFile(f).use { z -> z.entries().asSequence().map { it.name }.toList() } }
        assertFalse("è uscita: $inside", inside.any { "casadocbackup" in it })
        assertTrue(backup.exists())
    }

    /** Il telefono non si collega dove dice chi guarda. */
    @Test fun noOtherServerIsReached() {
        val heard = AtomicBoolean()
        ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).use { server ->
            thread(isDaemon = true) { runCatching { while (true) server.accept().use { heard.set(true) } } }
            screen()
            press(text(Section.PHONE.label))
            Thread.sleep(800)
            assertFalse(ask { text(R.string.cloud_add) in said() })
            ask { files.go(Place.Connect(null)) }
            Thread.sleep(1_500)
            assertFalse("il modulo", ask { files.place is Place.Connect })
            assertNull(ask { files.remote })
            assertFalse("si è collegato", heard.get())
        }
    }
}
