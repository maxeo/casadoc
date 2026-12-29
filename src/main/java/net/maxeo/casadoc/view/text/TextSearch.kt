package net.maxeo.casadoc.view.text

import net.maxeo.casadoc.view.SearchStep
import net.maxeo.casadoc.view.TextHit

/** La ricerca in un testo diviso in parti: una parte per volta, senza badare alle maiuscole, come la ricerca del browser. */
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
        // l'espressione regolare la esegue il telefono in codice suo: confrontare da sé un carattere per volta è molto più lento
        val wanted = Regex(Regex.escape(query), RegexOption.IGNORE_CASE).toPattern()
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
}
