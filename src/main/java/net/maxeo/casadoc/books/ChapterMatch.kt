package net.maxeo.casadoc.books

import java.text.Normalizer

/** Un capitolo del libro per l'abbinamento: il titolo e quanti caratteri ha. */
class TextChapter(val title: String, val size: Long)

/** Una parte dell'audiolibro: un capitolo del `.m4b` o un file; [seconds] quanto dura. */
class AudioPart(val title: String, val seconds: Double)

/** Per ogni parte dell'audio il capitolo del libro (-1 nessuno); [sure] se torna da solo, altrimenti va mostrato a chi legge. */
class Matching(val chapters: List<Int>, val sure: Boolean)

/**
 * Abbina le parti di un audiolibro ai capitoli del libro. Copertina, indice, note e simili non sono capitoli letti: si lasciano fuori,
 * e così anche le parti dell'audio che li annunciano (crediti, presentazione). Se dopo restano tanti capitoli quante parti, vanno in
 * ordine; altrimenti si guardano numeri e titoli. Se non torna si propone un abbinamento in ordine, da correggere.
 */
object ChapterMatch {
    private val NOT_READ = Regex(
        "^(cover|copertina|couverture|cubierta|portada|umschlag|title ?page|frontespizio|titelseite|contents|table of contents|toc|indice|sommario|" +
            "inhalt|inhaltsverzeichnis|table des matieres|sommaire|notes?|note dell.?autore|anmerkungen|copyright|colophon|colofone|impressum|" +
            "credits|crediti|opening credits|closing credits|end credits|about the author|l.?autore|dedica|dedication|ringraziamenti|acknowledg(e)?ments)$",
    )
    private val ROMAN = Regex("^[ivxlcdm]+$")

    fun match(text: List<TextChapter>, audio: List<AudioPart>): Matching {
        val read = text.indices.filter { reads(text[it], text) }
        val heard = audio.indices.filter { !NOT_READ.matches(clean(audio[it].title)) }
        val out = MutableList(audio.size) { -1 }
        if (read.isEmpty() || heard.isEmpty()) return Matching(out, false)
        if (read.size == heard.size) {
            heard.forEachIndexed { i, a -> out[a] = read[i] }
            return Matching(out, true)
        }
        // per numero o titolo, sempre in avanti
        var from = 0
        var all = true
        for (a in heard) {
            val wanted = audio[a].title
            val found = (from until read.size).firstOrNull { same(text[read[it]].title, wanted) }
            if (found == null) all = false else {
                out[a] = read[found]
                from = found + 1
            }
        }
        if (all) return Matching(out, true)
        // una proposta: le parti spalmate sui capitoli in ordine
        heard.forEachIndexed { i, a -> out[a] = read[(i.toLong() * read.size / heard.size).toInt()] }
        return Matching(out, false)
    }

    /** Un capitolo che si legge: né troppo corto né con un titolo da copertina, indice o note. */
    fun reads(c: TextChapter, all: List<TextChapter>): Boolean {
        if (NOT_READ.matches(clean(c.title))) return false
        val longest = all.maxOfOrNull { it.size } ?: 0
        return c.size >= minOf(MIN_SIZE, longest / 4)
    }

    // stesso numero, o stesso titolo senza il numero davanti
    private fun same(a: String, b: String): Boolean {
        val x = clean(a)
        val y = clean(b)
        if (x.isEmpty() || y.isEmpty()) return false
        if (x == y) return true
        val n = number(x)
        val m = number(y)
        if (n != null && m != null) return n == m
        val bare = x.replace(LEADING, "").trim()
        return bare.length >= 4 && bare == y.replace(LEADING, "").trim()
    }

    private const val WORD = "(?:chapter|capitolo|chapitre|capitulo|kapitel|part|parte|teil|book|libro)"
    private val LEADING = Regex("^(?:$WORD\\s+(?:\\d{1,4}|[ivxlcdm]{1,7})|\\d{1,4}|[ivxlcdm]{1,7}(?=[.):-]))[.):\\s-]*")
    private val NUMBERED = Regex("^(?:$WORD\\s+(\\d{1,4}|[ivxlcdm]{1,7})|(\\d{1,4})|([ivxlcdm]{1,7})(?:[.):-]|$))")
    private val DIGITS = Regex("(?:^|\\s)(\\d{1,4})(?:\\s|$|[.):-])")

    /** Il numero del capitolo nel titolo: in cifre, o romano all'inizio o dopo «capitolo». */
    fun number(title: String): Int? {
        val t = clean(title)
        NUMBERED.find(t)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.let { w -> (w.toIntOrNull() ?: roman(w))?.let { return it } }
        return DIGITS.find(t)?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun roman(s: String): Int? {
        if (!ROMAN.matches(s)) return null
        val v = mapOf('i' to 1, 'v' to 5, 'x' to 10, 'l' to 50, 'c' to 100, 'd' to 500, 'm' to 1000)
        var total = 0
        for (i in s.indices) {
            val a = v.getValue(s[i])
            total += if (i + 1 < s.length && a < v.getValue(s[i + 1])) -a else a
        }
        return total.takeIf { it > 0 }
    }

    fun clean(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")
        .replace(Regex("[^\\p{L}\\p{N}.):'-]+"), " ").trim()

    private const val MIN_SIZE = 600L
}
