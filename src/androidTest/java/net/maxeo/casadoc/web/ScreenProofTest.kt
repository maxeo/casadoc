package net.maxeo.casadoc.web

import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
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
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.R
import net.maxeo.casadoc.Section
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.smoke.Samples
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.ui.files.FilePickerActivity
import net.maxeo.casadoc.ui.files.PickRequest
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
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** PROVA 1B, uguale su ogni versione di Android: che cosa funziona di uno schermo virtuale nostro. Quello che si scopre va nel registro con [TAG]. Solo sull'emulatore. */
@RunWith(AndroidJUnit4::class)
class ScreenProofTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as CasadocApp
    private val guest = Guest(1, "Prova", "10.0.2.2", "t", "s", 0)
    private val screens get() = app.web.screens!!
    private val made = ArrayList<String>()
    private val frames = AtomicInteger()

    private fun tell(what: String) { Log.i(TAG, "[${Build.VERSION.RELEASE}] $what") }
    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { String(it.readBytes()) }
    private fun <T> ask(block: () -> T): T {
        var out: Result<T>? = null
        instrumentation.runOnMainSync { out = runCatching(block) }
        return out!!.getOrThrow()
    }
    private fun until(what: String, seconds: Int = 20, done: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (!ask { done() }) {
            if (System.currentTimeMillis() > end) {
                shot("caduta")
                throw AssertionError("non arriva: $what. Si vede: ${ask { said() }}")
            }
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
        guest.inside = false
        ask { screens.end() }
        made.forEach { app.library.delete(it); app.library.deleteTrashed(it) }
    }

    // ---------------------------------------------------------------- comandi, come dal browser

    private fun start(width: Int = 1080, height: Int = 2200) {
        screens.start(guest, width, height, 420)
        thread(isDaemon = true) {
            // chi guarda: legge tutto e dice di averlo visto
            runCatching { screens.frames(guest, object : OutputStream() {
                override fun write(b: Int) {}
                override fun write(b: ByteArray) { frames.incrementAndGet(); thread { runCatching { screens.input(guest, JsonObject("seen" to JsonNumber(1L shl 40))) } } }
            }) }.onFailure { Log.i(TAG, "immagini finite: $it") }
        }
    }

    private fun send(vararg events: JsonObject) = screens.input(guest, JsonObject("events" to JsonArray(events.toList())))
    private fun event(kind: String, vararg more: Pair<String, JsonValue>) = JsonObject("t" to JsonText(kind), *more)
    private fun type(text: String) = send(event("text", "text" to JsonText(text)))
    private fun key(name: String, ctrl: Boolean = false, shift: Boolean = false) = send(event("key", "key" to JsonText(name), "ctrl" to JsonBool(ctrl), "shift" to JsonBool(shift)))
    private fun touch(kind: String, p: Offset, i: Int = 0) = send(event("touch", "k" to JsonText(kind), "i" to JsonNumber(i.toLong()), "at" to JsonNumber(System.currentTimeMillis() % 1_000_000_000),
        "p" to JsonArray(listOf(JsonArray(listOf(JsonNumber(0L), JsonNumber("${p.x}"), JsonNumber("${p.y}")))))))
    private fun tap(at: Offset) { touch("down", at); Thread.sleep(40); touch("up", at) }
    private fun drag(from: Offset, to: Offset) {
        touch("down", from)
        for (i in 1..12) { Thread.sleep(12); touch("move", from + (to - from) * (i / 12f)) }
        touch("up", to)
    }

    // ---------------------------------------------------------------- quello che si vede là

    private fun roots(v: View): List<RootForTest> = listOfNotNull(v as? RootForTest) + if (v is ViewGroup) (0 until v.childCount).flatMap { roots(v.getChildAt(it)) } else emptyList()
    private fun nodes(): List<Pair<SemanticsNode, Offset>> = screens.shown!!.input.windows().flatMap { w ->
        val at = IntArray(2).also(w::getLocationOnScreen)
        roots(w).flatMap { r -> r.semanticsOwner.getAllSemanticsNodes(false).map { n -> n to n.boundsInWindow.center + Offset(at[0].toFloat(), at[1].toFloat()) } }
    }
    private fun SemanticsNode.words() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + listOfNotNull(config.getOrNull(SemanticsProperties.EditableText)?.text)
    private fun said() = nodes().flatMap { it.first.words() }.filter { it.isNotBlank() }.distinct()
    private fun where(text: String): Offset? = nodes().lastOrNull { text in it.first.words() && it.first.boundsInWindow.run { width > 0 && height > 0 } }?.second
    private fun text(id: Int) = app.getString(id)
    private fun press(text: String) {
        until("«$text»") { where(text) != null }
        Thread.sleep(400)
        tap(ask { where(text)!! })
    }
    private fun shot(name: String) = runCatching {
        Thread.sleep(300)
        val f = File(app.getExternalFilesDir(null), "shots").apply { mkdirs() }
        File(f, "${Build.VERSION.SDK_INT}-$name.png").writeBytes(screens.exact(guest, null)!!)
    }
    private val model get() = screens.shown!!.model
    private fun moves(what: String, seconds: Int = 5): Int { val a = frames.get(); val n = ask { screens.shown!!.frames.count }; ask { screens.shown!!.window.mark.value = (System.nanoTime() and 0xfff).toInt() }; Thread.sleep(seconds * 200L); val out = (ask { screens.shown!!.frames.count } - n).toInt(); tell("$what: ${out} disegnati, ${frames.get() - a} mandati"); return out }

    // ---------------------------------------------------------------- le prove

    /** 1. Un'attività nostra su uno schermo nostro, senza permessi: con ogni tipo di schermo che un'app può fare. */
    @Test fun a1_activityOnOurDisplay() {
        val manager = app.getSystemService(DisplayManager::class.java)
        for ((name, flags) in mapOf("privato" to DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
            "pubblico" to (DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY),
            "pubblico per presentazioni" to (DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION))) {
            val reader = ImageReader.newInstance(720, 1280, PixelFormat.RGBA_8888, 2)
            val display = runCatching { manager.createVirtualDisplay("prova", 720, 1280, 320, reader.surface, flags) }.onFailure { tell("schermo $name: non si crea, $it") }.getOrNull() ?: continue
            val id = display.display.displayId
            val intent = PickRequest(PickKind.FILES, true).into(Intent(app, FilePickerActivity::class.java)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            val allowed = app.getSystemService(ActivityManager::class.java).isActivityStartAllowedOnDisplay(app, id, intent)
            val result = runCatching { ask { app.startActivity(intent, ActivityOptions.makeBasic().setLaunchDisplayId(id).toBundle()) } }
            Thread.sleep(1500)
            val where = shell("dumpsys activity activities").lines().filter { "FilePickerActivity" in it || Regex("Display #\\d+").containsMatchIn(it) }.map { it.trim().take(130) }.distinct().take(8)
            tell("attività su schermo $name: consentita=$allowed, avvio=${result.exceptionOrNull()?.let { "${it.javaClass.simpleName}: ${it.message?.take(120)}" } ?: "nessun errore"}, dove=$where")
            shell("am force-stop com.android.settings")
            display.release()
            reader.close()
        }
        shell("input keyevent KEYCODE_BACK")
    }

    /** 1 e 4. L'app intera su una Presentation, col telefono su un'altra app: si disegna, si tocca, non ruba il fuoco. */
    @Test fun a2_theAppWhileThePhoneIsElsewhere() {
        app.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        Thread.sleep(2500)
        fun focus() = shell("dumpsys window").lines().filter { "mCurrentFocus" in it || "mFocusedApp" in it || "mTopFocusedDisplayId" in it }.map { it.trim().take(110) }.distinct()
        tell("fuoco prima: ${focus()}")
        start()
        until("la schermata") { where(text(Section.DOCUMENTS.label)) != null || said().size > 3 }
        tell("si vede: ${ask { said() }.take(12)}")
        tell("fuoco dopo: ${focus()}")
        shot("app")
        assertTrue("immagini", frames.get() > 0)
        val tools = text(Section.TOOLS.label)
        press(tools)
        Thread.sleep(800)
        shot("strumenti")
        val before = ask { nodes().map { it.second } }
        drag(Offset(540f, 1500f), Offset(540f, 600f))
        Thread.sleep(700)
        assertTrue("lo scorrimento", ask { nodes().map { it.second } } != before)
        send(event("wheel", "x" to JsonNumber(540L), "y" to JsonNumber(1000L), "dx" to JsonNumber(0L), "dy" to JsonNumber(3L)))
        tell("fuoco dopo i tocchi: ${focus()}")
        tell("finestre: ${ask { screens.shown!!.input.windows().size }}")
        val out = shell("dumpsys activity processes ${app.packageName}").lines().firstOrNull { "state: cur=" in it || "curProcState" in it || "mCurProcState" in it }
        tell("stato del processo: ${out?.trim()}")
    }

    /** 3. Scrivere: accenti, cancellare, selezionare, incollare; e dove si apre la tastiera. */
    @Test fun a3_typing() {
        made += app.library.create("Spesa")
        start()
        press(text(R.string.library_search))
        until("un campo aperto", 10) { screens.shown!!.input.editing }
        type("Perché così è già più")
        until("il testo") { model.query == "Perché così è già più" }
        shot("testo")
        key("Backspace"); key("Backspace")
        until("cancellato") { model.query == "Perché così è già p" }
        send(event("compose", "text" to JsonText("e")), event("compose", "text" to JsonText("er")), event("compose", "text" to JsonText("erò")))
        until("una parola a pezzi") { model.query == "Perché così è già però" }
        type("erò")
        until("la parola finita") { model.query == "Perché così è già però" }
        repeat(3) { key("ArrowLeft") }; type("X")
        until("scritto in mezzo") { model.query == "Perché così è già pXerò" }
        key("a", ctrl = true); type("Incollato: €uro 日本 😀")
        until("tutto sostituito") { model.query == "Incollato: €uro 日本 😀" }
        key("Home", shift = true); key("Backspace")
        until("selezionato e cancellato") { model.query.isEmpty() }
        // tutto in una richiesta sola, come quando la rete rallenta
        send(event("text", "text" to JsonText("abcd")), event("key", "key" to JsonText("Backspace")), event("key", "key" to JsonText("ArrowLeft")), event("key", "key" to JsonText("ArrowLeft")), event("text", "text" to JsonText("è")))
        until("una raffica") { model.query == "aèbc" }
        val ime = shell("dumpsys input_method").lines().filter { "mInputShown" in it || "mServedView=" in it || "mCurTokenDisplayId" in it }.map { it.trim().take(120) }.distinct()
        tell("tastiera: $ime")
        assertTrue("la tastiera del telefono non si apre", ime.none { "mInputShown=true" in it })
    }

    /** 4. Finestre, fogli, menu; una Dialog di Android come sarebbe senza l'accorgimento. */
    @Test fun a4_windows() {
        made += app.library.create("Spesa")
        ask { app.changed() }
        start()
        until("la schermata") { said().size > 3 }
        val bare = ask { runCatching { android.app.Dialog(screens.shown!!.window.context).apply { setContentView(View(context)); show(); dismiss() } } }
        tell("Dialog di Android dentro la Presentation: ${bare.exceptionOrNull()?.let { "${it.javaClass.simpleName}: ${it.message?.take(140)}" } ?: "si apre"}")
        ask { screens.shown!!.input.windows() }.let { assertEquals("non resta aperta", 1, it.size) }
        for ((name, id) in listOf("finestra" to R.string.common_new_folder, "menu" to R.string.common_more)) {
            press(text(id))
            until("$name sopra") { screens.shown!!.input.windows().size == 2 }
            Thread.sleep(500)
            shot(name)
            tell("$name: ${ask { said() }.takeLast(6)}")
            if (name == "finestra") {
                until("il campo della finestra") { screens.shown!!.input.editing }
                type("Ricette più buone")
                until("scritto nella finestra") { "Ricette più buone" in said() }
            }
            send(event("back"))
            until("$name chiusa con indietro") { screens.shown!!.input.windows().size == 1 }
        }
    }

    /** 4. Un foglio dal basso (ModalBottomSheet) e le due dita in un visore. */
    @Test fun b1_sheetAndPinch() {
        val f = Samples.photo(File(app.cacheDir, "Foto di prova.png"))
        made += app.library.createFile(f, "Foto di prova.png", null)
        ask { app.changed() }
        start()
        val name = "Foto di prova"
        until("il documento") { said().any { name in it } }
        press(ask { said().first { name in it && "More" in it } })
        until("il foglio") { screens.shown!!.input.windows().size == 2 }
        Thread.sleep(500)
        shot("foglio")
        tell("foglio: ${ask { said() }.takeLast(10)}")
        send(event("back"))
        until("foglio chiuso") { screens.shown!!.input.windows().size == 1 }
        press(ask { said().first { name in it && "More" !in it } })
        Thread.sleep(1500)
        shot("foto-1")
        fun two(k: String, d: Float, i: Int = 0) = send(event("touch", "k" to JsonText(k), "i" to JsonNumber(i.toLong()), "at" to JsonNumber(System.currentTimeMillis() % 1_000_000_000),
            "p" to JsonArray(listOf(-d, d).mapIndexed { n, x -> JsonArray(listOf(JsonNumber(n.toLong()), JsonNumber("${540f + x}"), JsonNumber("1100"))) })))
        touch("down", Offset(440f, 1100f))
        two("more", 100f, 1)
        for (d in 1..15) { Thread.sleep(14); two("move", 100f + d * 20) }
        two("less", 400f, 1)
        touch("up", Offset(140f, 1100f))
        Thread.sleep(600)
        shot("foto-2")
    }

    /** 4. Rotazione: lo stesso schermo con un'altra misura, senza perdere dove si era. */
    @Test fun a5_turning() {
        start()
        press(text(Section.TOOLS.label))
        Thread.sleep(500)
        val before = ask { said() }
        screens.start(guest, 2200, 1080, 420)
        Thread.sleep(1500)
        shot("di-lato")
        val v = ask { screens.shown!!.window.window!!.decorView.run { width to height } }
        tell("girato: la finestra è $v, le stesse voci ${ask { said() }.count { it in before }} su ${before.size}")
        assertEquals(2200 to 1080, v)
        moves("dopo la rotazione")
    }

    /** 4. Schermo del telefono spento e poi bloccato con un PIN. */
    @Test fun a6_screenOffAndLocked() {
        start()
        until("la schermata") { said().size > 3 }
        val on = moves("schermo acceso")
        shell("input keyevent KEYCODE_SLEEP")
        Thread.sleep(3000)
        val off = moves("schermo spento")
        val woke = runCatching { press(text(Section.TOOLS.label)); Thread.sleep(700); shot("spento") }
        tell("a schermo spento un tocco: ${woke.exceptionOrNull()?.message?.take(100) ?: "va"}")
        shell("locksettings set-pin 1234")
        try {
            shell("input keyevent KEYCODE_WAKEUP")
            Thread.sleep(1500)
            shell("input keyevent KEYCODE_SLEEP")
            Thread.sleep(2500)
            val locked = moves("spento e bloccato col PIN")
            shell("input keyevent KEYCODE_WAKEUP")
            Thread.sleep(1500)
            val guard = moves("acceso sulla schermata di blocco")
            tell("riassunto: acceso $on, spento $off, bloccato $locked, schermata di blocco $guard")
        } finally {
            shell("locksettings clear --old 1234")
            shell("wm dismiss-keyguard")
        }
    }

    /** 4. Quello che vuole un'altra attività: scegliere un file, la fotocamera, condividere, un permesso. */
    @Test fun a7_otherActivities() {
        start()
        until("la schermata") { said().size > 3 }
        val before = shell("dumpsys activity activities").lines().count { app.packageName in it && "ActivityRecord" in it }
        ask {
            screens.shown!!.owner.activityResultRegistry.register("prova", androidx.activity.result.contract.ActivityResultContracts.GetContent()) { tell("scelta di un file: risposta $it") }.launch("*/*")
            screens.shown!!.owner.activityResultRegistry.register("permesso", androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { tell("permesso: risposta $it") }.launch(android.Manifest.permission.CAMERA)
            app.scope.launch { screens.shown!!.model.launch(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://example.org"))) }
        }
        Thread.sleep(1500)
        shot("solo-dal-telefono")
        assertTrue("nessuna attività nuova", shell("dumpsys activity activities").lines().count { app.packageName in it && "ActivityRecord" in it } <= before)
        tell("avvisi: ${ask { said() }.filter { "telefono" in it.lowercase() }}")
    }

    /** 4. Un video in Documenti. */
    @Test fun a8_video() {
        val f = File(app.cacheDir, "prova-video.mp4")
        assumeTrue(runCatching { Samples.video(f) }.onFailure { tell("niente video di prova: $it") }.isSuccess)
        made += app.library.createFile(f, "Video di prova.mp4", null)
        ask { app.changed() }
        start()
        until("il documento") { said().any { "Video di prova" in it } }
        press(ask { said().first { "Video di prova" in it && "More" !in it } })
        Thread.sleep(800)
        tell("video: ${ask { said() }.take(12)}, finestre ${ask { screens.shown!!.input.windows().size }}")
        val a = ask { screens.shown!!.frames.count }
        Thread.sleep(1500)
        tell("video: ${(ask { screens.shown!!.frames.count } - a) / 1.5} immagini al secondo")
        shot("video")
    }

    /** 4. Aprire, girare e chiudere mentre si legge l'immagine: chiudere libera la memoria che l'altro thread sta copiando, e l'app moriva. */
    @Test fun b2_closingWhileReading() {
        repeat(60) { n ->
            start()
            // sempre qualcosa da leggere
            for (i in 0 until 6 + n % 7) { ask { screens.shown!!.window.mark.value = n * 16 + i }; Thread.sleep(9) }
            if (n % 3 == 0) screens.start(guest, 1600, 900, 320)
            for (i in 0 until 3) { ask { screens.shown!!.window.mark.value = 4000 + n * 16 + i }; Thread.sleep(7L + n % 5) }
            screens.stop(guest)
        }
        tell("aperto e chiuso 60 volte, ${frames.get()} immagini")
    }

    /** 5. La fotocamera, col permesso già dato: Android la toglie a chi non si vede, ma dopo averla aperta, e un fotogramma passerebbe. */
    @Test fun b3_camera() {
        instrumentation.uiAutomation.grantRuntimePermission(app.packageName, android.Manifest.permission.CAMERA)
        fun opened() = shell("dumpsys media.camera").lines().count { " CONNECT device" in it && app.packageName in it }
        start()
        until("la schermata") { said().size > 3 }
        val before = opened()
        for ((name, open) in listOf<Pair<String, () -> Unit>>("foto" to { model.camera.start(false, "Prova", net.maxeo.casadoc.edit.NewPlace.Documents(null)) }, "video" to { model.camera.start(true, "Prova", net.maxeo.casadoc.edit.NewPlace.Documents(null)) },
            "ripresa di un progetto" to { model.studio.camera = net.maxeo.casadoc.CameraTarget.Project(null) }, "leggere un codice" to { model.codes.show(net.maxeo.casadoc.Tool.READ_CODE) })) {
            ask(open)
            Thread.sleep(1500)
            assertTrue("$name: resta aperta", ask { model.camera.request == null && model.studio.camera == null && model.codes.open == null })
            tell("$name: ${ask { said() }.filter { "solo dal telefono" in it.lowercase() }}, fotocamera aperta ${opened() - before} volte")
        }
        shot("fotocamera")
        assertEquals("mai aperta", before, opened())
    }

    /** 5. Cassaforte aperta sul telefono, e tutte le porte provate da qui: niente. */
    @Test fun a9_reserved() {
        shell("locksettings set-pin 1234")
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            var done: Result<Boolean>? = null
            scenario.onActivity { a -> app.scope.launch { done = runCatching { app.vault.create(a, "Prova", VaultLevel.RECOMMENDED, null, null) } } }
            for (i in 0 until 15) { Thread.sleep(2000); if (done != null) break; shell("input text 1234"); shell("input keyevent 66") }
            assertTrue("creata", done?.getOrThrow() == true)
            assertNotNull("aperta sul telefono", ask { app.vault.open })
            start()
            assertNull("aprendo lo schermo si chiude", ask { app.vault.open })
            until("la schermata") { said().size > 3 }
            // riaprirla dal telefono, mentre lo schermo è acceso, non si può
            var again: Result<Boolean>? = null
            scenario.onActivity { a -> app.scope.launch { again = runCatching { app.vault.unlock(a, "Prova", null) } } }
            for (i in 0 until 6) { Thread.sleep(2000); if (again != null) break; shell("input text 1234"); shell("input keyevent 66") }
            tell("riaprirla dal telefono intanto: $again")
            assertNull("resta chiusa", ask { app.vault.open })
            val marks = emptyList<String>()
            for ((name, open) in listOf<Pair<String, () -> Unit>>("impostazioni" to { model.settingsOpen = true }, "copie" to { model.backups.open = true }, "dal computer" to { model.webOpen = true },
                "cassaforte" to { model.vault.enter() }, "creazione della cassaforte" to { model.vault.start() })) {
                val was = ask { said() }
                ask(open)
                Thread.sleep(700)
                val now = ask { said() } - was.toSet()
                tell("$name: di nuovo si vede $now")
                assertFalse("$name resta aperta", ask { model.settingsOpen || model.backups.open || model.webOpen || model.vault.shown })
                assertTrue("$name: $now", now.all { "solo dal telefono" in it.lowercase() || it in marks })
            }
            shot("riservate")
            guest.inside = false
            ask { screens.end() }
            assertFalse(ScreenBar.on)
        } finally {
            ask { screens.end(); app.vault.close() }
            File(app.filesDir, "vault").deleteRecursively()
            ask { app.vault.reload() }
            runCatching { clearPhoneKeys() }
            shell("locksettings clear --old 1234")
            scenario.close()
        }
    }


    private companion object { const val TAG = "ScreenProof" }
}
