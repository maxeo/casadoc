package net.maxeo.casadoc.view.rtf

/** La tabella dei colori: il testo la indica per numero. */
internal class RtfColors {
    private val all = ArrayList<String?>()
    private var color = 0
    private var written = false

    /** Il colore numero [index] in CSS; null se è quello automatico. */
    operator fun get(index: Int): String? = all.getOrNull(index)

    fun word(word: String, value: Int) {
        val shift = when (word) {
            "red" -> 16
            "green" -> 8
            "blue" -> 0
            else -> return
        }
        color = color and (0xFF shl shift).inv() or (value and 0xFF shl shift)
        written = true
    }

    /** Ogni punto e virgola chiude un colore; se prima non c'è niente è quello automatico. */
    fun text(s: String) {
        for (c in s) if (c == ';') {
            if (all.size < MAX) all += if (written) "#%06x".format(color) else null
            color = 0
            written = false
        }
    }

    private companion object {
        const val MAX = 10_000
    }
}
