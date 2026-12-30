package net.maxeo.casadoc.pdf

import android.os.Build
import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import net.maxeo.casadoc.cases.HardPdf
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.HiddenContent
import net.maxeo.casadoc.content.content
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.abs

/** La ricerca nei PDF molto lunghi: trova quello che trova [PageText.find], in tutte le pagine e senza riempire la memoria. */
@RunWith(AndroidJUnit4::class)
class PdfSearchDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(context.cacheDir, "pdf-search-test").apply { mkdirs() }

    init {
        PDFBoxResourceLoader.init(context)
    }

    @After fun clean() {
        folder.deleteRecursively()
    }

    /** Il massimo di memoria di Java in uso mentre [block] lavora, e di quanto è cresciuta quella nativa, in MB. */
    private fun peak(what: String, block: () -> Unit): Pair<Long, Long> {
        Runtime.getRuntime().gc()
        val before = Debug.getNativeHeapAllocatedSize()
        var java = 0L
        var native = before
        var going = true
        val watcher = thread {
            while (going) {
                java = maxOf(java, Runtime.getRuntime().run { totalMemory() - freeMemory() })
                native = maxOf(native, Debug.getNativeHeapAllocatedSize())
                Thread.sleep(20)
            }
        }
        val start = System.nanoTime()
        try {
            block()
        } finally {
            going = false
            watcher.join()
        }
        return ((java shr 20) to ((native - before) shr 20)).also { Log.i("PdfSearch", "$what: ${(System.nanoTime() - start) / 1_000_000} ms, Java ${it.first} MB, nativa +${it.second} MB") }
    }

    private fun search(content: Content, query: String, from: Int, count: Int) = runBlocking { PdfSearch.search(content, context, folder, query, from, count).toList() }

    private fun long(what: String, wrap: (File) -> Content) {
        // con pdfbox ci vorrebbero molti minuti: quella strada è in [PdfWindowsDeviceTest]
        assumeTrue(Build.VERSION.SDK_INT >= 35)
        val file = File(folder, "long.pdf").also { HardPdf.pages(it, 20_000, long = true) }
        val content = wrap(file)
        val (java, native) = peak("20000 pagine, $what") {
            val steps = search(content, "ZAFFERANO", 10_000, 20_000)
            assertEquals(listOf(19_999), steps.filter { it.areas.isNotEmpty() }.map { it.page })
            assertEquals(20_000, steps.last().done)
        }
        val limit = Runtime.getRuntime().maxMemory() shr 20
        assertTrue("Java $java MB su $limit", java < limit * 6 / 10)
        assertTrue("nativa +$native MB", native <= 40)
        assertEquals("niente resta sul disco", listOf("long.pdf"), folder.list()!!.toList())
    }

    @Test fun unDocumentoLunghissimo() = long("file") { it.content() }

    @Test fun ancheSenzaUnFile() = long("senza file") { HiddenContent(it) }

    @Test fun ilTestoSiLeggeAGruppi() {
        assumeTrue(Build.VERSION.SDK_INT >= 35)
        val file = File(folder, "long.pdf").also { HardPdf.pages(it, 20_000, long = true) }
        for (content in listOf(file.content(), HiddenContent(file))) {
            val windows = PdfWindows(content, context, folder, 20_000, 2_000_000, locked = true)
            val (java, _) = peak("un gruppo di pagine") {
                val text = windows.read(10_100)
                assertEquals(9_900..10_199, text.window)
                assertTrue(text.pages[10_100].text, text.pages[10_100].text.startsWith("Pagina 10101 di 20000"))
                assertFalse(text.pages[9_899].read)
            }
            assertTrue("Java $java MB", java < 100)
            assertFalse(AndroidPdfText.mayHaveForm(content, context))
        }
    }

    /** Un modulo si cerca con pdfbox solo se il documento ci sta, anche quando Android sa che c'è. */
    @Test fun ilModuloSiCercaSoloSeCiSta() {
        val most = generateSequence(1000) { it + 1000 }.first { !PdfWindows.fits(it) }
        for ((blank, looked) in listOf(0 to true, most - 1500 to true, most to false)) {
            val file = File(folder, "form.pdf").also { HardPdf.form(it, blank) }
            for (content in listOf(file.content(), HiddenContent(file))) assertEquals("$blank pagine", looked, AndroidPdfText.mayHaveForm(content, context))
        }
    }

    /** Il documento più lungo che si apre ancora con pdfbox: un gruppo tenuto e uno che si legge devono starci larghi. */
    @Test fun alConfineLaMemoriaBasta() {
        val most = generateSequence(1000) { it + 1000 }.takeWhile { PdfWindows.fits(it) }.last()
        val file = File(folder, "long.pdf").also { HardPdf.pages(it, most, long = true) }
        for (content in listOf(file.content(), HiddenContent(file))) {
            val windows = PdfWindows(content, context, folder, most, 2_000_000, locked = true)
            val first = windows.read(0)
            var live = 0L
            // le prime volte il documento si sta ancora aprendo
            var pages = 0
            peak("al confine, $most pagine") {
                val next = windows.read(most - 1) {
                    if (++pages == 3) repeat(2) { Runtime.getRuntime().gc() }
                    if (pages == 3) live = Runtime.getRuntime().run { totalMemory() - freeMemory() } shr 20
                }
                assertTrue(first.pages[0].placed && next.pages[most - 1].placed)
            }
            val limit = Runtime.getRuntime().maxMemory() shr 20
            Log.i("PdfSearch", "al confine: vivi $live MB su $limit")
            assertTrue("Java $live MB su $limit", live < limit / 2)
        }
    }

    /** Maiuscole, accenti, parole a cavallo di due righe, pagine girate e con un altro riquadro: come [PageText.find]. */
    @Test fun trovaComeNeiDocumentiNormali() {
        assumeTrue(Build.VERSION.SDK_INT >= 35)
        for ((turn, crop) in listOf(0 to null, 90 to PDRectangle(40f, 100f, 500f, 650f), 270 to null)) {
            val file = File(folder, "words-$turn.pdf")
            PDDocument().use { d ->
                val font = PDType0Font.load(d, File("/system/fonts/Roboto-Regular.ttf"))
                val page = PDPage().also(d::addPage)
                page.rotation = turn
                crop?.let { page.cropBox = it }
                PDPageContentStream(d, page).use { c ->
                    c.beginText()
                    c.setFont(font, 14f)
                    c.newLineAtOffset(60f, 700f)
                    for (l in LINES) {
                        c.showText(l)
                        c.newLineAtOffset(0f, -22f)
                    }
                    c.endText()
                }
                d.save(file)
            }
            val own = PdfText.read(file, folder).pages.single()
            // in una pagina girata Android legge le righe in un altro ordine: a cavallo di due non trova
            for (q in if (turn == 0) QUERIES + ACROSS else QUERIES) {
                val expected = own.find(q)
                val found = search(file.content(), q, 0, 1).flatMap { it.areas }
                assertEquals("«$q», girata di $turn", expected.size, found.size)
                fun List<Area>.box() = listOf(minOf { it.left }, minOf { it.top }, maxOf { it.right }, maxOf { it.bottom })
                // in una pagina girata anche i risultati sono in un altro ordine
                val left = found.map { it.box() }.toMutableList()
                for (a in expected.map { it.box() }) {
                    val same = left.firstOrNull { b -> a.zip(b).all { (x, y) -> abs(x - y) < 0.03f } }
                    assertTrue("«$q», girata di $turn: $a non è fra $left", same != null && left.remove(same))
                }
            }
            // in più, le parole divise a fine riga e quelle separate da due spazi
            if (turn == 0) for (q in listOf("spezzata", "doppio spazio")) assertEquals(q, 1, search(file.content(), q, 0, 1).flatMap { it.areas }.size)
        }
    }

    private companion object {
        val LINES = listOf("Perché la città è già lontana", "PERCHÉ MAIUSCOLO CITTÀ", "perche senza accento", "Straße STRASSE", "Łódź lodz", "İstanbul istanbul", "ŒUVRE oeuvre", "l’albero l'albero",
            "nota bene", "doppio  spazio", "parola spez-", "zata a capo", "fine riga", "inizio riga", "aaaa aaa", "Ελλάδα ΕΛΛΑΔΑ", "Привет ёлка елка", "10,50 € (IVA) 50%", "ñandú NANDU ç Ç c")
        val QUERIES = listOf("perché", "perche", "PERCHE", "citta", "CITTÀ", "strasse", "straße", "lodz", "Łódź", "istanbul", "İstanbul", "oeuvre", "œuvre", "l'albero", "l’albero", "nota  bene",
            "aa", "aaa", "ελλαδα", "Ελλάδα", "привет", "елка", "50", "(iva)", "50%", "€", "nandu", "c", "è", "e", "non c'è")
        val ACROSS = listOf("riga inizio", "fine riga inizio", "lontana PERCHÉ")
    }
}
