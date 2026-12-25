package net.maxeo.casadoc.ocr

import net.maxeo.casadoc.pdf.Spot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class OcrLayoutTest {
    // foglio 1000 × 1400, lettere larghe 10 e alte 20
    private val width = 1000
    private val height = 1400

    private fun word(text: String, x: Float, y: Float, move: (Spot) -> Spot): OcrWord {
        fun quad(from: Float, to: Float) = listOf(Spot(from, y), Spot(to, y), Spot(to, y + 20), Spot(from, y + 20)).map(move)
        return OcrWord(text, quad(x, x + text.length * 10), text.mapIndexed { i, c -> OcrSymbol(c.toString(), quad(x + i * 10, x + i * 10 + 10)) })
    }

    private fun line(text: String, x: Int, y: Int, move: (Spot) -> Spot = { it }): OcrLine {
        var at = x.toFloat()
        return OcrLine(text.split(' ').map { w -> word(w, at, y.toFloat(), move).also { at += (w.length + 1) * 10 } })
    }

    private fun read(vararg lines: OcrLine) = OcrLayout.pageText(lines.toList(), width, height)

    private fun column(name: String, x: Int, y: Int, count: Int, move: (Spot) -> Spot = { it }) = List(count) { line("$name riga ${it + 1} con altre parole", x, y + it * 30, move) }
    private fun text(name: String, count: Int) = List(count) { "$name riga ${it + 1} con altre parole" }

    @Test fun linesFromTopWithSpacesAndBreaks() {
        assertEquals("Città è già\npiù giù", read(line("più giù", 100, 200), line("Città è già", 100, 100)).text)
        assertEquals("", read().text)
        assertEquals("solo rumore si toglie", "Testo", read(line("Testo", 100, 100), line("—— ..", 100, 200)).text)
    }

    @Test fun boxesFollowTheLetters() {
        val page = read(line("Totale 12", 100, 140))
        val area = page.find("totale").single().single()
        assertEquals(0.10f, area.left, 0.0001f)
        assertEquals(0.16f, area.right, 0.0001f)
        assertEquals(0.10f, area.top, 0.0001f)
        assertEquals(160f / 1400, area.bottom, 0.0001f)
        assertEquals(page.text.length * 4, page.boxes.size)
        // lo spazio non ha riquadro
        assertTrue((24..27).all { page.boxes[it] == 0f })
    }

    @Test fun lettersWithoutTheirOwnCornersShareTheWord() {
        val quad = listOf(Spot(100f, 140f), Spot(200f, 140f), Spot(200f, 168f), Spot(100f, 168f))
        val page = read(OcrLine(listOf(OcrWord("caffè", quad))))
        assertEquals(0.16f, page.find("fe").single().single().left, 0.0001f)
        // i simboli che non corrispondono alla parola non contano
        assertEquals("caffè", read(OcrLine(listOf(OcrWord("caffè", quad, listOf(OcrSymbol("c", quad)))))).text)
    }

    @Test fun columnsOneAfterTheOther() {
        // righe sfalsate, un titolo sopra e una riga che attraversa tutto sotto
        val lines = listOf(line("Un titolo largo quanto tutta la pagina che sta sopra alle due colonne di testo", 100, 50)) +
            column("Destra", 550, 117, 5) + column("Sinistra", 100, 110, 7) +
            line("Una riga in fondo che attraversa tutta la pagina da una parte fino all'altra", 100, 400)
        val expected = listOf("Un titolo largo quanto tutta la pagina che sta sopra alle due colonne di testo") + text("Sinistra", 7) + text("Destra", 5) +
            "Una riga in fondo che attraversa tutta la pagina da una parte fino all'altra"
        assertEquals(expected.joinToString("\n"), read(*lines.shuffled(java.util.Random(1)).toTypedArray()).text)
    }

    @Test fun threeColumns() {
        val lines = column("C", 680, 100, 4) + column("A", 60, 100, 4) + column("B", 370, 100, 4)
        assertEquals((text("A", 4) + text("B", 4) + text("C", 4)).joinToString("\n"), read(*lines.toTypedArray()).text)
    }

    @Test fun whatIsOnlyOnTheRightAboveTheColumnsComesFirst() {
        val lines = listOf(line("Torino, 12 marzo 2031", 600, 40)) + column("Sinistra", 100, 110, 4) + column("Destra", 550, 110, 4)
        assertEquals((listOf("Torino, 12 marzo 2031") + text("Sinistra", 4) + text("Destra", 4)).joinToString("\n"), read(*lines.toTypedArray()).text)
    }

    @Test fun tablesByRow() {
        val rows = List(6) { i -> listOf(line("Voce numero ${i + 1} del preventivo", 100, 100 + i * 30), line("${i + 1}20,00 €", 800, 102 + i * 30)) }
        assertEquals(List(6) { "Voce numero ${it + 1} del preventivo ${it + 1}20,00 €" }.joinToString("\n"), read(*rows.flatten().toTypedArray()).text)
        // anche se il riconoscitore le ha date già unite
        val joined = List(6) { i -> OcrLine(line("Voce ${i + 1}", 100, 100 + i * 30).words + line("9,50", 800, 100 + i * 30).words) }
        assertEquals(List(6) { "Voce ${it + 1} 9,50" }.joinToString("\n"), read(*joined.toTypedArray()).text)
    }

    @Test fun crookedScan() {
        // 4 gradi: la fine di una riga scende sotto l'inizio di quella dopo
        val a = Math.toRadians(4.0)
        val turn = { p: Spot -> Spot((p.x * cos(a) - p.y * sin(a)).toFloat() + 80, (p.x * sin(a) + p.y * cos(a)).toFloat()) }
        val lines = List(6) { OcrLine(line("Descrizione ${it + 1}", 100, 100 + it * 30, turn).words + line("${it + 1},00", 850, 100 + it * 30, turn).words) }
        assertEquals(List(6) { "Descrizione ${it + 1} ${it + 1},00" }.joinToString("\n"), read(*lines.reversed().toTypedArray()).text)
        val columns = column("Sinistra", 100, 100, 5, turn) + column("Destra", 550, 100, 5, turn)
        assertEquals((text("Sinistra", 5) + text("Destra", 5)).joinToString("\n"), read(*columns.toTypedArray()).text)
    }

    @Test fun turnedPages() {
        // le due colonne lette da un foglio messo di traverso o capovolto: stesso testo, riquadri dove sta davvero
        val turns = listOf<(Spot) -> Spot>({ p -> Spot(1000 - p.y, p.x) }, { p -> Spot(1000 - p.x, 1000 - p.y) }, { p -> Spot(p.y, 1000 - p.x) })
        for (turn in turns) {
            val lines = column("Sinistra", 100, 100, 4, turn) + column("Destra", 550, 100, 4, turn)
            val page = OcrLayout.pageText(lines.reversed(), 1000, 1000)
            assertEquals((text("Sinistra", 4) + text("Destra", 4)).joinToString("\n"), page.text)
            val corners = listOf(turn(Spot(100f, 100f)), turn(Spot(180f, 120f)))
            val areas = page.find("Sinistra")[0]
            assertEquals(corners.minOf { it.x } / 1000, areas.minOf { it.left }, 0.0001f)
            assertEquals(corners.maxOf { it.x } / 1000, areas.maxOf { it.right }, 0.0001f)
            assertEquals(corners.minOf { it.y } / 1000, areas.minOf { it.top }, 0.0001f)
            assertEquals(corners.maxOf { it.y } / 1000, areas.maxOf { it.bottom }, 0.0001f)
        }
    }

    @Test fun aStampAcrossThePageComesLast() {
        val lines = listOf(line("PROT 77", 100, 100) { Spot(990 - it.y, it.x) }) + column("Testo", 100, 100, 3)
        assertEquals((text("Testo", 3) + "PROT 77").joinToString("\n"), read(*lines.toTypedArray()).text)
    }

    @Test fun boxesStayInsideThePage() {
        val page = read(line("Bordo", 970, 1390))
        assertTrue(page.boxes.all { it in 0f..1f })
    }

    @Test fun aCrowdedPageDoesNotTakeForever() {
        // tante parole corte, e tante righe lunghe che si alternano ad altre in mezzo: qui le fasce da provare sono di più
        val short = List(400) { row -> List(6) { line("parola", it * 160, row * 25) } }.flatten()
        val long = List(400) { row -> listOf(line("una riga lunga di testo numero $row", if (row % 2 == 0) 50 else 300, row * 25)) }.flatten()
        val start = System.nanoTime()
        assertEquals(400, OcrLayout.pageText(short, 1000, 10_000).text.lines().size)
        assertEquals(400, OcrLayout.pageText(long, 1000, 10_000).text.lines().size)
        assertTrue((System.nanoTime() - start) / 1e9 < 5)
    }
}
