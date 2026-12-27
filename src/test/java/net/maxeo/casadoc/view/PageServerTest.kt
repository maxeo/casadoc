package net.maxeo.casadoc.view

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class PageServerTest {
    private open class Sheets(locate: Boolean) : SheetSource() {
        @Volatile var closed = false
        override val info = PageInfo(Layout.SHEET, "excel", listOf("Uno"), locate = locate)
        override fun select(index: Int) = Box(0.0, 0.0, 100.0, 100.0)
        override fun window(view: Box, known: String): SheetPart? = null
        override fun find(query: String) = 0
        override fun goTo(hit: Int) = Box(0.0, 0.0, 0.0, 0.0)
        override fun close() {
            closed = true
        }
    }

    private fun PageServer.text(path: String, query: Map<String, String> = emptyMap()) = answer(path, query).bytes.decodeToString()

    @Test fun `una cella si trova dal nome`() {
        val server = PageServer({ object : Sheets(true) {
            override fun locate(reference: String) = if (reference == "B2") CellPlace("B2", Box(46.0, 22.0, 64.0, 20.5)) else null
        } }) { null }
        assertTrue("\"locate\":true" in server.text("open"))
        assertEquals("""{"left":46,"top":22,"width":64,"height":20.5,"cell":"B2"}""", server.text("locate", mapOf("reference" to "B2")))
        assertEquals("null", server.text("locate", mapOf("reference" to "ZZ9")))
    }

    @Test fun `un lettore che non sa cercare le celle non lo dichiara`() {
        val server = PageServer({ Sheets(false) }) { null }
        assertTrue("\"locate\":false" in server.text("open"))
        assertEquals("null", server.text("locate", mapOf("reference" to "A1")))
    }

    @Test fun `chiudere durante la lettura libera il file e ferma quello che è in coda`() {
        val source = Sheets(false)
        val (reading, go) = CountDownLatch(1) to CountDownLatch(1)
        val server = PageServer({
            reading.countDown()
            go.await(10, TimeUnit.SECONDS)
            source
        }) { null }
        val reader = thread { server.answer("open") }
        assertTrue(reading.await(10, TimeUnit.SECONDS))
        val closer = thread { server.close() }
        Thread.sleep(50)
        assertFalse(source.closed)
        go.countDown()
        reader.join(10_000)
        closer.join(10_000)
        assertTrue(source.closed)
        assertEquals(404, server.answer("open").status)
    }

    @Test fun `i testi dei moduli sono un modulo nella lingua dell'app`() {
        val answer = PageServer({ throw IllegalStateException() }) { null }.answer("texts.js")
        assertEquals("text/javascript", answer.type)
        val script = answer.bytes.decodeToString()
        val texts = Json.parse(script.removePrefix("export default ").trimEnd(';', '\n')) as JsonObject
        assertEquals("it-IT", texts["language"].text)
        assertEquals("Torna dove eri", texts["backLabel"].text)
        // ogni testo che i moduli chiedono c'è
        val asked = File("src/main/assets/viewer").listFiles()!!.filter { it.extension == "js" }.flatMap { f -> Regex("""\btexts\.(\w+)""").findAll(f.readText()).map { it.groupValues[1] }.filter { it != "js" } }
        assertEquals(texts.fields.keys, asked.toSet())
    }

    @Test fun `la memoria finita è un messaggio e non una caduta`() {
        assertTrue("troppo grande" in PageServer({ throw OutOfMemoryError() }) { null }.text("open"))
    }

    /** Anche quello che la pagina mette dentro di sé, aperto da solo non esegue e non chiama niente. */
    @Test fun `le parti e i dati non eseguono niente`() {
        val server = PageServer({ object : PageSource() {
            override val info = PageInfo(Layout.FLOW, "text", listOf("Uno"))
            override fun html(part: Int) = "<p>uno</p>"
        } }) { null }
        for (path in listOf("open", "part/0")) {
            val headers = server.answer(path).headers
            assertTrue(path, headers["Content-Security-Policy"].orEmpty().startsWith("default-src 'none'"))
            assertEquals(path, "nosniff", headers["X-Content-Type-Options"])
        }
    }
}
