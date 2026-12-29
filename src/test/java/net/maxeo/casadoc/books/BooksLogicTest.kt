package net.maxeo.casadoc.books

import net.maxeo.casadoc.audio.Paragraph
import net.maxeo.casadoc.audio.Place
import net.maxeo.casadoc.audio.PageSpeech
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Locale

class BooksLogicTest {
    @get:Rule val folder = TemporaryFolder()

    // ---------------------------------------------------------------- lettere e voce

    private val chapter = """<div class="chapter" id="c0"><h2>1. Il pezzo di legno</h2>
        <p>C'era una volta&nbsp;un re.<a class="noteref" href="#n1">1</a> No, ragazzi, avete sbagliato.</p>
        <ol><li>Prima voce</li><li>Seconda voce</li></ol>
        <p><img src="res/a.png" alt="figura"> Un pezzo da catasta.</p>
        <aside class="note-text"><p id="n1">Una nota.</p></aside></div>"""

    @Test fun `le lettere sono quelle che non sono spazi, come le conta la pagina`() {
        val letters = Letters.of("<p>Ciao&nbsp;mondo</p>\n<p>A&amp;B</p>")
        assertEquals("ciaomondoa&b", letters.text)
        assertEquals(12, letters.count)
    }

    @Test fun `i paragrafi della voce si ritrovano nelle lettere della pagina`() {
        val paragraphs = PageSpeech.read(chapter, 0).paragraphs
        val text = ChapterText(Letters.of(chapter), paragraphs)
        val letters = Letters.of(chapter).text
        val spoken = paragraphs.withIndex().filter { !it.value.silent }
        assertTrue(spoken.size >= 4)
        for ((i, p) in spoken) {
            val start = text.letterOf(Place(i, 0))
            assertNotNull("paragrafo «${p.text}»", start)
        }
        // la frase «No, ragazzi…» porta proprio lì, anche se prima c'era il richiamo della nota
        val second = spoken.first { "ragazzi" in it.value.text }
        val offset = second.value.text.indexOf("No,")
        val letter = text.letterOf(Place(second.index, offset))!!
        assertTrue(letters.substring(letter).startsWith("no,ragazzi"))
        // e una lettera torna al punto del paragrafo
        assertEquals(Place(second.index, offset), text.placeOf(letter))
        // la voce numerata «1. Prima voce» si ritrova anche se il numero sulla pagina non è scritto
        val item = spoken.first { "Prima voce" in it.value.text }
        val first = text.letterOf(Place(item.index, item.value.text.indexOf("Prima")))!!
        assertTrue(letters.substring(first).startsWith("primavoce"))
    }

    @Test fun `la frase che si sente si segna tutta, e da una lettera si riparte dall'inizio della frase`() {
        val paragraphs = listOf(Paragraph(0, "Prima frase. Seconda frase lunga."))
        val html = "<p>Prima frase. Seconda frase lunga.</p>"
        val text = ChapterText(Letters.of(html), paragraphs)
        val letters = Letters.of(html).text
        val range = text.sentence(Place(0, 20))!!
        assertEquals("secondafraselunga.", letters.substring(range.first, range.last + 1))
        assertEquals(Place(0, 13), text.sentenceAt(range.first + 4))
    }

    @Test fun `un pezzo che non c'è non si segna`() {
        val aligner = Aligner(Letters.plain("Nel mezzo del cammin di nostra vita mi ritrovai per una selva oscura"))
        assertEquals(0, aligner.find("Tutt'altra cosa che non si legge da nessuna parte").found)
        assertTrue(aligner.find("mi ritrovai per una selva oscura").found > 20)
    }

    @Test fun `da una frazione si torna alla stessa lettera`() {
        for (count in listOf(1, 7, 1000, 123_457)) for (letter in listOf(0, count / 3, count - 1)) assertEquals(letter, Fractions.letter(Fractions.of(letter, count), count))
    }

    // ---------------------------------------------------------------- nome nuovo

