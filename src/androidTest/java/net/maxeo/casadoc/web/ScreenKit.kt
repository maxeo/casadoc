package net.maxeo.casadoc.web

import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.lock.LockScope
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** Chi guarda l'app da un browser, per le prove: apre lo schermo, legge quello che c'è e tocca. Solo sull'emulatore. */
abstract class ScreenKit {
    protected val instrumentation = InstrumentationRegistry.getInstrumentation()
    protected val app = instrumentation.targetContext.applicationContext as CasadocApp
    protected val guest = Guest(1, "Tablet di prova", "10.0.2.2", "t", "s", 0)
    protected val other = Guest(2, "Altro telefono", "10.0.2.3", "u", "r", 0)
    protected val screens get() = app.web.screens
    protected val documents = ArrayList<String>()
    protected val folders = ArrayList<String>()
    protected val frames = AtomicInteger()
    protected val news = CopyOnWriteArrayList<JsonObject>()

    protected fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { String(it.readBytes()) }
    protected fun <T> ask(block: () -> T): T {
        var out: Result<T>? = null
        instrumentation.runOnMainSync { out = runCatching(block) }
        return out!!.getOrThrow()
    }
    protected fun until(what: String, seconds: Int = 20, done: () -> Boolean) {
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

    protected fun start(width: Int = 1080, height: Int = 2200, who: Guest = guest, take: Boolean = false) = screens.start(who, width, height, 420, take)

    /** Chi guarda: legge tutto, e dice di averlo visto. */
    protected fun watch(who: Guest = guest, answers: Boolean = true) = thread(isDaemon = true) {
        runCatching { screens.frames(who, object : OutputStream() {
            override fun write(b: Int) = Unit
            override fun write(b: ByteArray) {
                val head = ByteBuffer.wrap(b).getInt(0)
                val f = Json.parse(String(b, 8, head)) as JsonObject
                if (f["n"] != null) frames.incrementAndGet() else if (f["beat"] == null) news += f
                if (answers) thread { runCatching { screens.input(who, JsonObject("seen" to (f["n"] as? JsonNumber ?: JsonNumber(0L)))) } }
            }
        }) }.onFailure { Log.i("ScreenTest", "immagini finite", it) }
    }

    protected fun open(ready: Int = 3) {
        start()
        watch()
        until("la schermata") { said().size > ready }
    }

    protected open fun send(vararg events: JsonObject) = screens.input(guest, JsonObject("events" to JsonArray(events.toList())))
    protected fun event(kind: String, vararg more: Pair<String, JsonValue>) = JsonObject("t" to JsonText(kind), *more)
    protected fun type(text: String) = send(event("text", "text" to JsonText(text)))
    protected fun key(name: String, ctrl: Boolean = false, shift: Boolean = false) = send(event("key", "key" to JsonText(name), "ctrl" to JsonBool(ctrl), "shift" to JsonBool(shift)))
    protected fun touch(kind: String, p: List<Offset>, i: Int = 0) = send(event("touch", "k" to JsonText(kind), "i" to JsonNumber(i.toLong()), "at" to JsonNumber(System.currentTimeMillis() % 1_000_000_000),
        "p" to JsonArray(p.mapIndexed { n, o -> JsonArray(listOf(JsonNumber(n.toLong()), JsonNumber("${o.x}"), JsonNumber("${o.y}"))) })))
    protected fun touch(kind: String, p: Offset) = touch(kind, listOf(p))
    protected fun tap(at: Offset, hold: Long = 40) { touch("down", at); Thread.sleep(hold); touch("up", at) }
    protected fun back() = send(event("back"))

    // ---------------------------------------------------------------- quello che si vede là

    protected fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    protected fun windows() = screens.shown!!.input.windows()
    protected fun nodes(): List<Pair<SemanticsNode, Offset>> = windows().flatMap { w ->
        val at = IntArray(2).also(w::getLocationOnScreen)
        views(w).filterIsInstance<RootForTest>().flatMap { r -> r.semanticsOwner.getAllSemanticsNodes(false).map { n -> n to n.boundsInWindow.center + Offset(at[0].toFloat(), at[1].toFloat()) } }
    }
    protected fun SemanticsNode.words() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + listOfNotNull(config.getOrNull(SemanticsProperties.EditableText)?.text)
    protected fun said() = nodes().flatMap { it.first.words() }.filter { it.isNotBlank() }.distinct()
    protected fun where(text: String): Offset? = nodes().lastOrNull { text in it.first.words() && it.first.boundsInWindow.run { width > 0 && height > 0 } }?.second
    protected fun text(id: Int, vararg args: Any) = app.getString(id, *args)
    protected fun press(text: String) {
        until("«$text»") { where(text) != null }
        Thread.sleep(400)
        tap(ask { where(text)!! })
    }
    protected val model get() = screens.shown!!.model
    protected fun note(title: String, folder: String? = null) = app.library.create(title, folder).also { documents += it }

    /** Un pulsante sullo schermo vero. */
    protected fun pressOnPhone(label: String) {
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
}
