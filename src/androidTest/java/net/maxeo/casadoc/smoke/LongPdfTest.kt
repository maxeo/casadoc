package net.maxeo.casadoc.smoke

import android.os.Build
import android.speech.tts.TextToSpeech
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import net.maxeo.casadoc.R
import net.maxeo.casadoc.audio.SpokenWindows
import net.maxeo.casadoc.cases.HardPdf
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.pdf.PdfText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Un PDF di migliaia di pagine: l'avviso, la ricerca fino all'ultima, «Solo testo» a gruppi di pagine e la voce che va avanti da sola. */
@RunWith(AndroidJUnit4::class)
class LongPdfTest : SmokeBase() {
    @Test fun cercaELeggeUnPdfLunghissimo() {
        // con pdfbox la ricerca durerebbe molti minuti
        assumeTrue(Build.VERSION.SDK_INT >= 35)
        val count = 3000
        val title = document("pdf") { it.also { f -> HardPdf.pages(f, count, long = true) } }
        screen.launch()
        screen.press(title)
        val notice = screen.text(R.string.pdf_long, 300)
        screen.wait("l'avviso", 90) { screen.seen(notice) }
        screen.press(R.string.common_search)
        screen.write("ZAFFERANO")
        screen.wait("il risultato", 90) { screen.seen(screen.text(R.string.common_position, 1, 1)) }
        // ci si è andati: l'ultima pagina
        screen.wait("l'ultima pagina") { screen.seen(screen.text(R.string.pdf_page_named, count, title.removeSuffix(".pdf"))) }
        screen.press(R.string.common_close_search)
        screen.press(R.string.pdf_text_only)
        screen.wait("il testo dell'ultima pagina", 90) { true.takeIf { screen.contains("della pagina $count,") } }
        screen.find(notice)
    }

    /** Il modulo ha due pagine: aprendo la ricerca si resta sulla prima. */
    @Test fun aprireLaRicercaNonSpostaLaPagina() {
        val title = document("pdf") { it.also(HardPdf::form) }
        screen.launch()
        screen.press(title)
        val first = screen.text(R.string.common_position, 1, 2)
        repeat(4) {
            screen.find(first)
            screen.press(R.string.common_search)
            screen.find(R.string.common_search_type)
            Thread.sleep(1500)
            screen.press(R.string.common_close_search)
            screen.find(R.string.pdf_text_only)
            Thread.sleep(500)
            assertTrue("aperta ${it + 1} volte: ${screen.report()}", screen.seen(first) != null)
        }
    }

    @Test fun laVocePassaDaUnGruppoDiPagineAllAltro() {
        val ready = CountDownLatch(1)
        val voice = TextToSpeech(app) { ready.countDown() }
        ready.await(20, TimeUnit.SECONDS)
        val all = voice.voices.orEmpty()
        val voices = all.any { !it.isNetworkConnectionRequired && "notInstalled" !in it.features }
        voice.shutdown()
        assumeTrue("nessuna voce installata, fra ${all.size}", voices)
        var file: File? = null
        document("pdf") { it.also { f -> Samples.words(f, listOf("First page.", "Second page.", "Third page.", "Fourth page.", "Fifth page.")) }.also { f -> file = f.copyTo(File(f.path + ".copy")) } }
        val pages = file!!
        PDFBoxResourceLoader.init(app)
        val read = ArrayList<Int>()
        val document = SpokenWindows(5, 2, pages) { range ->
            synchronized(read) { read += range.first }
            PdfText.read(pages.content(), app.cacheDir, range).pages.subList(range.first, range.last + 1).map { it.text }
        }
        val speech = app.speech
        val seen = LinkedHashSet<Int>()
        screen.launch()
        screen.instrumentation.runOnMainSync { speech.load(document, tag, play = true) }
        try {
            screen.wait("l'ultimo gruppo di pagine, senza toccare niente", 90) {
                screen.instrumentation.runOnMainSync { if (speech.state.value.playing) speech.paragraphs?.getOrNull(speech.paragraph)?.let { seen += it.page } }
                true.takeIf { 4 in seen }
            }
            assertEquals(listOf(0, 2, 4), synchronized(read) { read.distinct() })
            // avanti e indietro di una pagina, anche a cavallo di due gruppi
            fun page() = speech.paragraphs?.getOrNull(speech.paragraph)?.page
            screen.instrumentation.runOnMainSync { speech.pause() }
            for ((what, page) in listOf<Pair<() -> Unit, Int>>({ speech.toPage(3) } to 3, { speech.page(1) } to 4, { speech.page(-1) } to 3, { speech.page(-1) } to 2, { speech.page(-1) } to 1)) {
                screen.instrumentation.runOnMainSync { what() }
                screen.wait("la pagina $page") { true.takeIf { !speech.loading && page() == page } }
            }
        } finally {
            screen.instrumentation.runOnMainSync { speech.stop() }
            pages.delete()
        }
    }
}