    @Test fun `punto e segnalibri seguono l'audiolibro che cambia nome`() {
        val file = File(folder.root, "books.txt")
        val store = BookStore(file)
        val from = File(folder.root, "vecchio.m4b")
        val to = File(folder.root, "nuovo.m4b").also { it.writeBytes(ByteArray(70)) }
        val (old, new) = listOf(from, to).map { Books.audioKey(it.name, 70) }
        assertEquals(new, Books.audioKey(listOf(to)))
        val text = BookStore.keyOf("un libro")
        val other = BookStore.keyOf("un altro")
        store.change(old) { it.copy(place = BookPlace(3, 0.5), opened = 5, bookmarks = listOf(Bookmark(BookPlace(1), "segno")), audio = AudioLink(listOf(from.path), listOf(9.0)), own = true) }
        store.change(text) { it.copy(audio = AudioLink(listOf("/a.mp3", from.path), listOf(1.0, 2.0))) }
        store.change(other) { it.copy(opened = 1) }
        store.follow(from, to)
        for (s in listOf(store, BookStore(file))) {
            assertEquals(setOf(new, text, other), s.all().keys)
            assertEquals(BookPlace(3, 0.5), s[new]!!.place)
            assertEquals("segno", s[new]!!.bookmarks.single().text)
            assertEquals(listOf(to.path), s[new]!!.audio!!.files)
            assertEquals(listOf("/a.mp3", to.path), s[text]!!.audio!!.files)
        }
        assertTrue("vecchio" !in file.readText())
        // con lo stesso nome ce n'era già uno, aperto dopo
        store.change(old) { it.copy(opened = 2, chapterTitle = "di prima") }
        store.follow(from, to)
        assertEquals(5L, store[new]!!.opened)
        assertNull(store[old])
    }

    // ---------------------------------------------------------------- migrazione

    @Test fun `il punto salvato dalla pagina di prima diventa il segno unico`() {
        val html = "<p>Uno due tre.</p><p>Quattro cinque.</p><ul><li><p>Sei</p></li></ul><p>Sette otto nove dieci.</p>"
        // i capoversi come li contava book.js: «li» contiene il «p» che viene dopo, quindi non conta
        val blocks = LegacyPlaces.blocks(html)
        assertEquals(4, blocks.size)
        val letters = Letters.of(html)
        val place = LegacyPlaces.fromPage("""{"part":2,"block":3,"at":0.5}""") { if (it == 2) html else null }!!
        assertEquals(2, place.chapter)
        val letter = Fractions.letter(place.at, letters.count)
        assertTrue(letters.text.substring(letter).startsWith("otto") || letters.text.substring(letter).startsWith("nove"))
        assertNull(LegacyPlaces.fromPage("""{"part":9,"block":0,"at":0}""") { null })
        assertNull(LegacyPlaces.fromPage("non è json") { html })
        assertEquals(BookPlace(0, 0.0), LegacyPlaces.fromPage("""{"part":0,"block":0,"at":0}""") { html })
    }

    @Test fun `il punto della voce di prima diventa il segno unico`() {
        val paragraphs = PageSpeech.read(chapter, 3).paragraphs
        val text = ChapterText(Letters.of(chapter), paragraphs)
        val i = paragraphs.indexOfFirst { "catasta" in it.text }
        val letter = text.letterOf(Place(i, paragraphs[i].text.indexOf("catasta")))!!
        val place = BookPlace(3, text.fraction(letter))
        assertTrue(Letters.of(chapter).text.substring(text.letter(place.at)).startsWith("catasta"))
    }

    @Test fun `con tutti e due i punti di prima vince la pagina e la voce resta come segnalibro`() {
        val page = BookPlace(2, 0.40)
        assertEquals(page to BookPlace(3, 0.1), LegacyPlaces.merge(page, BookPlace(3, 0.1)))
        // la voce quasi allo stesso punto non serve
        assertEquals(page to null, LegacyPlaces.merge(page, BookPlace(2, 0.41)))
        assertEquals(BookPlace(3, 0.1) to null, LegacyPlaces.merge(null, BookPlace(3, 0.1)))
        assertEquals(page to null, LegacyPlaces.merge(page, null))
    }

    // ---------------------------------------------------------------- abbinamento dei capitoli

    private fun chapters(vararg titles: Pair<String, Long>) = titles.map { (t, s) -> TextChapter(t, s) }

    @Test fun `stesso numero di capitoli letti in ordine, senza copertina indice e note`() {
        val text = chapters("Copertina" to 50L, "Indice" to 900L, "I. Il pezzo di legno" to 9000L, "II. Il burattino" to 8000L, "III. Il Grillo" to 7000L, "Note" to 3000L)
        val audio = listOf(AudioPart("01", 600.0), AudioPart("02", 500.0), AudioPart("03", 400.0))
        val m = ChapterMatch.match(text, audio)
        assertTrue(m.sure)
        assertEquals(listOf(2, 3, 4), m.chapters)
    }

    @Test fun `numeri e titoli abbinano anche se le parti sono meno`() {
        val text = chapters("Frontespizio" to 100L, "Capitolo 1" to 9000L, "Capitolo 2" to 9000L, "Capitolo 3" to 9000L, "Capitolo 4" to 9000L)
        val audio = listOf(AudioPart("Opening credits", 30.0), AudioPart("Chapter 1", 600.0), AudioPart("Chapter 3", 500.0))
        val m = ChapterMatch.match(text, audio)
        assertTrue(m.sure)
        assertEquals(listOf(-1, 1, 3), m.chapters)
    }

