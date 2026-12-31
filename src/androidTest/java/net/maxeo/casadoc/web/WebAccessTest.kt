package net.maxeo.casadoc.web

import android.app.KeyguardManager
import android.app.NotificationManager
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.view.WindowManager
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.VaultAsk
import net.maxeo.casadoc.code.FoundCode
import net.maxeo.casadoc.code.Gray
import net.maxeo.casadoc.edit.EditTarget
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.smoke.Samples
import net.maxeo.casadoc.vault.VaultLevel
import net.maxeo.casadoc.ui.web.CodeReader
import net.maxeo.casadoc.vault.clearPhoneKeys
import net.maxeo.casadoc.view.card.barcode.Barcode
import net.maxeo.casadoc.code.CodeReader as Reader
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
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.net.URLEncoder

/** «Dal computer» acceso davvero, sull'indirizzo dell'emulatore: quello che si raggiunge, e quando si spegne. Mette e toglie il blocco schermo: solo sull'emulatore. */
@RunWith(AndroidJUnit4::class)
class WebAccessTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val app = context.applicationContext as CasadocApp
    private val word = "zefir" + (1..7).map { ('a'..'z').random() }.joinToString("")
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var model: AppViewModel
    private lateinit var base: String
    private var cookie = ""
    private var sign = ""
    private val folder = File(Environment.getExternalStorageDirectory(), "Prova dal computer")

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { String(it.readBytes()) }

    private fun <T> ask(block: () -> T): T {
        var out: Result<T>? = null
        instrumentation.runOnMainSync { out = runCatching(block) }
        return out!!.getOrThrow()
    }

    private fun until(what: String, seconds: Int = 60, done: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (!ask { done() }) {
            assertTrue("non arriva: $what", System.currentTimeMillis() < end)
            Thread.sleep(100)
        }
    }

    @Before fun start() {
        assumeTrue("solo sull'emulatore", Build.HARDWARE in listOf("ranchu", "goldfish"))
        assumeTrue("serve Android 11", Build.VERSION.SDK_INT >= 30)
        shell("appops set ${context.packageName} MANAGE_EXTERNAL_STORAGE allow")
        shell("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
        app.settings.introSeen()
        folder.mkdirs()
        shell("svc wifi enable")
        until("il Wi-Fi", 60) { LocalAddress.now(emptySet())?.link?.startsWith("wlan") == true }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity {
            model = ViewModelProvider(it)[AppViewModel::class.java]
            it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        turnOn()
    }

    private fun turnOn() {
        ask { app.web.choose(Entry.PASSWORD) }
        ask { app.web.start() }
        until("acceso") { app.web.state.value.run { address != null || problem != null || proposed != null } }
        base = app.web.state.value.run { address ?: error("$problem $proposed") }
    }

    @After fun clean() {
        if (!::scenario.isInitialized) return
        shell("svc wifi enable")
        ask { app.web.stop() }
        scenario.close()
        app.library.list().forEach { app.library.delete(it.id) }
        while (true) app.library.deleteFolder(app.library.folders().all.firstOrNull()?.id ?: break)
        folder.deleteRecursively()
    }

    private class Reply(val status: Int, val bytes: ByteArray, val headers: Map<String?, List<String>>) {
        val text get() = String(bytes)
    }

    private fun send(path: String, body: ByteArray? = null, type: String = "application/json"): Reply {
        val c = URL(base + path).openConnection() as HttpURLConnection
        c.readTimeout = 60_000
        if (cookie.isNotEmpty()) c.setRequestProperty("Cookie", cookie)
        if (body != null) {
            c.setRequestProperty("Origin", base)
            c.setRequestProperty("Content-Type", type)
            c.setRequestProperty("X-CasaDoc", sign)
            c.doOutput = true
            c.setFixedLengthStreamingMode(body.size)
            c.outputStream.use { it.write(body) }
        }
        val status = c.responseCode
        val bytes = (if (status < 400) c.inputStream else c.errorStream)?.use { it.readBytes() } ?: ByteArray(0)
        c.headerFields["Set-Cookie"]?.firstOrNull { it.startsWith("casadoc-in") }?.let { cookie = it.substringBefore(';') }
        return Reply(status, bytes, c.headerFields)
    }

    private fun get(path: String, vararg query: Pair<String, String>) = send(path + query.joinToString("&", "?") { "${it.first}=${URLEncoder.encode(it.second, "UTF-8")}" })
    private fun post(path: String, body: JsonObject) = send(path, Json.compact(body).toByteArray())
    private fun ats(vararg at: String, to: String = "docs") = JsonObject("at" to JsonArray(at.map(::JsonText)), "to" to JsonText(to))

    private fun login() {
        fun attempt() = post("/api/login", JsonObject("password" to JsonText(app.web.state.value.password!!)))
        var r = attempt()
        // il freno vale anche fra una prova e l'altra
        if ("slow" in r.text) {
            Thread.sleep(Access.PAUSE)
            r = attempt()
        }
        sign = (Json.parse(r.text) as JsonObject)["sign"].text ?: error(r.text)
    }

    private fun list(at: String) = ((Json.parse(get("/api/list", "at" to at).text) as JsonObject)["items"] as JsonArray).items.associate { (it as JsonObject)["name"].text!! to it["at"].text!! }

    private fun recognized(what: String, block: suspend (MainActivity) -> Boolean) {
        var done: Result<Boolean>? = null
        scenario.onActivity { a -> app.scope.launch { done = runCatching { block(a) } } }
        for (i in 0 until 15) {
            Thread.sleep(2000)
            if (done != null) break
            shell("input text $PIN")
            shell("input keyevent 66")
        }
        assertTrue(what, done?.getOrThrow() == true)
    }

    @Test fun listensOnlyOnTheLocalNetwork() {
        assertEquals(200, send("/").status)
        assertEquals("senza entrare niente", 401, get("/api/list", "at" to "docs").status)
        val address = URL(base)
        assertTrue(java.net.InetAddress.getByName(address.host).isSiteLocalAddress)
        for (other in listOf("127.0.0.1", "::1")) assertTrue(other, runCatching { Socket().use { it.connect(InetSocketAddress(other, address.port), 2_000) } }.isFailure)
        // il servizio è acceso, del tipo giusto, e si vede
        val services = shell("dumpsys activity services ${context.packageName}")
        assertTrue(services, "WebService" in services && "isForeground=true" in services)
        assertTrue(context.getSystemService(NotificationManager::class.java).activeNotifications.any { it.id == 31 })
    }

    /** Il telefono vero: libreria, miniature, ZIP, caricamenti. */
    @Test fun filesComeAndGo() {
        login()
        assertTrue("Prova dal computer" in list("phone"))
        val at = list("phone").getValue("Prova dal computer")
        val photo = java.io.ByteArrayOutputStream().also { android.graphics.Bitmap.createBitmap(900, 600, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }.toByteArray()
        for (to in listOf(at, "docs")) {
            val part = post("/api/part", JsonObject("at" to JsonText(to), "name" to JsonText("l'alba 😀.png"), "size" to JsonNumber(photo.size.toLong()), "how" to JsonText("ask"))).let { (Json.parse(it.text) as JsonObject)["id"].text!! }
            // in due volte, come quando la rete cade a metà
            val half = photo.size / 2
            for ((from, bytes) in listOf(0 to photo.copyOf(half), half to photo.copyOfRange(half, photo.size))) {
                assertFalse("a metà non si vede", "l'alba 😀.png" in list(to))
                assertEquals(200, send("/api/upload?id=$part&from=$from", bytes, "application/octet-stream").status)
            }
            val file = list(to).getValue("l'alba 😀.png")
            assertTrue(photo.contentEquals(get("/api/file", "at" to file).bytes))
            for (large in listOf("0", "1")) get("/api/picture", "at" to file, "large" to large).let {
                assertEquals(200, it.status)
                assertNotNull(android.graphics.BitmapFactory.decodeByteArray(it.bytes, 0, it.bytes.size))
            }
        }
        assertTrue(photo.contentEquals(File(folder, "l'alba 😀.png").readBytes()))
        assertTrue(""""count":1""" in post("/api/trash", ats(list(at).getValue("l'alba 😀.png"))).text)
        assertTrue(list(at).isEmpty())
        for (bad in listOf("Android/data", "Android/data/${context.packageName}", "Android/obb", ".Casadoc")) assertEquals(bad, 404, get("/api/list", "at" to list("phone").values.first().substringBefore('/') + "/" + bad).status)
    }

    /** I visori e l'editor dell'app dentro il browser: ogni tipo si apre, e un testo si salva solo se nessuno l'ha toccato intanto. */
    @Test fun filesOpenAndAreEdited() {
        login()
        val at = list("phone").getValue("Prova dal computer")
        Samples.pdf(File(folder, "prova.pdf"))
        File(folder, "prova.md").writeText("# Titolo\n\ntesto")
        File(folder, "prova.csv").writeText("a;b\n1;2\n")
        for ((name, kind) in listOf("prova.md" to "page", "prova.csv" to "page", "prova.pdf" to "leaves")) {
            val file = list(at).getValue(name)
            val a = Json.parse(post("/api/open", JsonObject("at" to JsonText(file), "leaves" to JsonBool(true))).text) as JsonObject
            assertEquals("$name: ${Json.compact(a)}", kind, a["kind"].text)
            if (kind == "page") assertEquals(name, 200, get("/view/${a["id"].text}/").status)
            else for (n in 0..1) get("/api/leaf", "id" to a["id"].text!!, "n" to "$n").let { assertNotNull(android.graphics.BitmapFactory.decodeByteArray(it.bytes, 0, it.bytes.size)) }
        }
        val text = list(at).getValue("prova.md")
        val digest = (Json.parse(post("/api/edit", JsonObject("at" to JsonText(text))).text) as JsonObject)["digest"].text!!
        fun save(what: String) = post("/api/save", JsonObject("at" to JsonText(text), "digest" to JsonText(digest), "text" to JsonText(what))).text
        assertTrue("digest" in save("dal browser"))
        assertEquals("dal browser", File(folder, "prova.md").readText())
        File(folder, "prova.md").writeText("dal telefono")
        assertTrue("conflict" in save("ancora dal browser"))
        assertEquals("dal telefono", File(folder, "prova.md").readText())
    }

    /** Un archivio con la password: si vede che cosa c'è, e per guardarlo la si chiede. */
    @Test fun lockedArchivesAskForTheirPassword() {
        login()
        val at = list("phone").getValue("Prova dal computer")
        File(folder, "chiuso.zip").writeBytes(InstrumentationRegistry.getInstrumentation().context.assets.open("aes.zip.bin").use { it.readBytes() })
        fun take(password: String): JsonObject {
            val a = Json.parse(post("/api/open", JsonObject("at" to JsonText("$at/chiuso.zip"), "password" to JsonText(password))).text) as JsonObject
            val id = a["id"].text!!
            assertTrue("numeri.txt" in get("/api/archive", "id" to id, "path" to "").text)
            return Json.parse(post("/api/inside", JsonObject("id" to JsonText(id), "path" to JsonText("due.txt"))).text) as JsonObject
        }
        assertEquals("""{"password":true,"wrong":false}""", Json.compact(take("")))
        assertEquals("""{"password":true,"wrong":true}""", Json.compact(take("sbagliata")))
        assertEquals(200, get("/api/file", "at" to take("segreta")["at"].text!!).status)
    }

    /** La Cassaforte vera, aperta e poi chiusa: nessuna strada la dà. */
    @Test fun theVaultIsNowhere() {
        shell("locksettings set-pin $PIN")
        try {
            assertTrue(context.getSystemService(KeyguardManager::class.java).isDeviceSecure)
            assertNull("la prova vuole l'app senza cassaforte", ask { app.vault.state })
            val library = app.library
            val note = library.create("Quaderno $word").also { library.saveText(it, "Testo di $word") }
            val file = library.createFile("riga $word".byteInputStream(), "$word.txt", null)
            val stays = library.create("Spesa")
            ask { app.changed() }
            login()
            val before = list("docs")
            assertEquals("prima si vede, se no la ricerca non prova niente", 2, before.keys.count { word in it })
            val ticket = (Json.parse(post("/api/zip", ats("docs:i/$note", "docs:i/$file")).text) as JsonObject)["ticket"].text!!
            recognized("creata") { a -> app.vault.create(a, "Prova", VaultLevel.RECOMMENDED, null, null) }
            until("l'elenco") { model.documents?.size == 3 }
            ask { model.vaultItems.transfers.askMoveIn(setOf(note, file), emptyList()) }
            val asked = ask { model.vaultItems.ask as VaultAsk.MoveIn }
            ask {
                model.vaultItems.ask = null
                model.vaultItems.transfers.moveIn(asked)
            }
            until("lo spostamento", 120) { model.vaultItems.documents?.size == 2 && model.work == null }
            val inside = ask { model.vaultItems.documents!!.map { it.id } }
            assertEquals("lo ZIP chiesto prima", 404, get("/api/zip", "ticket" to ticket).status)
            nowhere("aperta", inside + note + file, stays)
            ask { app.vault.close() }
            nowhere("chiusa", inside + note + file, stays)
        } finally {
            ask { app.vault.close() }
            shell("locksettings clear --old $PIN")
            File(context.filesDir, "vault").deleteRecursively()
            ask { app.vault.reload() }
            clearPhoneKeys()
        }
    }

    private fun nowhere(state: String, ids: List<String>, stays: String) {
        val replies = ArrayList<Pair<String, Reply>>()
        fun look(path: String, vararg query: Pair<String, String>) = get(path, *query).also { replies += "$path ${query.toList()}" to it }
        assertEquals(state, mapOf("Spesa" to "docs:i/$stays"), list("docs"))
        for (at in listOf("docs", "phone")) {
            look("/api/list", "at" to at)
            for (q in ids + word + "Quaderno" + "Testo") look("/api/search", "at" to at, "q" to q)
        }
        val vault = File(context.filesDir, "vault")
        val files = vault.walkTopDown().toList()
        assertTrue("la cassaforte c'è", files.size > 2)
        val root = list("phone").values.first().substringBefore('/')
        val up = "../".repeat(8)
        val places = ids.flatMap { listOf("docs:i/$it", "docs:f/$it") } + files.flatMap { f -> listOf(f.path, "docs:i/${f.name}", "$root${f.path}", "$root/$up${f.path.drop(1)}", "docs:i/$up${f.path.drop(1)}") } +
            listOf("vault", "docs:vault", "docs:i/../vault", "$root/Android/data/${context.packageName}")
        for (at in places) {
            for (path in listOf("list", "file", "text", "picture")) assertEquals("$state $path $at", 404, look("/api/$path", "at" to at).status)
            for (path in listOf("zip", "copy", "move", "trash")) post("/api/$path", ats(at, to = if (at.startsWith("docs")) "docs" else list("phone").values.first())).let {
                replies += "$path $at" to it
                assertTrue("$state $path $at ${it.text}", it.status in setOf(400, 404) || """"count":0""" in it.text)
            }
            for (path in listOf("open", "edit")) post("/api/$path", JsonObject("at" to JsonText(at))).let {
                replies += "$path $at" to it
                assertEquals("$state $path $at", 404, it.status)
            }
        }
        // l'indirizzo non è un percorso: quello che si scrive lì non arriva a nessun file
        for (path in listOf("/vault", "/files/vault", "/../files/vault", "/%2e%2e/files/vault", "/web-access/../vault", "/api/vault")) assertEquals(path, 404, look(path).status)
        for ((what, r) in replies) assertFalse("$state: la parola in $what", word in r.text || word in r.headers.toString())
        assertTrue(File(context.cacheDir, "work").walkTopDown().none { it.isFile && word in String(it.readBytes(), Charsets.ISO_8859_1) })
    }

    /** Con la Cassaforte vera, aperta: [block] riceve come ci si sposta un documento, e aspetta che sia dentro. */
    private fun withVault(block: (moveIn: (String) -> Unit) -> Unit) {
        shell("locksettings set-pin $PIN")
        try {
            recognized("creata") { a -> app.vault.create(a, "Prova", VaultLevel.RECOMMENDED, null, null) }
            block { id ->
                ask { app.changed() }
                until("l'elenco") { model.documents?.any { it.id == id } == true }
                ask { model.vaultItems.transfers.askMoveIn(setOf(id), emptyList()) }
                val asked = ask { model.vaultItems.ask as VaultAsk.MoveIn }
                ask {
                    model.vaultItems.ask = null
                    model.vaultItems.transfers.moveIn(asked)
                }
                until("lo spostamento", 120) { app.library.summaryOf(id) == null && model.work == null }
            }
        } finally {
            ask { app.vault.close() }
            shell("locksettings clear --old $PIN")
            File(context.filesDir, "vault").deleteRecursively()
            ask { app.vault.reload() }
            clearPhoneKeys()
        }
    }

    private fun random(size: Int) = ByteArray(size).also { java.util.Random(7).nextBytes(it) }

    /** Un documento va in Cassaforte mentre uno ZIP che lo contiene sta uscendo: quello di adesso, e uno che non è ancora stato scritto. */
    @Test fun movingIntoTheVaultStopsAZip() = withVault { moveIn ->
        login()
        for (current in listOf(true, false)) {
            val large = app.library.createFile(random(12_000_000).inputStream(), "grande.bin", null)
            val note = app.library.create("Quaderno $word").also { app.library.saveText(it, "Testo di $word") }
            val ticket = (Json.parse(post("/api/zip", ats("docs:i/$large", "docs:i/$note")).text) as JsonObject)["ticket"].text!!
            val c = URL("$base/api/zip?ticket=$ticket").openConnection() as HttpURLConnection
            c.setRequestProperty("Cookie", cookie)
            val got = java.io.ByteArrayOutputStream()
            // si legge appena un po': il resto aspetta nel telefono finché non si va avanti
            c.inputStream.use { input ->
                got.write(input.read())
                moveIn(if (current) large else note)
                assertTrue("lo ZIP non deve arrivare intero", runCatching { input.copyTo(got) }.isFailure)
            }
            if (current) assertTrue("è uscito quasi tutto: ${got.size()}", got.size() < 10_000_000)
            assertFalse(word in String(got.toByteArray(), Charsets.ISO_8859_1))
            assertEquals("è ancora acceso", 200, send("/").status)
            for (d in app.library.list()) app.library.delete(d.id)
        }
    }

    /** Un file cambia nome mentre esce, dal browser o dal telefono, e poi va in Cassaforte: si ferma lo stesso. Android lascerebbe leggerlo fino in fondo. */
    @Test fun aRenamedFileMovingIntoTheVaultStops() = withVault { moveIn ->
        login()
        val name = "$word.mp4"
        for (how in listOf("rinominato dal browser", "a pezzi, spostato dove il nome è preso", "in uno ZIP, rinominato dal telefono")) {
            val id = app.library.createFile(random(12_000_000).inputStream(), name, null)
            val old = app.library.file(id)!!
            val c = URL(if ("ZIP" in how) "$base/api/zip?ticket=" + (Json.parse(post("/api/zip", ats("docs:i/$id")).text) as JsonObject)["ticket"].text!! else "$base/api/file?at=docs:i/$id").openConnection() as HttpURLConnection
            c.setRequestProperty("Cookie", cookie)
            if ("pezzi" in how) c.setRequestProperty("Range", "bytes=5-")
            var got = 1
            c.inputStream.use { input ->
                input.read()
                when {
                    "browser" in how -> assertEquals(200, post("/api/rename", JsonObject("at" to JsonText("docs:i/$id"), "name" to JsonText("altro"))).status)
                    "pezzi" in how -> {
                        val folder = app.library.createFolder("Presi", null)
                        app.library.createFile("x".byteInputStream(), name, folder)
                        app.library.moveTo(folder, listOf(id))
                    }
                    else -> app.library.rename(id, "altro")
                }
                assertFalse("$how: il nome non è cambiato", old.exists())
                moveIn(id)
                val buffer = ByteArray(1 shl 16)
                assertTrue("$how: è arrivato intero", runCatching { while (true) got += input.read(buffer).also { if (it < 0) return@runCatching } }.isFailure || got < 11_000_000)
            }
            assertTrue("$how: è uscito quasi tutto, $got", got < 10_000_000)
            for (d in app.library.list()) app.library.delete(d.id)
        }
    }

    /** Un documento va in Cassaforte mentre lo si copia: dopo non deve nascerne nessuna copia. */
    @Test fun movingIntoTheVaultStopsACopy() = withVault { moveIn ->
        login()
        for (kind in listOf("file", "nota")) {
            val id = if (kind == "file") app.library.createFile(random(60_000_000).inputStream(), "grande.bin", null)
            else app.library.create("Quaderno").also { app.library.addAttachment(it, random(40_000_000).inputStream(), "grande.bin", null) }
            var then: Set<String>? = null
            val copies = java.util.concurrent.atomic.AtomicInteger()
            // una copia dopo l'altra: quando il documento sparisce ce n'è una a metà
            val copier = Thread { while (""""count":1""" in post("/api/copy", ats("docs:i/$id")).text) copies.incrementAndGet() }
            val watcher = Thread {
                while (then == null) app.library.atomically { if (app.library.summaryOf(id) == null) then = app.library.list().map { it.id }.toSet() }
            }
            copier.start()
            watcher.start()
            // una copia intera, se no non si sa se la prossima è cominciata
            until("una copia") { copies.get() > 0 || !copier.isAlive }
            assertTrue("si copiava", copies.get() > 0)
            moveIn(id)
            copier.join()
            watcher.join()
            assertEquals("$kind: nato dopo", then, app.library.list().map { it.id }.toSet())
            assertTrue(File(context.cacheDir, "work").walkTopDown().none { it.isFile && it.length() > 1_000_000 })
            for (d in app.library.list()) app.library.delete(d.id)
        }
    }

    /** Sulla memoria condivisa vera: che cosa apre un nome travestito, e che da qui non apre niente. */
    @Test fun disguisedNamesOnTheRealStorage() {
        login()
        val top = Environment.getExternalStorageDirectory()
        val own = context.externalMediaDirs.first().also { it.mkdirs() }
        File(own, "$word.txt").writeText(word)
        val root = list("phone").getValue("Prova dal computer").substringBefore('/') + "/"
        val names = listOf("Andr\u200Boid", "Andr\u200Boid/data", "Android/da\u200Bta", "ANDROID/DATA", "\u200B.Casadoc", "Android/MEDIA/${context.packageName}", "Android/media/net.maxeo.ca\u017Fadoc", "Android/media/net.maxeo.casa\u200Bdoc")
        val opens = names.associateWith { File(top, it).exists() }
        android.util.Log.i("WebAccessTest", "aprono qualcosa: " + opens.entries.joinToString { (n, y) -> n.map { if (it.code < 128) "$it" else "<%04X>".format(it.code) }.joinToString("") + "=$y" })
        try {
            assertTrue("la cartella dell'app c'è, scritta in un altro modo", opens.getValue("Android/MEDIA/${context.packageName}"))
            for (n in names.drop(1)) for (path in listOf("list", "file")) for (at in listOf(n, "$n/$word.txt")) get("/api/$path", "at" to root + at).let {
                assertEquals("$path $at", 404, it.status)
                assertFalse(word in it.text)
            }
            // una cartella vera con quel nome, dove i segni invisibili contano: chiusa lo stesso
            val real = File(folder, "Andr\u200Boid/data").also { it.mkdirs() }
            assertTrue(real.isDirectory)
        } finally {
            File(own, "$word.txt").delete()
        }
    }

    /** Dopo dieci password sbagliate il telefono avvisa, una volta sola. Dura quasi un minuto: un tentativo ogni 5 secondi. */
    @Test fun tooManyWrongPasswordsAreTold() {
        val manager = context.getSystemService(NotificationManager::class.java)
        fun told() = manager.activeNotifications.any { it.id == 34 }
        fun wrong() = post("/api/login", JsonObject("password" to JsonText("sbagliata"))).text
        var last = ""
        for (i in 1..12) {
            last = wrong()
            if ("shut" in last) break
            assertFalse("troppo presto", told())
            Thread.sleep(Access.PAUSE + 50)
        }
        assertTrue(last, "shut" in last)
        until("l'avviso", 10) { told() }
        manager.cancel(34)
        repeat(3) { wrong() }
        Thread.sleep(6_000)
        assertFalse("una volta sola", told())
        assertTrue("nemmeno quella giusta", "shut" in post("/api/login", JsonObject("password" to JsonText(app.web.state.value.password!!))).text)
        scanned()
        ask { app.web.reopen() }
        login()
    }

    /** Un codice come lo vede la fotocamera: [rows] disegnato, col bordo bianco. */
    private fun seen(rows: List<String>): List<FoundCode> {
        val dot = 6
        val side = (rows.size + 8) * dot
        return Reader.read(Gray(side, side, ByteArray(side * side) { i ->
            if (rows.getOrNull(i / side / dot - 4)?.getOrNull(i % side / dot - 4) == '1') 0 else -1
        }))
    }

    /** Dal disegno che la pagina mostra all'ingresso, con lo stesso lettore della fotocamera. */
    private fun scanned() {
        var waiting = ""
        fun page(path: String): Pair<JsonObject, HttpURLConnection> {
            val c = URL(base + path).openConnection() as HttpURLConnection
            c.setRequestProperty("Origin", base)
            c.setRequestProperty("Content-Type", "application/json")
            if (waiting.isNotEmpty()) c.setRequestProperty("Cookie", waiting)
            c.doOutput = true
            c.outputStream.use { it.write("{}".toByteArray()) }
            return Json.parse(String(c.inputStream.use { it.readBytes() })) as JsonObject to c
        }
        val (shown, c) = page("/api/page")
        waiting = c.headerFields["Set-Cookie"]!!.first { it.startsWith("casadoc-out") }.substringBefore(';')
        val code = seen((shown["code"] as JsonArray).items.map { it.text!! }).single()
        assertTrue(CodeReader.ours(code))
        assertNotNull(ask { app.web.scanned(code.text) })
        assertNull("una volta sola", ask { app.web.scanned(code.text) })
        val (inside, entered) = page("/api/claim")
        sign = inside["sign"].text ?: error("non è entrato")
        cookie = entered.headerFields["Set-Cookie"]!!.first { it.startsWith("casadoc-in") }.substringBefore(';')
        assertEquals(200, get("/api/list", "at" to "docs").status)
    }

    /** I codici di altri non arrivano nemmeno a «Dal computer». */
    @Test fun onlyTheCodeOfThePageCounts() {
        fun drawn(text: String) = Barcode.QR.modules(text.toByteArray())!!.let { m -> (0 until m.height).map { y -> (0 until m.width).joinToString("") { x -> if (m[x, y]) "1" else "0" } } }
        for (other in listOf("https://example.invalid/casadoc-web:" + "a".repeat(27), "casadoc-web:", "casadoc-web:" + "a".repeat(26), "casadoc-web:" + "a".repeat(28), "WIFI:S:casa;T:WPA;P:segreta;;")) {
            val code = seen(drawn(other)).single()
            assertEquals(other, code.text)
            assertFalse(other, CodeReader.ours(code))
        }
        assertTrue(CodeReader.ours(seen(drawn("casadoc-web:" + "a".repeat(27))).single()))
        scanned()
    }

    /** Quello che è aperto in un editor sul telefono non si tocca dal computer. */
    @Test fun whatIsOpenOnThePhoneIsHeld() {
        login()
        fun held(id: String, name: String) {
            for (path in listOf("trash", "move")) {
                val folder = app.library.createFolder("Altrove", null, numbered = true)
                post("/api/$path", ats("docs:i/$id", to = "docs:f/$folder")).text.let { assertTrue("$path $name: $it", """"count":0""" in it && name in it) }
            }
            assertEquals(409, post("/api/rename", JsonObject("at" to JsonText("docs:i/$id"), "name" to JsonText("x"))).status)
            assertNotNull(app.library.summaryOf(id))
        }
        val text = app.library.createFile("ciao".byteInputStream(), "appunti.txt", null)
        ask { model.editing.open(EditTarget.LibraryFile(text), "appunti.txt") }
        until("il testo") { model.editing.session != null }
        held(text, "appunti")
        ask { model.editing.close() }
        until("chiuso") { model.editing.session == null }
        val letter = Samples.docx(File(context.cacheDir, "lettera.docx")).let { f -> f.inputStream().use { app.library.createFile(it, "lettera.docx", null) }.also { f.delete() } }
        ask { model.office.open(EditTarget.LibraryFile(letter), "lettera.docx") }
        until("la lettera") { model.office.session != null }
        held(letter, "lettera")
        ask { model.office.close() }
        until("chiuso") { model.office.session == null }
        val png = java.io.ByteArrayOutputStream().also { android.graphics.Bitmap.createBitmap(90, 60, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }.toByteArray()
        val photo = app.library.createFile(png.inputStream(), "mare.png", null)
        ask { model.openFile(app.library.file(photo)!!, offer = false) }
        until("la foto") { model.inner.isNotEmpty() }
        held(photo, "mare")
        ask { model.inner.clear() }
        ask { app.changed() }
        assertTrue("chiuso si può", """"count":1""" in post("/api/trash", ats("docs:i/$photo")).text)
    }

    @Test fun changingNetworkStopsIt() {
        login()
        val link = LocalAddress.now(emptySet())!!.link
        assumeTrue("serve il Wi-Fi: è $link", link.startsWith("wlan"))
        shell("svc wifi disable")
        until("spento", 30) { app.web.state.value.address == null }
        assertNotNull(ask { app.web.state.value.problem })
        assertTrue(ask { app.web.state.value.guests.isEmpty() })
        until("l'avviso", 10) { context.getSystemService(NotificationManager::class.java).activeNotifications.any { it.id == 33 } }
        gone()
    }

    /** Il servizio si ferma da sé, un attimo dopo il sito. */
    private fun gone() {
        val end = System.currentTimeMillis() + 10_000
        while ("WebService" in shell("dumpsys activity services ${context.packageName}").substringAfter("ServiceRecord", "")) {
            assertTrue("il servizio resta", System.currentTimeMillis() < end)
            Thread.sleep(200)
        }
    }

    /** Spento appena acceso, quando il servizio è chiesto ma non è ancora arrivato: Android chiuderebbe l'app. */
    @Test fun stoppingAsSoonAsItStarts() {
        repeat(5) {
            ask { app.web.stop() }
            ask { app.web.start() }
            runBlocking(kotlinx.coroutines.Dispatchers.Main) {
                app.web.state.first { it.address != null || it.problem != null || it.proposed != null }
                assertNotNull(app.web.state.value.toString(), app.web.state.value.address)
                app.web.stop()
            }
        }
        gone()
        turnOn()
        assertEquals("si riaccende", 200, send("/").status)
        until("la notifica", 10) { context.getSystemService(NotificationManager::class.java).activeNotifications.any { it.id == 31 } }
    }

    /** Resta solo la rete cellulare, che nell'emulatore ha un indirizzo come quelli di casa: non ci si accende. */
    @Test fun neverOnTheCellularNetwork() {
        ask { app.web.stop() }
        shell("svc wifi disable")
        until("senza Wi-Fi", 30) { LocalAddress.now(emptySet())?.link?.startsWith("wlan") != true }
        assumeTrue("serve un indirizzo che sembri di casa", LocalAddress.now(emptySet()) != null)
        ask { app.web.start() }
        until("la risposta") { !app.web.state.value.starting }
        assertNull(ask { app.web.state.value.address })
        assertNotNull(ask { app.web.state.value.problem })
    }

    @Test fun changingThePasswordDisconnects() {
        login()
        assertEquals(200, get("/api/list", "at" to "docs").status)
        runBlocking { app.web.change("un-altra-lunga") }
        assertEquals(401, get("/api/list", "at" to "docs").status)
        // sul telefono non resta in chiaro
        assertFalse("un-altra-lunga" in File(context.dataDir, "shared_prefs/web.xml").readText())
    }

    @Test fun askingWithoutAPassword() {
        ask { app.web.choose(Entry.OPEN) }
        send("/api/page", "{}".toByteArray()).let { r -> cookie = r.headers["Set-Cookie"]!!.single().substringBefore(';') }
        val number = ((Json.parse(post("/api/ask", JsonObject()).text) as JsonObject)["number"] as JsonNumber).raw
        until("la richiesta") { app.web.state.value.asking.size == 1 }
        val asking = ask { app.web.state.value.asking.single() }
        assertEquals(number, "${asking.number}")
        assertEquals("finché non si risponde", 401, get("/api/list", "at" to "docs").status)
        ask { app.web.answer(asking, true) }
        sign = (Json.parse(post("/api/claim", JsonObject()).text) as JsonObject)["sign"].text!!
        assertEquals(200, get("/api/list", "at" to "docs").status)
        until("chi c'è") { app.web.state.value.guests.size == 1 }
        ask { app.web.disconnect(app.web.state.value.guests.single()) }
        assertEquals(401, get("/api/list", "at" to "docs").status)
    }

    private companion object {
        const val PIN = "1234"
    }
}
