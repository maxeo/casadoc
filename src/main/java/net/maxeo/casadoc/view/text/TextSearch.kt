package net.maxeo.casadoc.view.text

import net.maxeo.casadoc.view.SearchStep
import net.maxeo.casadoc.view.TextHit
import java.text.Normalizer
import java.util.regex.Pattern

/** La ricerca in un testo diviso in parti: una parte per volta, senza badare a maiuscole e accenti, come la ricerca del browser. */
internal object TextSearch {
    const val MAX_HITS = 10_000

    // un giro è breve: mentre si cerca la pagina deve poter chiedere le parti (PageServer risponde a una richiesta per volta)
    private const val STEP_CHARS = 10_000_000L
    private const val STEP_NANOS = 500_000_000L

    /**
     * Cerca da [from] in poi fra le [parts] parti. [texts] dà il testo di una parte come la mostra la pagina, se no riga e colonna non
     * tornano: tutto insieme, con le righe separate da a capo, o con [split] falso un pezzo per riga, che dentro può averne.
     * [now] è l'orologio, che le prove cambiano.
     */
    fun step(query: String, from: Int, parts: Int, split: Boolean = true, now: () -> Long = System::nanoTime, texts: (Int) -> List<String>): SearchStep {
        if (query.isEmpty() || from >= parts) return SearchStep(emptyList(), -1)
        val wanted = pattern(query)
        val hits = ArrayList<TextHit>()
        val until = now() + STEP_NANOS
        var part = from.coerceAtLeast(0)
        var done = 0L
        do {
            for ((index, raw) in texts(part).withIndex()) {
                done += raw.length + 1
                // la pagina i caratteri nulli non li tiene
                val text = if ('\u0000' in raw) raw.replace("\u0000", "") else raw
                val found = wanted.matcher(text)
                var line = index
                var start = 0
                while (found.find()) {
                    while (split) {
                        val end = text.indexOf('\n', start)
                        if (end < 0 || end >= found.start()) break
                        start = end + 1
                        line++
                    }
                    hits += TextHit(part, line, found.start() - start, found.end() - found.start())
                    if (hits.size == MAX_HITS) return SearchStep(hits, -1)
                }
            }
            part++
        } while (part < parts && done < STEP_CHARS && now() < until)
        return SearchStep(hits, if (part < parts) part else -1)
    }

    // gli accenti scritti come carattere a parte; non quelli del giapponese, che fanno un'altra lettera
    private const val MARKS = "\\u0300-\\u036f\\u1ab0-\\u1aff\\u1dc0-\\u1dff"
    private val MARK = Regex("[$MARKS]")

    // per ogni lettera latina o greca senza segni, quelle che li hanno già uniti
    private val accented: Map<Char, String> by lazy {
        (('\u00c0'..'\u024f') + ('\u0370'..'\u0451') + ('\u1e00'..'\u1fff')).filter { bare(it) != it }
            .groupBy { bare(it).lowercaseChar() }.mapValues { it.value.joinToString("") }
    }

    /** La lettera senza accenti; il carattere com'è se non ne ha, o se toglierli ne farebbe un'altra lettera (й). */
    private fun bare(c: Char): Char {
        if (c == 'ё') return 'е'
        if (c == 'Ё') return 'Е'
        if (c < '\u00c0') return c
        val parts = Normalizer.normalize(c.toString(), Normalizer.Form.NFD)
        return if (parts.length > 1 && latinOrGreek(parts[0]) && parts.drop(1).all { MARK.matches(it.toString()) }) parts[0] else c
    }

    private fun latinOrGreek(c: Char) = c.isLetter() && (c < '\u0250' || c in '\u0370'..'\u03ff')

    /**
     * La parola cercata come espressione regolare: ogni lettera vale anche accentata, unita o seguita dai segni. Il testo resta com'è,
     * e con lui righe, colonne e lunghezze; e il confronto lo fa il telefono in codice suo, molto più svelto che un carattere per volta.
     */
    private fun pattern(query: String): Pattern {
        val out = StringBuilder()
        val literal = StringBuilder()
        var letter = false
        fun flush() {
            if (literal.isNotEmpty()) out.append(Regex.escape(literal.toString()))
            literal.clear()
        }
        for (c in query) {
            // l'accento staccato nella parola cercata lo copre già la lettera
            if (letter && MARK.matches(c.toString())) continue
            val base = bare(c)
            letter = latinOrGreek(base) || base == 'е' || base == 'Е'
            if (!letter) {
                literal.append(c)
                continue
            }
            flush()
            out.append('[').append(base).append(accented[base.lowercaseChar()].orEmpty()).append("][").append(MARKS).append("]*")
        }
        flush()
        return Regex(out.toString(), RegexOption.IGNORE_CASE).toPattern()
    }
}
