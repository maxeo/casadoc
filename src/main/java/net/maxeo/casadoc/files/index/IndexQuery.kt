package net.maxeo.casadoc.files.index

import net.maxeo.casadoc.format.isWide
import net.maxeo.casadoc.library.Search
import java.text.Normalizer

/** Il testo intorno a quello che si è trovato, con le parti da evidenziare. */
class Snippet(val text: String, val marks: List<IntRange>)

/** Da quello che si scrive nella ricerca a una domanda per l'indice, e ritorno. */
object IndexQuery {
    /**
     * La domanda come la vuole FTS4: ogni parola fra virgolette, da cercare dall'inizio; quello che un segno unisce («l'albero», «3.14»)
     * resta in fila. Dentro ci vanno solo lettere e cifre, quindi niente di quello che si scrive può valere come comando. Null se non c'è
     * abbastanza da cercare: una lettera sola la contengono quasi tutti i file.
     */
    fun match(query: String): String? = words(query).mapNotNull { word ->
        val parts = parts(word)
        when {
            parts.isEmpty() || parts.size == 1 && parts[0].length == 1 && !parts[0][0].isDigit() && !parts[0][0].isWide -> null
            // una cifra sola: quella, non tutti i numeri che cominciano così
            parts.last().length == 1 -> parts.joinToString(" ", "\"", "\"")
            else -> parts.joinToString(" ", "\"", "*\"")
        }
    }.distinct().take(MAX_WORDS).ifEmpty { null }?.joinToString(" ")

    /**
     * Il testo come lo vuole l'indice: per FTS4 una fila di segni cinesi, giapponesi o coreani è una parola sola, e quello che sta in mezzo non si
     * troverebbe. Fra l'uno e l'altro va uno spazio largo zero, che [snippet] toglie; [match] chiede gli stessi segni in fila.
     */
    fun apart(text: String): String = buildString(text.length) {
        for (c in text) {
            if (isNotEmpty() && (c.isWide || last().isWide) && c.isLetterOrDigit() && last().isLetterOrDigit()) append(BREAK)
            append(c)
        }
    }

    /** Che cosa cercare nel visore di un file trovato: tutta la domanda se nel testo è scritta così, se no la sua parola più lunga. */
    fun forViewer(query: String, snippet: Snippet): String {
        val whole = words(query).joinToString(" ")
        return if (Search.fold(whole) in Search.fold(snippet.text)) whole else words(query).maxBy { it.length }
    }

    /** Legge quello che dà `snippet()`, coi segni [OPEN] e [CLOSE] attorno alle parole trovate. */
    fun snippet(raw: String): Snippet {
        val text = StringBuilder()
        val marks = ArrayList<IntRange>()
        var from = -1
        for (c in raw) when (c) {
            OPEN -> from = text.length
            CLOSE -> {
                // segni in fila sono un pezzo solo
                if (from in 0 until text.length) marks += (if (marks.lastOrNull()?.last == from - 1) marks.removeAt(marks.size - 1).first else from) until text.length
                from = -1
            }
            BREAK -> Unit
            else -> text.append(c)
        }
        return Snippet(text.toString(), marks)
    }

    // composto, come lo scrivono quasi tutti i file: «e» e il suo accento staccato sono una lettera
    private fun words(query: String) = Normalizer.normalize(query.take(MAX_LENGTH), Normalizer.Form.NFC).split(SPACES).filter { it.isNotEmpty() }

    private fun parts(word: String): List<String> {
        val out = ArrayList<String>()
        val part = StringBuilder()
        for (c in word.codePoints().toArray()) {
            val letter = Character.isLetterOrDigit(c)
            if (part.isNotEmpty() && (!letter || part.last().isWide || c < 0x10000 && c.toChar().isWide)) {
                out += part.toString()
                part.clear()
            }
            if (letter) part.appendCodePoint(c)
        }
        if (part.isNotEmpty()) out += part.toString()
        return out
    }

    private val SPACES = Regex("[\\s\\u00a0]+")
    private const val MAX_WORDS = 12
    private const val MAX_LENGTH = 300

    // l'indice non li contiene mai: IndexText toglie i caratteri di controllo
    const val OPEN = '\u0001'
    const val CLOSE = '\u0002'
    private const val BREAK = '\u200b'
}
