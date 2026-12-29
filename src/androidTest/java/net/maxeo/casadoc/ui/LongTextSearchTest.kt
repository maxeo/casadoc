package net.maxeo.casadoc.ui

import android.app.Application
import android.os.SystemClock
import android.view.ViewGroup
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.cases.HardCases
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.HiddenContent
import net.maxeo.casadoc.content.content
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** In un testo molto lungo la parola dell'ultima riga si trova, e la pagina ci arriva. */
@RunWith(AndroidJUnit4::class)
class LongTextSearchTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as Application
    private val folder = File(app.cacheDir, "long-text-test").also { it.mkdirs() }

    @After fun clean() {
        folder.deleteRecursively()
    }

    @Test fun lastLineOfABigFile() = search(HardCases.large.single { it.name == "text-long.txt" }.file(folder).content())

    // come dalla cassaforte; più corto, perché questo contenuto finto per saltare avanti rilegge tutto
    @Test fun lastLineWithoutAFile() {
        val text = buildString {
            var i = 0
            while (length < 8 shl 20) append("riga ${i++} di un testo qualunque, lunga quanto serve a fare molte parti\n")
            append("ultima riga con zafferano\n")
        }
        val file = File(folder, "hidden.txt").apply { writeText(text) }
        search(HiddenContent(file))
    }

    /** Scorrendo le parti lontane si svuotano; la ricerca le ridisegna, e il PDF le ha tutte. */
    @Test fun farPartsEmptyAndComeBack() {
        val text = buildString {
            append("prima riga con zafferano\n")
            var i = 0
            while (length < 3 shl 19) append("riga ${i++} di un testo qualunque, lunga quanto serve a fare molte parti\n")
        }
        val file = File(folder, "scroll.txt").apply { writeText(text) }
        open(file.content()) { page ->
            val parts = page.opened!!.parts.size
            val drawn = { page.ask("document.querySelectorAll('#root > section > pre:first-of-type').length").toInt() }
            // in fondo una parte per volta, come chi scorre
            for (part in 0 until parts) {
                page.ask("window.viewer.part($part)")
                SystemClock.sleep(700)
            }
            SystemClock.sleep(1500)
            val left = drawn()
            assertTrue("$left parti disegnate su $parts", left in 1..3)
            main { page.find("zafferano") }
            waitFor("il risultato") { page.hits != null && !page.more }
            assertEquals(0 to 1, main { page.hits })
            SystemClock.sleep(1000)
            assertEquals("\"zafferano\"", page.ask("String([...CSS.highlights.get('find-now')][0])"))

            val pdf = File(folder, "a.pdf")
            val done = CompletableFuture<Boolean>()
            main { page.pdf("a", pdf) { done.complete(it) } }
            assertTrue(done.get(120, TimeUnit.SECONDS))
            assertEquals(parts, drawn())
            assertTrue("${pdf.length()} byte", pdf.length() > 100_000)
        }
    }

    /** Sul telefono l'espressione regolare è un'altra che sul PC: gli accenti, uniti o staccati, vanno provati anche qui. */
    @Test fun accentsDoNotCount() {
        val text = buildString {
            append("perché sì\nperche\u0301 no, PERCHÉ\n")
            var i = 0
            while (length < 3 shl 18) append("riga ${i++} di un testo qualunque, lunga quanto serve a fare molte parti\n")
            append("città e citta\u0300\n")
        }
        val file = File(folder, "accents.txt").apply { writeText(text) }
        open(file.content()) { page ->
            fun find(query: String, count: Int) {
                main { page.find(query) }
                waitFor("«$query»") { page.hits != null && !page.more }
                assertEquals(query, count, main { page.hits?.second })
            }
            // quanti caratteri copre il segno: l'accento staccato ci sta dentro
            val marked = { SystemClock.sleep(1000); page.ask("[...CSS.highlights.get('find-now')][0].toString().length") }
            find("citta", 2)
            find("perché", 3)
            find("perche", 3)
            assertEquals("6", marked())
            main { page.step(1) }
            assertEquals("7", marked())
        }
    }

    private fun <T> main(block: () -> T): T {
        var result: T? = null
        instrumentation.runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun waitFor(what: String, done: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 120_000
        while (!main(done)) {
            check(SystemClock.elapsedRealtime() < end) { "non arriva: $what" }
            SystemClock.sleep(200)
        }
    }

    private fun ViewerPage.ask(script: String): String {
        val answer = CompletableFuture<String>()
        main { view.evaluateJavascript(script) { answer.complete(it) } }
        return answer.get(30, TimeUnit.SECONDS)
    }

    private fun open(content: Content, use: (ViewerPage) -> Unit) = ActivityScenario.launch(MainActivity::class.java).use { scenario ->
        lateinit var page: ViewerPage
        scenario.onActivity { activity ->
            page = ViewerPage(activity, content, "text/plain", AppViewModel(app, SavedStateHandle()), "")
            activity.addContentView(page.view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        try {
            waitFor("l'apertura") { page.opened != null }
            use(page)
        } finally {
            main { page.close() }
        }
    }

    private fun search(content: Content) = open(content) { page ->
        main { page.find("zafferano") }
        waitFor("il risultato") { page.hits != null && !page.more }
        assertEquals(0 to 1, main { page.hits })
        // il segno c'è, ed è sullo schermo
        var shown = ""
        val end = SystemClock.elapsedRealtime() + 20_000
        while (shown != "\"zafferano\"" && SystemClock.elapsedRealtime() < end) {
            SystemClock.sleep(300)
            shown = page.ask("(() => { const [r] = CSS.highlights.get('find-now') ?? []; const b = r?.getBoundingClientRect(); return b && b.top >= 0 && b.bottom <= innerHeight ? r.toString() : 'fuori' })()")
        }
        assertEquals("\"zafferano\"", shown)
    }
}