    @Test fun `se non torna si propone un abbinamento da correggere`() {
        val text = chapters("Uno" to 9000L, "Due" to 9000L, "Tre" to 9000L, "Quattro" to 9000L)
        val audio = listOf(AudioPart("Parte alfa", 600.0), AudioPart("Parte beta", 500.0))
        val m = ChapterMatch.match(text, audio)
        assertFalse(m.sure)
        assertEquals(listOf(0, 2), m.chapters)
    }

    @Test fun `i numeri dei titoli, anche romani, ma non gli articoli`() {
        assertEquals(1, ChapterMatch.number("I. Il pezzo di legno"))
        assertEquals(14, ChapterMatch.number("Capitolo XIV"))
        assertEquals(3, ChapterMatch.number("03 - La fame"))
        assertNull(ChapterMatch.number("Il fu Mattia Pascal"))
        assertNull(ChapterMatch.number("Di qua e di là"))
    }

    // ---------------------------------------------------------------- tempi

    @Test fun `tempi lrc, anche parola per parola, e srt e vtt`() {
        val lrc = Timings.parse("[ti:Prova]\n[00:01.00]C'era una volta\n[00:04.50]<00:04.50>un <00:05.00>pezzo <00:05.40>di legno\n")
        assertEquals(2, lrc.size)
        assertEquals(1.0, lrc[0].start, 0.001)
        assertEquals(4.5, lrc[0].end, 0.001)
        assertEquals("un pezzo di legno", lrc[1].text)
        assertEquals(listOf("un", "pezzo", "di legno"), lrc[1].words.map { lrc[1].text.substring(it.chars.first, it.chars.last + 1) })
        val srt = Timings.parse("1\n00:00:01,000 --> 00:00:03,500\nPrima <i>riga</i>\n\n2\n00:00:04,000 --> 00:00:06,000\nSeconda\nriga\n")
        assertEquals(listOf("Prima riga", "Seconda riga"), srt.map { it.text })
        assertEquals(3.5, srt[0].end, 0.001)
        val vtt = Timings.parse("WEBVTT\n\n00:01.000 --> 00:02.000\n<00:01.000>Una <00:01.500>parola\n")
        assertEquals(2, vtt[0].words.size)
        assertEquals(1.5, vtt[0].words[1].start, 0.001)
        assertTrue(Timings.parse("solo testo, senza tempi").isEmpty())
        assertEquals(1, Timings.current(lrc, 4.6))
        assertEquals(-1, Timings.current(lrc, 0.5))
    }

    @Test fun `le righe dei tempi si ritrovano nel testo, e quelle che non tornano non si segnano`() {
        val html = "<p>C'era una volta un re. No, ragazzi, avete sbagliato.</p><p>C'era una volta un pezzo di legno.</p>"
        val cues = listOf(
            Cue(0.0, 2.0, "C'era una volta un re."),
            Cue(2.0, 4.0, "Questa riga non c'è nel libro, è un'aggiunta del lettore."),
            Cue(4.0, 6.0, "No ragazzi, avete sbagliato", listOf(TimedWord(4.0, 0..1), TimedWord(4.5, 3..9))),
            Cue(6.0, 8.0, "C'era una volta un pezzo di legno."),
        )
        val letters = Letters.of(html)
        val timed = TimedChapter(cues, letters)
        assertEquals(3, timed.recognized)
        assertNull(timed.sentences[1])
        val third = timed.sentences[2]!!
        assertTrue(letters.text.substring(third.first).startsWith("no,ragazzi"))
        val word = timed.word(2, 4.7)!!
        assertEquals("ragazzi", letters.text.substring(word.first, word.last + 1).trimEnd(','))
        // il secondo «C'era una volta» è quello del secondo capoverso
        assertTrue(letters.text.substring(timed.sentences[3]!!.first).startsWith("c'eraunavoltaunpezzo"))
        assertEquals(3, timed.cueAt(timed.sentences[3]!!.first + 2))
    }

    // ---------------------------------------------------------------- scaffale

    private val books = listOf(
        ShelfBook("a", "Le avventure di Pinocchio", "Carlo Collodi", "/a.epub", BookKind.BOTH, progress = 0.02, opened = 30),
        ShelfBook("b", "I promessi sposi", "Alessandro Manzoni", "/b.epub", BookKind.READ, progress = 0.61, opened = 20),
        ShelfBook("c", "Cuore", "Edmondo De Amicis", "/c.m4b", BookKind.LISTEN, progress = 0.08, opened = 10),
        ShelfBook("d", "L'isola del tesoro", "R. L. Stevenson", "/d.epub", BookKind.BOTH),
        ShelfBook("e", "Il fu Mattia Pascal", "Luigi Pirandello", "/e.epub", BookKind.READ, progress = 1.0, opened = 40),
    )

