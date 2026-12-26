package net.maxeo.casadoc.books

import net.maxeo.casadoc.audio.Paragraph
import net.maxeo.casadoc.audio.Place
import net.maxeo.casadoc.view.book.Markup
import net.maxeo.casadoc.view.book.Tag
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonException
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject

/** Un capitolo come lo legge la voce del telefono ([paragraphs]) e come lo conta la pagina ([letters]), coi paragrafi ritrovati nel testo. */
class ChapterText(val letters: Letters, val paragraphs: List<Paragraph>) {
    private val aligned: List<Aligned> = Aligner(letters).findAll(paragraphs.filter { !it.silent }.map { it.text }).iterator()
        .let { found -> paragraphs.map { p -> if (p.silent) Aligned(IntArray(0)) else found.next() } }

    /** Se almeno un paragrafo si è ritrovato, o non c'era niente da ritrovare. */
    val placed get() = paragraphs.all { it.silent } || aligned.any { it.found > 0 }

    /** La lettera del carattere [place], o la prima ritrovata dopo nello stesso paragrafo; null se il paragrafo non si è ritrovato. */
    fun letterOf(place: Place): Int? {
        val a = aligned.getOrNull(place.paragraph) ?: return null
        val text = paragraphs[place.paragraph].text
        for (i in place.offset.coerceAtLeast(0) until text.length) if (a[i] >= 0) return a[i]
        return a.last.takeIf { it >= 0 }
    }

    /** Il punto da dire per la lettera [letter]: il carattere di un paragrafo che ci sta o, se cade fra due, l'inizio di quello dopo. */
    fun placeOf(letter: Int): Place? {
        var after: Place? = null
        for ((i, a) in aligned.withIndex()) {
            if (paragraphs[i].silent || a.found == 0) continue
            if (letter in a.first..a.last) return a.offsetOf(letter)?.let { Place(i, it) }
            if (a.first > letter) {
                after = Place(i, 0)
                break
            }
        }
        return after ?: aligned.indices.lastOrNull { !paragraphs[it].silent && aligned[it].found > 0 }?.let { Place(it, 0) }
    }

    /** Le parole della frase di [place], per i segnalibri messi ascoltando. */
    fun sentenceText(place: Place): String {
        val p = paragraphs.getOrNull(place.paragraph) ?: return ""
        val i = p.sentences.indexOfLast { it <= place.offset }.coerceAtLeast(0)
        return p.text.substring(p.sentences.getOrElse(i) { 0 }.coerceIn(0, p.text.length), p.sentences.getOrElse(i + 1) { p.text.length }.coerceIn(0, p.text.length))
    }

    /** Le lettere della frase in cui sta [place]. */
    fun sentence(place: Place): IntRange? {
        val p = paragraphs.getOrNull(place.paragraph) ?: return null
        val starts = p.sentences
        val i = starts.indexOfLast { it <= place.offset }.coerceAtLeast(0)
        val from = starts.getOrElse(i) { 0 }
        val to = starts.getOrElse(i + 1) { p.text.length }
        return aligned[place.paragraph].range(from, to)
    }

    /** Le lettere dei caratteri [chars] del paragrafo [paragraph]. */
    fun range(paragraph: Int, chars: IntRange): IntRange? = aligned.getOrNull(paragraph)?.range(chars.first, chars.last + 1)

    /** Le lettere di tutto il paragrafo [paragraph]. */
    fun range(paragraph: Int): IntRange? = aligned.getOrNull(paragraph)?.takeIf { it.found > 0 }?.let { it.first..it.last }

    /** L'inizio della frase in cui cade [letter]. */
    fun sentenceAt(letter: Int): Place? {
        val at = placeOf(letter) ?: return null
        val starts = paragraphs[at.paragraph].sentences
        return Place(at.paragraph, starts.lastOrNull { it <= at.offset } ?: 0)
    }

    fun fraction(letter: Int) = Fractions.of(letter, letters.count)

    fun letter(fraction: Double) = Fractions.letter(fraction, letters.count)
}

