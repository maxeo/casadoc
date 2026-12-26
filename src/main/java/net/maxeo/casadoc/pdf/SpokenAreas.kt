package net.maxeo.casadoc.pdf

import net.maxeo.casadoc.audio.Paragraph
import net.maxeo.casadoc.audio.Place
import net.maxeo.casadoc.books.ChapterText
import net.maxeo.casadoc.books.Letters

/** Dove sta sulle pagine di un PDF quello che si legge: i paragrafi si ritrovano nel testo di ogni pagina come nei capitoli di un libro. */
class SpokenAreas(private val text: PdfText, private val paragraphs: List<Paragraph>) {
    /** Una pagina coi suoi paragrafi, che nel testo intero cominciano da [first]; [at] dice il carattere di ogni lettera. */
    private class Page(val text: PageText, val first: Int, val spoken: ChapterText, val at: IntArray)

    private val firsts = HashMap<Int, Int>().apply { paragraphs.forEachIndexed { i, p -> putIfAbsent(p.page, i) } }
    private val pages = HashMap<Int, Page?>()

    /** Se il testo ha le sue posizioni: senza, sulla pagina non si può segnare. */
    val placed = text.pages.any { it.placed }

    @Synchronized private fun page(index: Int): Page? = pages.getOrPut(index) {
        val from = firsts[index] ?: return@getOrPut null
        val own = text.pages.getOrNull(index)?.takeIf { it.placed } ?: return@getOrPut null
        Page(own, from, ChapterText(Letters.plain(own.text), paragraphs.subList(from, paragraphs.size).takeWhile { it.page == index }),
            own.text.indices.filter { !Letters.isSpace(own.text[it]) }.toIntArray())
    }

    /** I rettangoli del paragrafo [paragraph], uno per riga, o dei soli caratteri [chars]; vuoto se non si è ritrovato. */
    fun of(paragraph: Int, chars: IntRange? = null): List<Area> {
        val page = page(paragraphs.getOrNull(paragraph)?.page ?: return emptyList()) ?: return emptyList()
        val i = paragraph - page.first
        val letters = (if (chars == null) page.spoken.range(i) else page.spoken.range(i, chars)) ?: return emptyList()
        return page.text.areas(page.at[letters.first], page.at[letters.last] + 1)
    }

    /** La frase toccata al punto [x], [y] della pagina [index], in parti della pagina; null se lì non c'è un paragrafo. */
    fun at(index: Int, x: Float, y: Float): Place? {
        val page = page(index) ?: return null
        var best = -1
        var near = NEAR
        for ((letter, i) in page.at.withIndex()) {
            val b = page.text.boxes
            if (b[i * 4 + 2] <= b[i * 4]) continue
            val dx = maxOf(b[i * 4] - x, x - b[i * 4 + 2], 0f)
            val dy = maxOf(b[i * 4 + 1] - y, y - b[i * 4 + 3], 0f)
            val far = maxOf(dx, dy)
            if (far < near) {
                near = far
                best = letter
            }
        }
        if (best < 0) return null
        return page.spoken.sentenceAt(best)?.let { Place(it.paragraph + page.first, it.offset) }
    }

    /** Il primo paragrafo della pagina [index] che comincia da [y] in giù; se non ce n'è, quello che ci arriva. */
    fun below(index: Int, y: Float): Place? {
        val page = page(index) ?: return null
        val own = page.spoken.paragraphs.indices.filter { !page.spoken.paragraphs[it].silent }.mapNotNull { i -> of(page.first + i).takeIf { it.isNotEmpty() }?.let { i to it } }
        val found = own.firstOrNull { (_, areas) -> areas.first().top >= y } ?: own.lastOrNull { (_, areas) -> areas.last().bottom >= y } ?: return null
        return Place(page.first + found.first)
    }

    private companion object {
        /** Fin quanto lontano dal testo vale un tocco, in parti della pagina. */
        const val NEAR = 0.03f
    }
}
