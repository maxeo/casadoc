package net.maxeo.casadoc.pdf.tools

/** Le pagine scritte come «1-3, 7»; dentro si contano da 0. */
object PageRanges {
    private val PIECE = Regex("""(\d{1,6})(?:\s*[-–—]\s*(\d{1,6}))?""")

    /** Le pagine di [text], in ordine e una volta sola; null se non si capisce o se ne nomina una che non c'è. */
    fun parse(text: String, count: Int): List<Int>? {
        val pages = sortedSetOf<Int>()
        for (piece in text.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }) {
            val found = PIECE.matchEntire(piece) ?: return null
            val from = found.groupValues[1].toInt()
            val to = found.groupValues[2].ifEmpty { "$from" }.toInt()
            if (from < 1 || to < from || to > count) return null
            for (p in from..to) pages += p - 1
        }
        return pages.toList()
    }

    /** Il contrario di [parse]: [pages] devono essere in ordine. */
    fun format(pages: List<Int>): String {
        val runs = ArrayList<IntArray>()
        for (p in pages) if (runs.isNotEmpty() && runs.last()[1] == p - 1) runs.last()[1] = p else runs += intArrayOf(p, p)
        return runs.joinToString(", ") { (a, b) -> if (a == b) "${a + 1}" else "${a + 1}-${b + 1}" }
    }

    /** [count] pagine a gruppi di [size]. */
    fun every(size: Int, count: Int): List<List<Int>> = (0 until count).chunked(size.coerceAtLeast(1))
}