    @Test fun `filtri, ricerca e ordine dello scaffale`() {
        val it = Locale.ITALIAN
        assertEquals(listOf("e", "b"), Shelf.show(books, ShelfFilter.READ, "", ShelfOrder.TITLE, it).map { it.key })
        assertEquals(listOf("c"), Shelf.show(books, ShelfFilter.LISTEN, "", ShelfOrder.TITLE, it).map { it.key })
        assertEquals(listOf("d", "a"), Shelf.show(books, ShelfFilter.BOTH, "", ShelfOrder.TITLE, it).map { it.key })
        assertEquals(listOf("e", "a", "b", "c", "d"), Shelf.show(books, ShelfFilter.ALL, "", ShelfOrder.RECENT, it).map { it.key })
        assertEquals(listOf("c", "e", "b", "d", "a"), Shelf.show(books, ShelfFilter.ALL, "", ShelfOrder.TITLE, it).map { it.key })
        assertEquals(listOf("b", "a", "c", "e", "d"), Shelf.show(books, ShelfFilter.ALL, "", ShelfOrder.AUTHOR, it).map { it.key })
        assertEquals(listOf("b", "c", "a", "d", "e"), Shelf.show(books, ShelfFilter.ALL, "", ShelfOrder.PROGRESS, it).map { it.key })
        // titolo e autore, senza badare a maiuscole e accenti
        assertEquals(listOf("c"), Shelf.show(books, ShelfFilter.ALL, "amicis", ShelfOrder.TITLE, it).map { it.key })
        assertEquals(listOf("d"), Shelf.show(books, ShelfFilter.ALL, "ÌSOLA", ShelfOrder.TITLE, it).map { it.key })
        // i numeri contano come numeri, come nei file del telefono
        val numbered = listOf("181", "9", "50").map { n -> books[0].copy(key = n, title = "Bosco $n") }
        assertEquals(listOf("9", "50", "181"), Shelf.show(numbered, ShelfFilter.ALL, "", ShelfOrder.TITLE, it).map { it.key })
        // il finito non si propone per continuare
        assertEquals("a", Shelf.continuing(books)?.key)
        assertTrue(books[3].new)
        assertTrue(books[4].finished)
    }

    // ---------------------------------------------------------------- ricordi e segnalibri

    @Test fun `segnalibri messi e tolti dove si guarda`() {
        var marks = emptyList<Bookmark>()
        marks = Bookmarks.toggle(marks, BookPlace(3, 0.40), 0.38, 0.45, "  C'era una volta… ")
        marks = Bookmarks.toggle(marks, BookPlace(1, 0.10), 0.08, 0.15, "Prima")
        assertEquals(listOf(1, 3), marks.map { it.place.chapter })
        assertEquals("C'era una volta…", marks[1].text)
        assertEquals(1, Bookmarks.inView(marks, 3, 0.3, 0.5).size)
        marks = Bookmarks.toggle(marks, BookPlace(3, 0.41), 0.39, 0.47, "altro")
        assertEquals(listOf(1), marks.map { it.place.chapter })
    }

    @Test fun `il ricordo dei libri si scrive, si rilegge e passa per la copia di sicurezza`() {
        val file = folder.newFile("books.txt")
        val store = BookStore(file)
        val key = BookStore.keyOf("epub:urn:prova:Titolo")
        assertEquals(32, key.length)
        store.change(key) { it.copy(place = BookPlace(4, 0.25), progress = 0.3, opened = 99, bookmarks = listOf(Bookmark(BookPlace(2, 0.5, true), "Qui")),
            audio = AudioLink(listOf("/a/1.mp3", "/a/2.mp3"), listOf(60.0, 70.5), listOf(1, -1)), narrator = Narrator.AUDIO) }
        val again = BookStore(file)[key]!!
        assertEquals(BookPlace(4, 0.25), again.place)
        assertEquals(listOf(Bookmark(BookPlace(2, 0.5, true), "Qui")), again.bookmarks)
        assertEquals(AudioLink(listOf("/a/1.mp3", "/a/2.mp3"), listOf(60.0, 70.5), listOf(1, -1)), again.audio)
        assertEquals(Narrator.AUDIO, again.narrator)
        // in una copia vale il nostro dove c'è già, gli altri si aggiungono
        val other = BookStore.keyOf("altro")
        val copy = listOf(BookStore.line(key, BookRecord(place = BookPlace(0))), BookStore.line(other, BookRecord(progress = 0.5)), "rotta", "{\"k\":\"xx\"}")
        val restored = BookStore(folder.newFile("other.txt")).apply { change(key) { it.copy(opened = 5) } }
        restored.add(copy)
        assertEquals(5L, restored[key]!!.opened)
        assertEquals(0.5, restored[other]!!.progress, 0.0)
        assertEquals(2, restored.lines().size)
        assertEquals(BookPlace(0), BookPlace(0, 0.7, true).onText())
    }
}
