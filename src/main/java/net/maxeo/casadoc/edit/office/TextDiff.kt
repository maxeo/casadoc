package net.maxeo.casadoc.edit.office

/** Da [from] a [to] del testo vecchio c'è adesso [text]. */
class Hunk(val from: Int, val to: Int, val text: String)

/** Che cosa è cambiato fra due testi, parola per parola e poi al carattere: quello che non è cambiato resta al suo posto. */
object TextDiff {
    private const val MAX_TABLE = 4_000_000L

    fun between(old: String, new: String): List<Hunk> {
        if (old == new) return emptyList()
        val a = words(old)
        val b = words(new)
        var head = 0
        while (head < a.size && head < b.size && a[head] == b[head]) head++
        var tail = 0
        while (tail < a.size - head && tail < b.size - head && a[a.lastIndex - tail] == b[b.lastIndex - tail]) tail++
        val out = ArrayList<Hunk>()
        var at = a.subList(0, head).sumOf { it.length }
        fun add(removed: List<String>, added: List<String>) {
            val before = removed.joinToString("")
            if (removed.isNotEmpty() || added.isNotEmpty()) out += trimmed(at, before, added.joinToString(""))
            at += before.length
        }
        val x = a.subList(head, a.size - tail)
        val y = b.subList(head, b.size - tail)
        if (x.isEmpty() || y.isEmpty() || (x.size + 1L) * (y.size + 1L) > MAX_TABLE) add(x, y)
        else {
            // la sottosequenza comune più lunga: common[i][j] è quanta ce n'è da x[i] e y[j] in poi
            val width = y.size + 1
            val common = IntArray((x.size + 1) * width)
            for (i in x.indices.reversed()) for (j in y.indices.reversed())
                common[i * width + j] = if (x[i] == y[j]) common[(i + 1) * width + j + 1] + 1 else maxOf(common[(i + 1) * width + j], common[i * width + j + 1])
            var i = 0
            var j = 0
            var (fromI, fromJ) = 0 to 0
            while (i < x.size && j < y.size) when {
                x[i] == y[j] -> {
                    add(x.subList(fromI, i), y.subList(fromJ, j))
                    at += x[i].length
                    fromI = ++i
                    fromJ = ++j
                }
                common[(i + 1) * width + j] >= common[i * width + j + 1] -> i++
                else -> j++
            }
            add(x.subList(fromI, x.size), y.subList(fromJ, y.size))
        }
        return out
    }

    // dentro una parola cambiata, solo le lettere cambiate; mai a metà di un carattere scritto con due
    private fun trimmed(at: Int, old: String, new: String): Hunk {
        var head = old.commonPrefixWith(new).length
        if (head > 0 && old[head - 1].isHighSurrogate()) head--
        var tail = old.substring(head).commonSuffixWith(new.substring(head)).length
        if (tail > 0 && old[old.length - tail].isLowSurrogate()) tail--
        return Hunk(at + head, at + old.length - tail, new.substring(head, new.length - tail))
    }

    // parole intere, e ogni altro segno da solo: così anche il cinese e il giapponese, che non hanno spazi
    private fun words(text: String): List<String> {
        val out = ArrayList<String>()
        var from = 0
        while (from < text.length) {
            var to = from + Character.charCount(text.codePointAt(from))
            if (inWord(text.codePointAt(from))) while (to < text.length && inWord(text.codePointAt(to))) to += Character.charCount(text.codePointAt(to))
            out += text.substring(from, to)
            from = to
        }
        return out
    }

    private fun inWord(c: Int): Boolean = Character.isLetterOrDigit(c) && !Character.isIdeographic(c) &&
        Character.UnicodeScript.of(c).let { it != Character.UnicodeScript.HIRAGANA && it != Character.UnicodeScript.KATAKANA && it != Character.UnicodeScript.THAI }
}
