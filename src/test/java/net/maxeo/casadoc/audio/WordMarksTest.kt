package net.maxeo.casadoc.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dove cadono le parole quando la voce si accelera da sé ([FastVoice]). */
class WordMarksTest {
    @Test fun `le velocità arrivano a cinque, e oltre quattro ci pensa l'app`() {
        assertEquals(listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f, 3.5f, 4f, 5f), AudioPlayer.SPEEDS)
        for (x in AudioPlayer.SPEEDS) {
            assertEquals(x, Stretch.engine(x) * Stretch.rest(x), 0.001f)
            assertEquals(x > 4, Stretch.rest(x) > 1)
        }
    }

    @Test fun `le frasi coprono tutto il testo e quelle corte stanno insieme`() {
        val text = "Sì. No. Forse domani. Questa invece è una frase abbastanza lunga da stare da sola. E questa è la seconda, lunga quasi altrettanto. Fine."
        val parts = WordMarks.split(text)
        assertEquals(text, parts.joinToString("") { text.substring(it) })
        assertEquals(2, parts.size)
        assertTrue(text.substring(parts[1]).startsWith("E questa"))
        assertEquals(listOf(0..3), WordMarks.split("Ciao"))
    }

    @Test fun `le parole si dividono il tempo in ordine, e quelle date dalla voce valgono solo se credibili`() {
        val text = "Una parola lunghissima, poi basta"
        val guessed = WordMarks.guess(text, 1000)
        assertEquals(listOf("Una", "parola", "lunghissima,", "poi", "basta"), guessed.map { text.substring(it.start, it.end) })
        assertEquals(0, guessed.first().frame)
        assertTrue(guessed.zipWithNext().all { (a, b) -> a.frame < b.frame } && guessed.last().frame < 1000)
        assertTrue(guessed[3].frame - guessed[2].frame > guessed[1].frame - guessed[0].frame)
        // la voce di Google scrivendo in un file le dà tutte all'inizio
        val all = List(5) { WordMark(it, it + 1, 140) }
        assertEquals(guessed.map { it.frame }, WordMarks.of(text, 1000, all).map { it.frame })
        val good = List(5) { WordMark(it, it + 1, it * 200) }
        assertSame(good, WordMarks.of(text, 1000, good))
    }
}
