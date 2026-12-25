package net.maxeo.casadoc.view.word.model

/** Un livello di un elenco: [text] è il testo del numero, con `%1`…`%9` al posto dei numeri dei livelli. */
class NumberLevel(val start: Int, val format: String, val text: String, val font: String? = null)

/** I contatori di un elenco, che avanzano man mano che si leggono i paragrafi. */
class Numbering(private val levels: List<NumberLevel?>) {
    private val count = IntArray(LEVELS)
    private val used = BooleanArray(LEVELS)

    /** Avanza il livello [at], da 0, e dà il testo da mettere davanti al paragrafo. [start] è il valore da cui riparte, [restart] lo impone. */
    fun next(at: Int, start: Int? = null, restart: Boolean = false): String {
        val level = levels.getOrNull(at) ?: return ""
        count[at] = if (!used[at] || restart) start ?: level.start else count[at] + 1
        used[at] = true
        used.fill(false, at + 1)
        if (level.format == "none") return ""
        if (level.format == "bullet") return Symbols.bullet(level.text, level.font)
        return PLACEHOLDER.replace(level.text) { m ->
            val i = m.groupValues[1].toInt() - 1
            val of = levels.getOrNull(i) ?: level
            Lists.number(if (used[i]) count[i] else of.start, of.format)
        }
    }

    companion object {
        const val LEVELS = 9
        private val PLACEHOLDER = Regex("%([1-9])")
    }
}
