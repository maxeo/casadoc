package net.maxeo.casadoc.ocr

import net.maxeo.casadoc.pdf.PageText
import net.maxeo.casadoc.pdf.PdfText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CancellationException

class OcrStoreTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun page(text: String) = PageText(text, FloatArray(text.length * 4) { (it % 11) / 10f })

    @Test fun pagesComeBackAsTheyWere() {
        val store = OcrStore(File(temporary.root, "ocr"))
        assertEquals(emptyMap<Int, PageText>(), store.read("a"))
        store.write("a", 3, page("Perché no?\n12,50 €"))
        store.write("a", 0, page(""))
        val back = OcrStore(File(temporary.root, "ocr")).read("a")
        assertEquals(setOf(0, 3), back.keys)
        assertEquals("Perché no?\n12,50 €", back[3]!!.text)
        page("Perché no?\n12,50 €").boxes.forEachIndexed { i, b -> assertEquals(b, back[3]!!.boxes[i], 0.0001f) }
        assertEquals("", back[0]!!.text)
        assertEquals(emptyMap<Int, PageText>(), store.read("b"))
    }

    @Test fun ruinedEntriesAreIgnored() {
        val store = OcrStore(temporary.root)
        store.write("a", 0, page("buona"))
        store.write("a", 1, page("tagliata"))
        File(temporary.root, "a/1").let { it.writeBytes(it.readBytes().copyOf(30)) }
        // dice di essere lunghissima, o di una versione che non c'è
        File(temporary.root, "a/2").writeBytes(byteArrayOf(0, 0, 0, 1, 127, -1, -1, -1))
        File(temporary.root, "a/4").writeBytes(byteArrayOf(0, 0, 0, 99, 0, 0, 0, 0))
        File(temporary.root, "a/5.tmp").writeBytes(ByteArray(3))
        assertEquals(setOf(0), store.read("a").keys)
    }

    @Test fun aDeletedFileIsForgotten() {
        val document = temporary.newFolder("documento", "attachments")
        val scan = File(document, "a.pdf").apply { writeText("%PDF-1.4 uno") }
        val photo = File(document, "b").apply { writeBytes(byteArrayOf(-1, -40, -1, 0, 5)) }
        val other = temporary.newFile("altro.pdf").apply { writeText("%PDF-1.4 due") }
        val store = OcrStore(File(temporary.root, "ocr"))
        // senza niente da dimenticare, o con un file che non c'è, non succede niente
        store.forget(document)
        for (file in listOf(scan, photo, other)) store.write(OcrStore.key(file), 0, page("esami"))
        store.forget(File(document, "sparito"))
        store.forget(document.parentFile)
        assertEquals(listOf(0, 0, 1), listOf(scan, photo, other).map { store.read(OcrStore.key(it)).size })
        store.forget(other)
        assertEquals(emptyMap<Int, PageText>(), store.read(OcrStore.key(other)))
        assertTrue(scan.exists() && other.exists())
    }

    @Test fun theLeastUsedFilesGoFirst() {
        // ogni pagina pesa 8 + 100 × 10 byte
        val store = OcrStore(temporary.root, 3100)
        for ((i, name) in listOf("a", "b", "c").withIndex()) {
            store.write(name, 0, page("x".repeat(100)))
            File(temporary.root, name).setLastModified(1_000_000L + i * 10_000)
        }
        // «a» si riapre: ora il più vecchio è «b»
        assertEquals(1, store.read("a").size)
        store.write("d", 0, page("x".repeat(100)))
        assertEquals(setOf("a", "c", "d"), temporary.root.list()!!.toSet())
        // un file più grande del tetto resta: è quello che si sta leggendo
        store.write("e", 0, page("x".repeat(1000)))
        assertEquals(setOf("e"), temporary.root.list()!!.toSet())
    }

    @Test fun aFullDiskIsNotAnError() {
        // al posto della cartella c'è un file: non si può scrivere
        val store = OcrStore(temporary.newFile("ocr"))
        store.write("a", 0, page("testo"))
        assertTrue(store.read("a").isEmpty())
    }

    @Test fun theKeyIsTheContentNotTheName() {
        val a = temporary.newFile("a.pdf").apply { writeText("uguale") }
        val b = temporary.newFile("b.pdf").apply { writeText("uguale") }
        val c = temporary.newFile("c.pdf").apply { writeText("diverso") }
        assertEquals(OcrStore.key(a), OcrStore.key(b))
        assertNotEquals(OcrStore.key(a), OcrStore.key(c))
        assertTrue(runCatching { OcrStore.key(a) { throw CancellationException() } }.exceptionOrNull() is CancellationException)
    }

    @Test fun onlyPagesWithoutTextAreRecognized() {
        val own = PdfText(listOf(page("propria"), page(" \n"), page(""), page("altra")), "Titolo", null, null, null)
        assertEquals(listOf(1, 2), OcrPlan.missing(own.pages))
        // una pagina col testo suo non si cambia mai, nemmeno se nella cache ci fosse
        val merged = OcrPlan.merge(own, mapOf(0 to page("sbagliata"), 2 to page("riconosciuta")))
        assertEquals(listOf("propria", " \n", "riconosciuta", "altra"), merged.pages.map { it.text })
        assertSame(own.pages[0], merged.pages[0])
        assertEquals("Titolo", merged.title)
        assertSame(own, OcrPlan.merge(own, emptyMap()))
        assertFalse(merged.isBlank)
    }

    @Test fun theShownPageGoesFirst() {
        assertEquals(listOf(4, 7, 9, 0, 2), OcrPlan.queue(setOf(9, 0, 4, 2, 7), 4))
        assertEquals(listOf(7, 9, 0), OcrPlan.queue(setOf(0, 7, 9), 5))
        assertEquals(emptyList<Int>(), OcrPlan.queue(emptySet(), 5))
    }

    @Test fun picturesHaveALimit() {
        // A4 a 200 punti per pollice
        assertEquals(2338, OcrPlan.side(595, 842))
        assertEquals(2338, OcrPlan.side(842, 595))
        // una pagina enorme si riduce
        val side = OcrPlan.side(3000, 4000)
        assertTrue(side.toLong() * (side * 3 / 4) <= 8_100_000)
        assertTrue(OcrPlan.side(10, 14_400) <= 8000)
        assertEquals(1f, OcrPlan.scale(2000, 3000), 0f)
        assertEquals(0.5f, OcrPlan.scale(8000, 4000), 0.001f)
    }
}
