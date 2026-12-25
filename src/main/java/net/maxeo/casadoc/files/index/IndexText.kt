package net.maxeo.casadoc.files.index

/** Un testo come lo si conserva: una riga sola, senza caratteri che non si vedono e senza dati scritti come lettere (le immagini dentro un HTML o un JSON). */
class IndexText(private val limit: Int = FileTexts.LIMIT) {
    private val out = StringBuilder()

    // da dove comincia la parola in corso, se è fatta solo di lettere e cifre inglesi
    private var word = 0

    /** Aggiunge [s] staccato da quello che c'è; falso se non ci sta altro. */
    fun add(s: String): Boolean {
        space()
        for (c in s) {
            if (out.length >= limit) return false
            when {
                c in '0'..'9' || c in 'a'..'z' || c in 'A'..'Z' || c == '+' || c == '/' -> {
                    out.append(c)
                    if (out.length - word > LONGEST) out.setLength(word)
                }
                // i trattini di fine riga e gli spazi larghi zero stanno in mezzo alle parole
                c in INVISIBLE -> Unit
                c <= ' ' || c.isWhitespace() || c.isISOControl() || c == '\u00a0' -> space()
                else -> {
                    out.append(c)
                    word = out.length
                }
            }
        }
        return out.length < limit
    }

    private fun space() {
        if (out.isNotEmpty() && out.last() != ' ') out.append(' ')
        word = out.length
    }

    override fun toString() = out.trim().toString()

    companion object {
        private const val LONGEST = 200
        private const val INVISIBLE = "\u00ad\u200b\u200c\u200e\u200f\u2060\ufeff"

        fun clean(s: String) = IndexText().apply { add(s) }.toString()
    }
}
