package net.maxeo.casadoc.audio

import net.maxeo.casadoc.ocr.OcrStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReadingTest {
    @get:Rule val folder = TemporaryFolder()

    private val paragraphs = listOf(
        Paragraph(0, "Intestazione", true), Paragraph(0, "Prima frase. Seconda frase."), Paragraph(0, "Terza frase."),
        Paragraph(2, "Quarta frase. Quinta frase."), Paragraph(2, "7", true), Paragraph(3, "Sesta frase."),
    )

    @Test fun `le frasi si scorrono saltando quello che non si legge`() {
        val r = Reading(paragraphs)
        assertEquals(Place(1, 0), r.place)
        val seen = List(7) { r.place.also { r.sentence(1) } }
        assertEquals(listOf(Place(1, 0), Place(1, 13), Place(2, 0), Place(3, 0), Place(3, 14), Place(5, 0), Place(5, 0)), seen)
        r.moveTo(Place(3, 20))
        r.toSentence()
        assertEquals(Place(3, 14), r.place)
        r.sentence(-1)
        assertEquals(Place(3, 0), r.place)
    }

    @Test fun `le pagine senza testo si saltano`() {
        val r = Reading(paragraphs)
        r.page(1)
        assertEquals(Place(3, 0), r.place)
        r.page(1)
        r.page(1)
        assertEquals(3, r.page)
        r.page(-1)
        assertEquals(2, r.page)
        r.moveTo(Place(2, 3))
        r.page(-1)
        assertEquals(Place(1, 0), r.place)
        r.toPage(1)
        assertEquals(Place(3, 0), r.place)
    }

    @Test fun `ci si sposta nel tempo fino all'inizio di una frase`() {
        val r = Reading(paragraphs)
        r.skip(0.1)
        assertEquals(Place(1, 13), r.place)
        r.seek(r.duration)
        assertEquals(Place(5, 0), r.place)
        r.skip(-1000.0)
        assertEquals(Place(1, 0), r.place)
        assertEquals(0.0, r.seconds, 0.0)
    }

    @Test fun `dopo un paragrafo viene il prossimo da leggere`() {
        val r = Reading(paragraphs)
        assertEquals(1, r.after(-1))
        assertEquals(5, r.after(3))
        assertNull(r.after(5))
    }

    @Test fun `un segnalibro che non torna col testo non conta`() {
        assertEquals(Place(3, 5), Reading(paragraphs, Place(3, 5)).place)
        for (wrong in listOf(Place(9), Place(0), Place(5, 99), Place(-1))) assertEquals(Place(1, 0), Reading(paragraphs, wrong).place)
    }

    @Test fun `il punto resta anche dopo aver riaperto l'app`() {
        val file = folder.root.resolve("spoken.txt")
        val key = Bookmarks.key(paragraphs)
        Bookmarks(file).run {
            set(key, Mark(Place(3, 14)))
            set("altro", Mark(Place(1, 0)))
            set("altro", null)
        }
        assertEquals(Mark(Place(3, 14)), Bookmarks(file)[key])
        // con la sezione, per i testi che ne hanno
        val book = folder.root.resolve("book.txt")
        Bookmarks(book)["libro"] = Mark(Place(2, 7), 4)
        assertEquals(Mark(Place(2, 7), 4), Bookmarks(book)["libro"])
        assertNull(Bookmarks(file)["altro"])
        assertFalse(key == Bookmarks.key(paragraphs.drop(1)))
        // un file rovinato non ferma niente
        file.writeText("riga a caso\n$key x 1\nbuona 2 5\n")
        assertNull(Bookmarks(file)[key])
        assertEquals(Mark(Place(2, 5)), Bookmarks(file)["buona"])
    }

    @Test fun `il segnalibro di un PDF passa al nome nuovo`() {
        val file = folder.root.resolve("a.pdf").apply { writeText("prova") }
        val pages = SpokenPages(listOf("Una frase."), file)
        assertEquals(OcrStore.key(file), pages.key)
        val marks = Bookmarks(folder.root.resolve("spoken.txt"))
        marks[pages.before!!] = Mark(Place(3, 14))
        marks.rename(pages.before!!, pages.key)
        assertEquals(listOf("${pages.key} 3 14"), marks.lines())
        // torna anche da una copia di sicurezza
        assertEquals(marks.lines(), Bookmarks(folder.root.resolve("altro.txt")).apply { add(marks.lines()) }.lines())
        // di uno protetto l'impronta del testo non si scrive
        assertNull(SpokenPages(listOf("Una frase."), file, locked = true).before)
    }

    @Test fun `il timer scade ai minuti scelti`() {
        var now = 1000L
        val timer = SleepTimer { now }
        assertNull(timer.left)
        assertNull(timer.label())
        timer.set(Sleep.QUARTER)
        assertEquals("si ferma fra 15 min", timer.label().toString())
        now += 14 * 60_000L + 1
        assertEquals("si ferma fra 1 min", timer.label().toString())
        now += 60_000L
        assertEquals(0L, timer.left)
        timer.set(Sleep.OFF)
        assertNull(timer.left)
    }

    @Test fun `alla fine della pagina non si passa alla prossima`() {
        val timer = SleepTimer { 0 }
        assertFalse(timer.stops(0, 1))
        timer.set(Sleep.END)
        assertFalse(timer.stops(0, 0))
        assertTrue(timer.stops(0, 1))
        assertNull(timer.left)
    }
}
