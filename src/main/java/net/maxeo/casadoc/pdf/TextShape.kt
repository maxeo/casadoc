package net.maxeo.casadoc.pdf

import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import java.lang.Character.UnicodeScript
import java.text.BreakIterator
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** La forma di una lettera: [width] in millesimi dell'altezza, [drawing] le istruzioni di un carattere Type 3. */
class Glyph(val width: Int, val drawing: String)

/** Il testo che si scrive nei PDF: come si divide fra Helvetica e i caratteri del telefono, e quanto spazio prende. */
object TextShape {
    const val LINE = 1.2f
    const val BASELINE = 0.95f

    /** Un pezzo di riga scritto tutto in Helvetica ([latin]) o tutto coi caratteri del telefono. */
    class Run(val latin: Boolean, val letters: List<String>, val language: Locale?)

    fun runs(line: String): List<Run> {
        val language = language(line)
        val out = ArrayList<Pair<Boolean, MutableList<String>>>()
        for (letter in letters(line)) {
            val plain = latin(letter)
            if (out.isEmpty() || out.last().first != (plain != null)) out += (plain != null) to ArrayList()
            out.last().second += plain ?: letter
        }
        return out.map { (latin, all) -> Run(latin, all, language) }
    }

    /** Come si vedono: una lettera coi suoi accenti è una sola. */
    fun letters(text: String): List<String> {
        val at = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(text) }
        return generateSequence(at.next().takeIf { it > 0 } ?: return emptyList()) { at.next().takeIf { n -> n != BreakIterator.DONE } }.toList().let { ends ->
            ends.mapIndexed { i, end -> text.substring(if (i == 0) 0 else ends[i - 1], end) }
        }
    }

    // kana e hangul dicono la lingua di tutta la riga; i soli ideogrammi no, e decide il telefono
    fun language(text: String): Locale? {
        for (c in text) when (UnicodeScript.of(c.code)) {
            UnicodeScript.HIRAGANA, UnicodeScript.KATAKANA -> return Locale.JAPAN
            UnicodeScript.HANGUL -> return Locale.KOREA
            else -> Unit
        }
        return null
    }

    private val known = ConcurrentHashMap<String, String>()

    /** [letter] come la scrive Helvetica, o null se non la ha. */
    private fun latin(letter: String): String? = known.getOrPut(letter) {
        val whole = if (letter.length > 1) Normalizer.normalize(letter, Normalizer.Form.NFC) else letter
        if (runCatching { PDType1Font.HELVETICA.getStringWidth(whole) }.isSuccess) whole else ""
    }.ifEmpty { null }

    fun latinWidth(letters: List<String>) = PDType1Font.HELVETICA.getStringWidth(letters.joinToString("")) / 1000

    /** Quanto è larga una riga, in altezze del carattere. */
    fun width(line: String): Float = runs(line).sumOf { run ->
        if (run.latin) latinWidth(run.letters).toDouble() else run.letters.sumOf { (PhoneLetters.glyph(it, run.language)?.width ?: 0) / 1000.0 }
    }.toFloat()

    fun measure(text: String) = text.lines().let { l -> Spot(maxOf(0.3f, l.maxOf(::width)), l.size * LINE) }

    /** Il primo segno che non si riesce a scrivere: un'emoji, che è una figura a colori, o una scrittura in cui le lettere si legano fra loro. */
    fun unwritable(text: String): String? = text.lines().firstNotNullOfOrNull { line ->
        val language = language(line)
        letters(line).firstOrNull { !writable(it, language) }
    }

    fun writable(letter: String, language: Locale? = null) = latin(letter) != null || PhoneLetters.glyph(letter, language) != null

    /** Se c'è qualcosa che Helvetica non sa scrivere. */
    fun isForeign(text: String) = letters(text).any { latin(it) == null && it.isNotBlank() }
}
