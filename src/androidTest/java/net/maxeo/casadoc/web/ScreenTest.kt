package net.maxeo.casadoc.web

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.ParcelFileDescriptor
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.webkit.WebView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.launch
import net.maxeo.casadoc.CameraTarget
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.R
import net.maxeo.casadoc.Section
import net.maxeo.casadoc.Tool
import net.maxeo.casadoc.VaultFlow
import net.maxeo.casadoc.edit.NewFile
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.lock.LockScope
import net.maxeo.casadoc.smoke.Samples
import net.maxeo.casadoc.vault.VaultLevel
import net.maxeo.casadoc.vault.clearPhoneKeys
import net.maxeo.casadoc.web.screen.ScreenBar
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
import java.io.OutputStream
import java.lang.ref.WeakReference
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** L'app intera mandata al browser di un altro dispositivo: come ci si lavora, e che cosa da lì non si raggiunge. Solo sull'emulatore, perché mette un PIN. */
@RunWith(AndroidJUnit4::class)
class ScreenTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as CasadocApp
    private val guest = Guest(1, "Tablet di prova", "10.0.2.2", "t", "s", 0)
    private val other = Guest(2, "Altro telefono", "10.0.2.3", "u", "r", 0)
    private val screens get() = app.web.screens
    private val documents = ArrayList<String>()
    private val folders = ArrayList<String>()
    private val frames = AtomicInteger()
    private val news = CopyOnWriteArrayList<JsonObject>()

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { String(it.readBytes()) }
    private fun <T> ask(block: () -> T): T {
        var out: Result<T>? = null
        instrumentation.runOnMainSync { out = runCatching(block) }
        return out!!.getOrThrow()
    }
    private fun until(what: String, seconds: Int = 20, done: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (!ask { done() }) {
            if (System.currentTimeMillis() > end) throw AssertionError("non arriva: $what. Si vede: ${ask { if (screens.shown == null) null else "${said()} in ${windows().map { "${it.width}×${it.height}" }}" }}")
            Thread.sleep(50)
        }
    }

    @Before fun prepare() {
        assumeTrue(Build.HARDWARE in listOf("ranchu", "goldfish"))
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        if (Build.VERSION.SDK_INT >= 30) shell("appops set ${app.packageName} MANAGE_EXTERNAL_STORAGE allow")
        ask { app.settings.introSeen() }
        shell("input keyevent KEYCODE_HOME")
    }

    @After fun tidy() {
        ask {
            screens.silence = 60_000
            screens.clear()
            app.lock.choose(LockScope.OFF, emptySet())
        }
        documents.forEach { app.library.delete(it); app.library.deleteTrashed(it) }
        folders.forEach(app.library::deleteFolder)
    }

    // ---------------------------------------------------------------- come dal browser

    private fun start(width: Int = 1080, height: Int = 2200, who: Guest = guest, take: Boolean = false) = screens.start(who, width, height, 420, take)

    /** Chi guarda: legge tutto, e dice di averlo visto. */
    private fun watch(who: Guest = guest, answers: Boolean = true) = thread(isDaemon = true) {
        runCatching { screens.frames(who, object : OutputStream() {
            override fun write(b: Int) = Unit
            override fun write(b: ByteArray) {
                val head = ByteBuffer.wrap(b).getInt(0)
                val f = Json.parse(String(b, 8, head)) as JsonObject
                if (f["n"] != null) frames.incrementAndGet() else if (f["beat"] == null) news += f
                if (answers) thread { runCatching { screens.input(who, JsonObject("seen" to (f["n"] as? JsonNumber ?: JsonNumber(0L)))) } }
            }
        }) }.onFailure { Log.i(TAG, "immagini finite", it) }
    }

    private fun open(ready: Int = 3) {
        start()
        watch()
        until("la schermata") { said().size > ready }
    }

    private fun send(vararg events: JsonObject) = screens.input(guest, JsonObject("events" to JsonArray(events.toList())))
    private fun event(kind: String, vararg more: Pair<String, JsonValue>) = JsonObject("t" to JsonText(kind), *more)
    private fun type(text: String) = send(event("text", "text" to JsonText(text)))
    private fun key(name: String, ctrl: Boolean = false, shift: Boolean = false) = send(event("key", "key" to JsonText(name), "ctrl" to JsonBool(ctrl), "shift" to JsonBool(shift)))
    private fun touch(kind: String, p: List<Offset>, i: Int = 0) = send(event("touch", "k" to JsonText(kind), "i" to JsonNumber(i.toLong()), "at" to JsonNumber(System.currentTimeMillis() % 1_000_000_000),
        "p" to JsonArray(p.mapIndexed { n, o -> JsonArray(listOf(JsonNumber(n.toLong()), JsonNumber("${o.x}"), JsonNumber("${o.y}"))) })))
    private fun touch(kind: String, p: Offset) = touch(kind, listOf(p))
    private fun tap(at: Offset, hold: Long = 40) { touch("down", at); Thread.sleep(hold); touch("up", at) }
    private fun back() = send(event("back"))

    // ---------------------------------------------------------------- quello che si vede là

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun windows() = screens.shown!!.input.windows()
    private fun nodes(): List<Pair<SemanticsNode, Offset>> = windows().flatMap { w ->
        val at = IntArray(2).also(w::getLocationOnScreen)
        views(w).filterIsInstance<RootForTest>().flatMap { r -> r.semanticsOwner.getAllSemanticsNodes(false).map { n -> n to n.boundsInWindow.center + Offset(at[0].toFloat(), at[1].toFloat()) } }
    }
    private fun SemanticsNode.words() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + listOfNotNull(config.getOrNull(SemanticsProperties.EditableText)?.text)
    private fun said() = nodes().flatMap { it.first.words() }.filter { it.isNotBlank() }.distinct()
    private fun where(text: String): Offset? = nodes().lastOrNull { text in it.first.words() && it.first.boundsInWindow.run { width > 0 && height > 0 } }?.second
    private fun text(id: Int, vararg args: Any) = app.getString(id, *args)
    private fun press(text: String) {
        until("«$text»") { where(text) != null }
        Thread.sleep(400)
        tap(ask { where(text)!! })
    }
    private val model get() = screens.shown!!.model
    private fun note(title: String, folder: String? = null) = app.library.create(title, folder).also { documents += it }

    // ---------------------------------------------------------------- lavorarci

    @Test fun thePhoneKeepsItsFocus() {
        // dalla shell: un'app appena mandata dietro, prima di Android 12 aspetta qualche secondo ad aprirne un'altra
        shell("am start -W -a ${Settings.ACTION_SETTINGS}")
        Thread.sleep(2000)
        fun focus() = shell("dumpsys window").lines().filter { "mCurrentFocus" in it || "mTopFocusedDisplayId" in it }.map { it.trim() }.filter { "=null" !in it }.distinct()
        val before = focus()
        assertTrue("$before", before.any { "settings" in it })
        open()
        press(text(Section.TOOLS.label))
        until("gli strumenti") { text(Tool.READ_CODE.label) in said() || said().size > 8 }
        val places = ask { nodes().map { it.second } }
        touch("down", Offset(540f, 1500f))
        for (i in 1..12) { Thread.sleep(12); touch("move", Offset(540f, 1500f - i * 75)) }
        touch("up", Offset(540f, 600f))
        Thread.sleep(700)
        assertTrue("non scorre", ask { nodes().map { it.second } } != places)
        assertEquals(before, focus())
        assertTrue("immagini", frames.get() > 0)
    }

    @Test fun typing() {
        note("Spesa")
        open()
        press(text(R.string.library_search))
        until("un campo aperto", 10) { screens.shown!!.input.editing }
        until("la pagina lo sa") { news.any { (it["editing"] as? JsonBool)?.value == true } }
        type("Perché così è già più")
        until("il testo") { model.query == "Perché così è già più" }
        key("Backspace"); key("Backspace")
        until("cancellato") { model.query == "Perché così è già p" }
        send(event("compose", "text" to JsonText("e")), event("compose", "text" to JsonText("erò")), event("text", "text" to JsonText("erò")))
        until("una parola a pezzi") { model.query == "Perché così è già però" }
        key("a", ctrl = true); type("€uro 日本 😀")
        until("tutto sostituito") { model.query == "€uro 日本 😀" }
        key("Home", shift = true); key("Backspace")
        until("selezionato e cancellato") { model.query.isEmpty() }
        // tutto in una richiesta sola, come quando la rete rallenta
        send(event("text", "text" to JsonText("abcd")), event("key", "key" to JsonText("Backspace")), event("key", "key" to JsonText("ArrowLeft")), event("key", "key" to JsonText("ArrowLeft")), event("text", "text" to JsonText("è")))
        until("una raffica") { model.query == "aèbc" }
        assertFalse("la tastiera del telefono non si apre", "mInputShown=true" in shell("dumpsys input_method"))
    }

    @Test fun windowsSheetsAndBack() {
        documents += app.library.createFile(Samples.photo(File(app.cacheDir, "Foto di prova.png")), "Foto di prova.png", null)
        ask { app.changed() }
        open()
        press(text(R.string.common_new_folder))
        until("la finestra") { windows().size == 2 && screens.shown!!.input.editing }
        type("Ricette più buone")
        until("scritto nella finestra") { "Ricette più buone" in said() }
        // con la tastiera di chi guarda la finestra sale, e non ci resta sotto
        val low = ask { where("Ricette più buone")!!.y }
        send(event("keyboard", "h" to JsonNumber(900L)))
        until("la finestra sale") { where("Ricette più buone")!!.y < low - 100 }
        send(event("keyboard", "h" to JsonNumber(0L)))
        back()
        until("finestra chiusa") { windows().size == 1 }
        press(text(R.string.common_more))
        until("il menu") { windows().size == 2 }
        back()
        until("menu chiuso") { windows().size == 1 }
        val name = "Foto di prova"
        val more = text(R.string.common_more)
        until("il documento") { said().any { name in it && more in it } }
        press(ask { said().first { name in it && more in it } })
        until("il foglio") { windows().size == 2 }
        // giù dalla maniglia
        val handle = ask { nodes().filter { (n, _) -> n.boundsInWindow.run { height in 1f..200f } }.minByOrNull { it.second.y } }
        assertNotNull(handle)
        back()
        until("foglio chiuso") { windows().size == 1 }
        press(ask { said().first { name in it && more !in it } })
        Thread.sleep(1200)
        // due dita
        val (a, b) = Offset(440f, 1100f) to Offset(640f, 1100f)
        touch("down", a)
        touch("more", listOf(a, b), 1)
        for (d in 1..15) { Thread.sleep(14); touch("move", listOf(a - Offset(d * 20f, 0f), b + Offset(d * 20f, 0f))) }
        touch("less", listOf(a, b), 1)
        touch("up", a)
        back()
        until("di nuovo l'elenco") { where(text(R.string.library_search)) != null }
        news.clear()
        back()
        until("uscita alla pagina") { news.any { it["left"] != null } }
    }

    /** La lingua scelta per la sola app vale anche qui, e dopo una rotazione. */
    @Test fun itSpeaksTheLanguageOfTheApp() {
        assumeTrue(Build.VERSION.SDK_INT >= 33)
        shell("cmd locale set-app-locales ${app.packageName} --user 0 --locales it")
        try {
            Thread.sleep(1500)
            open()
            until("in italiano") { "Strumenti" in said() && "Tools" !in said() }
            start(2200, 1080)
            until("girato") { windows().first().width == 2200 }
            Thread.sleep(500)
            assertTrue(ask { "Strumenti" in said() && "Tools" !in said() })
        } finally {
            shell("cmd locale set-app-locales ${app.packageName} --user 0 --locales \"\"")
            Thread.sleep(500)
        }
    }

    @Test fun turningKeepsThePlace() {
        open()
        press(text(Section.TOOLS.label))
        Thread.sleep(700)
        val before = ask { said() }
        for ((w, h) in listOf(2200 to 1080, 1080 to 2200, 1600 to 1000)) {
            start(w, h)
            // prima di Android 12 la finestra si rifà, e per un attimo non c'è
            until("girato $w×$h") { windows().firstOrNull()?.run { width == w && height == h } == true }
            until("le stesse voci") { said().count { it in before } >= 3 }
        }
    }

    /** Tenere premuto in una nota sceglie la parola, e «Copia» la porta a chi guarda. */
    @Test fun longPressSelectsInANote() {
        val id = note("Nota lunga")
        ask { app.changed() }
        open()
        ask { model.openEntry(id) }
        press(text(R.string.common_edit))
        val old = text(R.string.common_webview_old)
        until("l'editor", 30) { web() != null || old in said() }
        assumeTrue("qui il WebView è troppo vecchio per l'editor", ask { old !in said() })
        Thread.sleep(2500)
        val page = ask { web()!! }
        val at = ask { IntArray(2).also(page::getLocationOnScreen).let { Offset(it[0] + page.width * .3f, it[1] + page.height * .4f) } }
        tap(at)
        until("si scrive") { screens.shown!!.input.editing }
        type("casa ".repeat(80))
        Thread.sleep(800)
        val word = ask { js(page, "(()=>{const w=document.createTreeWalker(document.body,4);let n;while((n=w.nextNode())&&!n.data.includes('casa casa casa casa casa casa'));const r=document.createRange();r.setStart(n,20);r.setEnd(n,24);const b=r.getBoundingClientRect();return (b.left+b.width/2)+','+(b.top+b.height/2)})()") }
        val (x, y) = word.await().trim('"').split(',').map { it.toFloat() * ask { page.resources.displayMetrics.density } }
        tap(ask { IntArray(2).also(page::getLocationOnScreen).let { Offset(it[0] + x, it[1] + y) } }, 900)
        runCatching { until("una parola scelta") { screens.shown!!.window.selecting } }.onFailure {
            throw AssertionError("WebView ${WebView.getCurrentWebViewPackage()?.versionName}, scelto ${ask { js(page, "String(getSelection())+'|'+document.hasFocus()") }.await()}, a $x,$y", it)
        }
        Thread.sleep(600)
        assertEquals("\"casa\"", ask { js(page, "String(getSelection())") }.await())
        key("c", ctrl = true)
        until("la copia") { news.any { (it["copied"] as? JsonText)?.value?.trim() == "casa" } }
    }

    private class Answer { @Volatile var text: String? = null; fun await(): String { val end = System.currentTimeMillis() + 5000; while (text == null && System.currentTimeMillis() < end) Thread.sleep(20); return text!! } }
    private fun js(page: WebView, code: String) = Answer().also { a -> page.evaluateJavascript(code) { a.text = it } }
    private fun web() = windows().flatMap(::views).filterIsInstance<WebView>().firstOrNull { it.isShown }

    // ---------------------------------------------------------------- uno alla volta, e chi se ne va

    @Test fun oneScreenAtATime() {
        open()
        assertEquals("Tablet di prova", (start(who = other)["busy"] as JsonText).value)
        assertTrue(ask { screens.shown!!.guest === guest })
        assertNull(start(who = other, take = true)["busy"])
        assertTrue(ask { screens.shown!!.guest === other })
        until("il primo lo sa") { news.any { (it["end"] as? JsonText)?.value == "taken" } }
        assertTrue("dal primo non arriva più niente", runCatching { type("x") }.exceptionOrNull() is HttpProblem)
        ask { screens.end() }
        assertFalse(ScreenBar.on)
    }

    @Test fun itClosesWhenTheViewerIsGone() {
        // scollegato dal telefono
        open()
        ask { guest.inside = false }
        until("spento") { screens.shown == null }
        assertFalse(ScreenBar.on)
        // sparito senza dire niente: la rete è caduta, o il telefono si è spento
        guest.inside = true
        ask { screens.silence = 3_000 }
        start()
        watch(answers = false)
        until("spento per silenzio", 20) { screens.shown == null }
        assertFalse(ScreenBar.on)
        // chi guarda e risponde resta, anche quando non si muove niente: gli si chiede ogni cinque secondi
        ask { screens.silence = 12_000 }
        start()
        watch()
        Thread.sleep(25_000)
        assertNotNull("chi risponde resta", ask { screens.shown })
    }

    @Test fun reopeningFindsThePlace() {
        open()
        press(text(Section.TOOLS.label))
        Thread.sleep(700)
        val before = ask { said() }
        screens.stop(guest)
        until("chiuso") { screens.shown == null }
        start()
        watch()
        until("dov'era") { said().count { it in before } >= minOf(6, before.size) }
        // spegnendo «Dal computer» non resta niente
        ask { screens.clear() }
        start()
        until("da capo") { said().size > 3 && said().count { it in before } < before.size }
    }

    @Test fun twentyOpeningsLeaveNothing() {
        fun used(): Long { repeat(3) { Runtime.getRuntime().gc(); System.runFinalization(); Thread.sleep(300) }; return Debug.getNativeHeapAllocatedSize() + Runtime.getRuntime().run { totalMemory() - freeMemory() } }
        val closed = ArrayList<WeakReference<Any>>()
        fun once(n: Int) {
            start()
            watch()
            until("la schermata") { said().size > 3 }
            ask { closed += WeakReference(screens.shown!!) }
            if (n % 3 == 0) start(1600, 900)
            screens.stop(guest)
        }
        repeat(5, ::once)
        Thread.sleep(1500)
        val before = used()
        val threads = Thread.activeCount()
        repeat(20, ::once)
        Thread.sleep(1500)
        val more = (used() - before) / 1_000_000
        Log.i(TAG, "memoria dopo 20 aperture: $more MB in più su ${before / 1_000_000}; fili $threads, poi ${Thread.activeCount()}; schermi ancora in memoria ${closed.count { it.get() != null }}")
        assertTrue("schermi chiusi ancora in memoria", closed.count { it.get() != null } <= 2)
        assertTrue("$more MB in più", more < 25)
        assertEquals(0, ask { android.view.inspector.WindowInspector.getGlobalWindowViews().count { it.display?.displayId != 0 } })
    }

    /** Un pezzo che non nasce (qui, uno stato salvato che non si legge) non lascia niente di acceso, e dopo si riapre. */
    @Test fun aHalfMadeScreenLeavesNothing() {
        fun displays() = app.getSystemService(DisplayManager::class.java).displays.count { it.name == "CasaDoc" }
        open()
        assertEquals(1, displays())
        screens.stop(guest)
        until("spento") { displays() == 0 }
        val threads = Thread.getAllStackTraces().keys.size
        repeat(5) {
            val left = screens.javaClass.getDeclaredField("left").also { f -> f.isAccessible = true }
            start()
            screens.stop(guest)
            ask { spoil((left.get(screens) as Pair<*, *>).second as Bundle) }
            assertEquals(503, (runCatching { start() }.exceptionOrNull() as HttpProblem).status)
            assertFalse(ScreenBar.on)
            assertNull(ScreenBar.display)
        }
        Thread.sleep(1000)
        assertEquals("schermi rimasti accesi", 0, displays())
        val now = Thread.getAllStackTraces().keys.size
        assertTrue("fili $threads, poi $now", now < threads + 5)
        open()
    }

    private fun spoil(b: Bundle) {
        for (k in b.keySet()) @Suppress("DEPRECATION") (b.get(k) as? Bundle)?.let(::spoil)
        b.putInt("collage", 1)
    }

    // ---------------------------------------------------------------- le porte

    private val refusal get() = text(R.string.screen_only_phone)

    @Test fun anotherActivityNeverOpens() {
        open()
        fun count() = shell("dumpsys activity activities").lines().count { "ActivityRecord{" in it }
        val before = count()
        var answers = 0
        for ((name, go) in listOf<Pair<String, () -> Unit>>(
            "scelta di un file" to { screens.shown!!.owner.activityResultRegistry.register("file", ActivityResultContracts.GetContent()) { assertNull(it); answers++ }.launch("*/*") },
            "permesso" to { screens.shown!!.owner.activityResultRegistry.register("permesso", ActivityResultContracts.RequestPermission()) { assertFalse(it); answers++ }.launch(Manifest.permission.CAMERA) },
            "altra app" to { views(windows().first()).last { it is RootForTest }.context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.org")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
        )) {
            ask(go)
            until("$name rifiutata") { refusal in said() }
            Thread.sleep(600)
            assertEquals(name, before, count())
        }
        assertEquals(2, answers)
    }

    @Test fun cameraAndMicrophoneStayOff() {
        instrumentation.uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.CAMERA)
        instrumentation.uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.RECORD_AUDIO)
        fun opened() = shell("dumpsys media.camera").lines().count { " CONNECT device" in it && app.packageName in it }
        open()
        val before = opened()
        for ((name, go) in listOf<Pair<String, () -> Unit>>(
            "foto" to { model.camera.start(false, "Prova", NewPlace.Documents(null)) }, "video" to { model.camera.start(true, "Prova", NewPlace.Documents(null)) },
            "ripresa di un progetto" to { model.studio.camera = CameraTarget.Project(null) }, "leggere un codice" to { model.codes.show(Tool.READ_CODE) },
            "registrazione" to { model.create(NewFile.RECORDING, "Prova") },
        )) {
            ask(go)
            Thread.sleep(1500)
            assertTrue("$name resta aperta", ask { model.camera.request == null && model.studio.camera == null && model.codes.open == null && app.recordings.state.value == null })
        }
        assertEquals("fotocamera mai aperta", before, opened())
    }

    @Test fun theClipboardOfThePhoneIsNotRead() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val clipboard = app.getSystemService(ClipboardManager::class.java)
            scenario.onActivity { clipboard.setPrimaryClip(ClipData.newPlainText("prova", "segreto del telefono")) }
            note("Spesa")
            open()
            press(text(R.string.library_search))
            until("un campo aperto", 10) { screens.shown!!.input.editing }
            key("v", ctrl = true)
            type("spesa")
            until("il testo") { model.query == "spesa" }
            // il menu del campo non offre quello che c'è nel telefono
            until("scritto nel campo") { where("spesa") != null }
            tap(ask { where("spesa")!! }, 900)
            Thread.sleep(800)
            val paste = app.getString(android.R.string.paste)
            val offered = ask { windows().flatMap(::views).filterIsInstance<android.widget.TextView>().firstOrNull { it.isShown && it.text.toString() == paste }?.let { v -> IntArray(2).also(v::getLocationOnScreen).let { Offset(it[0] + v.width / 2f, it[1] + v.height / 2f) } } }
            if (offered != null) tap(offered)
            Thread.sleep(600)
            assertFalse(ask { "segreto" in model.query })
            key("a", ctrl = true); key("c", ctrl = true)
            until("la copia va a chi guarda") { news.any { (it["copied"] as? JsonText)?.value == "spesa" } }
            // e quello copiato qui si incolla qui
            Thread.sleep(500)
            var clip: CharSequence? = null
            scenario.onActivity { clip = clipboard.primaryClip?.getItemAt(0)?.text }
            assertEquals("quelli del telefono non si toccano", "segreto del telefono", clip?.toString())
        }
    }

    /** Il telefono è sbloccato, e una cartella col lucchetto sul telefono si vede: dal browser no. */
    @Test fun lockedFoldersStayLocked() {
        val folder = app.library.createFolder("Chiusa", null).also(folders::add)
        note("Dentro la chiusa", folder)
        note("Fuori")
        ask {
            app.lock.choose(LockScope.FOLDERS, setOf(folder))
            app.lock.unlock()
            app.changed()
        }
        // mettere un blocco spegne «Dal computer», e quindi anche questo
        Thread.sleep(1500)
        open()
        until("quello libero") { said().any { "Fuori" in it } }
        assertFalse(ask { said().any { "Dentro la chiusa" in it } })
        press(ask { said().first { it == "Chiusa" || it.startsWith("Chiusa") } })
        Thread.sleep(1500)
        assertFalse("si vede: ${ask { said() }}", ask { said().any { "Dentro la chiusa" in it } })
        until("dice perché") { text(R.string.screen_locked) in said() || refusal in said() }
        // tutta l'app
        ask {
            app.lock.choose(LockScope.APP, emptySet())
            app.lock.unlock()
        }
        until("si spegne") { screens.shown == null }
        Thread.sleep(1000)
        open(0)
        until("tutta chiusa") { text(R.string.screen_locked) in said() && said().none { "Fuori" in it } }
    }

    /** Cassaforte aperta sul telefono in uso: aprire lo schermo la chiude solo se lì si dice di sì; poi non si riapre da nessuna parte, e il telefono spiega perché. */
    @Test fun reservedPlacesStayShut() {
        shell("locksettings set-pin 1234")
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            fun pin(what: String, work: suspend (MainActivity) -> Boolean): Result<Boolean>? {
                var done: Result<Boolean>? = null
                scenario.onActivity { a -> app.scope.launch { done = runCatching { work(a) } } }
                for (i in 0 until 15) { Thread.sleep(2000); if (done != null) break; shell("input text 1234"); shell("input keyevent 66") }
                Log.i(TAG, "$what: $done")
                return done
            }
            assertTrue("creata", pin("creata") { app.vault.create(it, "Prova", VaultLevel.RECOMMENDED, null, null) }?.getOrThrow() == true)
            assertNotNull("aperta sul telefono", ask { app.vault.open })
            fun asked(who: Guest = guest) = (start(who = who)["private"] as? JsonText)?.value
            // chi guarda chiede quante volte vuole: decide il telefono
            repeat(3) { assertEquals("wait", asked()) }
            assertTrue(ask { screens.shown == null && !ScreenBar.on && screens.wish === guest })
            assertNotNull("resta aperta", ask { app.vault.open })
            pressOnPhone(text(R.string.web_deny))
            repeat(3) { assertEquals("no", asked()) }
            assertEquals("nemmeno a un altro", "no", asked(other))
            assertNotNull("resta aperta", ask { app.vault.open })
            // chiusa e riaperta, si può chiedere di nuovo
            ask { app.vault.close() }
            assertTrue("riaperta", pin("riaperta") { app.vault.unlock(it, "Prova", null) }?.getOrThrow() == true)
            assertEquals("wait", asked())
            pressOnPhone(text(R.string.screen_wish_allow))
            assertNull("col sì si chiude", ask { app.vault.open })
            open()
            pin("riaprirla dal telefono intanto") { app.vault.unlock(it, "Prova", null) }
            assertNull("resta chiusa", ask { app.vault.open })
            for ((name, go) in listOf<Pair<String, () -> Unit>>("impostazioni" to { model.settingsOpen = true }, "copie" to { model.backups.open = true }, "dal computer" to { model.webOpen = true },
                "cassaforte" to { model.vault.enter() }, "creazione della cassaforte" to { model.vault.start() })) {
                val was = ask { said() }
                ask(go)
                Thread.sleep(900)
                val now = ask { said() } - was.toSet()
                assertFalse("$name resta aperta", ask { model.settingsOpen || model.backups.open || model.webOpen || model.vault.shown })
                assertEquals(name, emptyList<String>(), now.filter { it != refusal })
            }
            // sul telefono la porta spiega, e da lì si chiude là e si entra
            lateinit var flow: VaultFlow
            scenario.onActivity { flow = androidx.lifecycle.ViewModelProvider(it)[net.maxeo.casadoc.AppViewModel::class.java].vault }
            ask { flow.enter() }
            assertEquals(VaultFlow.Ask.WATCHED, ask { flow.ask })
            assertEquals("Tablet di prova", ask { flow.watcher })
            assertTrue(ask { ScreenBar.on })
            ask { flow.enterAlone() }
            assertNull(ask { screens.shown })
            assertFalse(ScreenBar.on)
            assertTrue(ask { flow.shown })
            assertEquals("chi è stato chiuso non torna prima che si sia entrati", "no", asked())
        } finally {
            ask { screens.end(); app.vault.close() }
            File(app.filesDir, "vault").deleteRecursively()
            ask { app.vault.reload() }
            runCatching { clearPhoneKeys() }
            shell("locksettings clear --old 1234")
            scenario.close()
        }
    }

    /** Un pulsante sullo schermo vero. */
    private fun pressOnPhone(label: String) {
        val end = System.currentTimeMillis() + 15_000
        fun find(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? = n?.let { x -> if (x.text?.toString() == label) x else (0 until x.childCount).firstNotNullOfOrNull { find(x.getChild(it)) } }
        while (true) {
            var at = find(instrumentation.uiAutomation.rootInActiveWindow)
            while (at != null && !at.isClickable) at = at.parent
            if (at?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) break
            if (System.currentTimeMillis() > end) throw AssertionError("sul telefono non c'è «$label»")
            Thread.sleep(200)
        }
        Thread.sleep(500)
    }

    private companion object { const val TAG = "ScreenTest" }
}