/** Da una lettera a quanto è passato di un capitolo, e ritorno: senza perdere la lettera per strada. */
object Fractions {
    fun of(letter: Int, count: Int) = if (count <= 0) 0.0 else ((letter.coerceIn(0, count - 1) + 0.5) / count).coerceIn(0.0, 1.0)

    fun letter(fraction: Double, count: Int) = if (count <= 0) 0 else (fraction * count).toInt().coerceIn(0, count - 1)
}

/**
 * I punti salvati dalla versione di prima, da portare nel segno unico. La pagina ricordava capitolo, capoverso e quanto se n'era
 * passato (`{part, block, at}`, book.js); la voce del telefono capitolo, paragrafo e carattere.
 */
object LegacyPlaces {
    /**
     * Dai due punti di prima, quello della pagina e quello della voce, il segno unico e un segnalibro: vince la pagina, e la voce,
     * se era altrove, resta come segnalibro per non perderla.
     */
    fun merge(page: BookPlace?, voice: BookPlace?): Pair<BookPlace?, BookPlace?> = when {
        page == null -> voice to null
        voice == null || voice.chapter == page.chapter && kotlin.math.abs(voice.at - page.at) < NEAR -> page to null
        else -> page to voice
    }

    private const val NEAR = 0.02

    private val BLOCKS = setOf("p", "h1", "h2", "h3", "h4", "h5", "h6", "li", "dt", "dd", "pre", "tr", "img", "hr")
    private val VOID = setOf("img", "hr", "br")

    /** Le lettere dei capoversi come li contava book.js: gli elementi di [BLOCKS] che non contengono il successivo. */
    fun blocks(html: String): List<IntRange> {
        class Open(val name: String, val index: Int)
        val starts = ArrayList<Int>()
        val ends = ArrayList<Int>()
        val leaf = ArrayList<Boolean>()
        val stack = ArrayList<Open>()
        var letters = 0
        Markup.read(html, object : Markup.Handler {
            override fun open(tag: Tag) {
                if (tag.name !in BLOCKS) {
                    if (tag.name !in VOID && !tag.empty) stack += Open(tag.name, -1)
                    return
                }
                // quello prima lo contiene se è ancora aperto
                val previous = starts.lastIndex
                if (previous >= 0 && stack.any { it.index == previous }) leaf[previous] = false
                starts += letters
                ends += letters
                leaf += true
                if (tag.name !in VOID && !tag.empty) stack += Open(tag.name, starts.lastIndex)
            }

            override fun close(name: String, start: Int) {
                val at = stack.indexOfLast { it.name == name }
                if (at < 0) return
                while (stack.size > at) stack.removeAt(stack.lastIndex).index.takeIf { it >= 0 }?.let { ends[it] = letters }
            }

            override fun text(s: String) {
                for (c in s) if (!Letters.isSpace(c)) letters++
            }
        })
        return starts.indices.filter { leaf[it] }.map { starts[it]..ends[it] }
    }

    /** Il punto della pagina di prima; [html] dà l'HTML del capitolo. Null se non si capisce. */
    fun fromPage(json: String, html: (Int) -> String?): BookPlace? {
        val o = try {
            Json.parse(json) as? JsonObject
        } catch (e: JsonException) {
            null
        } ?: return null
        fun number(name: String) = (o[name] as? JsonNumber)?.let { runCatching { it.double }.getOrNull() }?.takeIf { it.isFinite() }
        val part = number("part")?.toInt()?.takeIf { it >= 0 } ?: return null
        val block = number("block")?.toInt()?.coerceAtLeast(0) ?: 0
        val at = number("at")?.coerceIn(0.0, 1.0) ?: 0.0
        val text = html(part) ?: return null
        val count = Letters.of(text).count
        val range = blocks(text).getOrNull(block)
        val letter = if (range == null) 0 else range.first + ((range.last - range.first) * at).toInt()
        return BookPlace(part, if (letter == 0) 0.0 else Fractions.of(letter, count))
    }
}
