package net.maxeo.casadoc.audio

import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.isUnspaced
import net.maxeo.casadoc.l10n.tr

/** Un paragrafo della pagina [page], da 0. [silent]: si mostra ma non si legge (intestazioni, numeri di pagina). [sentences]: dove cominciano le frasi. */
class Paragraph(val page: Int, val text: String, val silent: Boolean = false) {
    val sentences: List<Int> = if (silent) emptyList() else SpokenText.sentences(text)
}

/** Quello che la voce dice di un pezzo di paragrafo, e a quali caratteri mostrati corrisponde. */
class Utterance(val text: String, private val starts: IntArray, private val ends: IntArray) {
    /** I caratteri del paragrafo che corrispondono a quelli detti da [from] a [to] escluso. */
    fun shown(from: Int, to: Int): IntRange {
        if (starts.isEmpty()) return IntRange.EMPTY
        val first = from.coerceIn(starts.indices)
        return starts[first] until ends[(to - 1).coerceIn(first, ends.lastIndex)]
    }
}

/** Prepara per l'ascolto il testo di un documento diviso in pagine, dove ogni riga finisce con un a capo anche a metà di una frase. */
object SpokenText {
    // la voce di Android non accetta più di 4000 caratteri per volta
    private const val MAX = 1500

    // una riga più lunga non è andata a capo da sola
    private const val WIDEST = 200

    // intestazioni e piè di pagina stanno nelle prime e nelle ultime righe
    private const val EDGE = 3
    private val NUMBER = Regex("\\d{1,4}")
    private val PAGE_NUMBER = Regex("\\W*pag(ina|\\.)?\\s*\\d{1,4}(\\s*(di|/|-)\\s*\\d{1,4})?\\W*", RegexOption.IGNORE_CASE)
    private val SPACES = Regex("\\s+")
    private val HYPHENATED = Regex(".*\\p{L}[-\u2010\u00ad]")
    private val LIST_ITEM = Regex("([•▪◦·*–—-]|\\d{1,2}[.)]|[a-zA-Z]\\))\\s+.*")
    private val CLOSED = Regex(".*[.!?…:;。！？：；][\"'»”)」』）]*")
    // in cinese e giapponese dopo il punto non c'è lo spazio, e non ci sono maiuscole
    private val SENTENCE_END = Regex("(\\S*?)[.!?…]+[\"'»”)]*\\s+(?=[\"'«“(]*[\\p{Lu}\\d])|[。！？]+[」』”’）]*\\s*(?=[^\\s。！？」』”’）])")
    private val SHORTENED = setOf("art", "artt", "sig", "sigg", "dott", "prof", "avv", "ing", "geom", "arch", "rag", "pag", "pagg", "nr", "tel", "cfr", "es", "vol", "cap", "fig", "tab", "all", "lett", "ss", "mr", "mrs", "dr", "vs", "no")
    private val LINK = Regex("(?<![\\w@.])((https?://|www\\.)[^\\s<>\"]+|[a-z0-9-]+(\\.[a-z0-9-]+)*\\.(it|com|org|net|eu|gov|edu|info)(/[^\\s<>\"]*)?(?![\\w@-]))", RegexOption.IGNORE_CASE)

    /** I paragrafi di [pages]; [first] è il numero della prima, se sono solo una parte del documento. */
    fun of(pages: List<String>, first: Int = 0): List<Paragraph> {
        val lines = pages.map { page -> page.lines().map { it.replace(SPACES, " ").trim() } }
        val repeated = repeated(lines)
        return lines.flatMapIndexed { page, all ->
            val edges = repeated[page]
            val kept = all.filterIndexed { i, _ -> i !in edges }
            val top = edges.filter { i -> all.take(i).withIndex().all { (j, x) -> x.isEmpty() || j in edges } }
            top.map { Paragraph(first + page, all[it], true) } + paragraphs(kept).map { Paragraph(first + page, it, it.none(Char::isLetterOrDigit)) } +
                (edges - top.toSet()).map { Paragraph(first + page, all[it], true) }
        }
    }

    /** Per ogni pagina, le righe ai bordi che tornano anche nelle altre, uguali o col solo numero di pagina che cresce. */
    private fun repeated(pages: List<List<String>>): List<List<Int>> {
        // le copie dello stesso foglio non fanno di tutto il testo un'intestazione
        val different = pages.indices.distinctBy { pages[it] }
        val needed = (different.size + 1) / 2
        val edges = pages.map { lines -> lines.indices.filter { lines[it].isNotEmpty() }.let { it.take(EDGE) to it.takeLast(EDGE).reversed() } }
        fun count(side: (Pair<List<Int>, List<Int>>) -> List<Int>) =
            different.flatMap { p -> side(edges[p]).flatMap { keys(pages[p][it], p) }.toSet() }.groupingBy { it }.eachCount()
        val top = count { it.first }
        val bottom = count { it.second }
        return pages.mapIndexed { p, lines ->
            fun again(i: Int, counts: Map<String, Int>) = PAGE_NUMBER.matches(lines[i]) || keys(lines[i], p).any { counts.getOrDefault(it, 0) >= needed.coerceIn(2, 3) }
            val found = (edges[p].first.takeWhile { again(it, top) } + edges[p].second.takeWhile { again(it, bottom) }).distinct().sorted()
            // una pagina fatta solo di righe già viste va letta lo stesso
            if (lines.withIndex().all { (i, x) -> i in found || x.none(Char::isLetter) }) found.filter { i -> lines[i].none(Char::isLetter) || PAGE_NUMBER.matches(lines[i]) } else found
        }
    }

    // la riga com'è, e la riga con al posto di un numero quanto dista dalla pagina
    private fun keys(line: String, page: Int): Set<String> {
        val plain = line.lowercase()
        return buildSet {
            if (plain.any(Char::isLetter)) add(plain)
            for (n in NUMBER.findAll(plain)) add(plain.replaceRange(n.range, "#${n.value.toInt() - page}"))
        }
    }

    /** I paragrafi di un testo scritto a righe: andate a capo a una certa larghezza, come in una pagina, o una per paragrafo. */
    fun lines(lines: List<String>): List<String> {
        val clean = lines.map { it.replace(SPACES, " ").trim() }
        return if (clean.any { it.length > WIDEST }) clean.filter { it.isNotEmpty() }.flatMap(::pieces) else paragraphs(clean)
    }

    private fun paragraphs(lines: List<String>): List<String> {
        val lengths = lines.map { it.length }.filter { it > 0 }.sorted()
        if (lengths.isEmpty()) return emptyList()
        // quanto è lunga una riga piena; una riga sola fuori misura non conta
        val full = lengths[(lengths.size * 9 / 10).coerceAtMost(lengths.lastIndex)]
        val out = ArrayList<String>()
        val text = StringBuilder()
        fun end() {
            if (text.isNotEmpty()) out += pieces(text.toString())
            text.clear()
        }
        var last = ""
        for (line in lines) {
            if (line.isEmpty() || text.isNotEmpty() && breaks(last, line, full)) end()
            if (line.isEmpty()) continue
            if (text.isNotEmpty()) {
                when {
                    last.last().isUnspaced && line.firstOrNull()?.isUnspaced == true -> Unit
                    !HYPHENATED.matches(last) -> text.append(' ')
                    // «Milano-Roma»: la lineetta è della parola
                    line[0].isLowerCase() -> text.setLength(text.length - 1)
                }
            }
            text.append(line)
            last = line
        }
        end()
        return out
    }

    private fun breaks(line: String, next: String, full: Int): Boolean = when {
        LIST_ITEM.matches(next) -> true
        next[0].isLowerCase() -> false
        line.length < full * 0.6 -> true
        else -> CLOSED.matches(line) && line.length < full * 0.85
    }

    // un paragrafo smisurato si divide alla fine di una frase, o almeno di una parola
    fun pieces(text: String): List<String> {
        if (text.length <= MAX) return listOf(text)
        val out = ArrayList<String>()
        var from = 0
        val sentences = sentences(text)
        var next = 0
        while (text.length - from > MAX) {
            while (next + 1 < sentences.size && sentences[next + 1] <= from + MAX) next++
            val cut = sentences[next].takeIf { it >= from + MAX / 3 } ?: (text.lastIndexOf(' ', from + MAX) + 1).takeIf { it > from + MAX / 3 } ?: (from + MAX)
            out += text.substring(from, cut).trimEnd()
            from = cut
            while (from < text.length && text[from].isWhitespace()) from++
        }
        if (from < text.length) out += text.substring(from)
        return out
    }

    /** Dove cominciano le frasi di un paragrafo. */
    fun sentences(text: String): List<Int> = listOf(0) + SENTENCE_END.findAll(text).filter { m ->
        val word = m.groupValues[1].substringAfterLast('\'').substringAfterLast('’').trimStart('(', '"', '«', '“').lowercase()
        // «art. 5», «G. Verdi»: il punto non chiude la frase
        !(m.value.trimEnd().endsWith('.') && (word in SHORTENED || word.length == 1 && word[0].isLetter()))
    }.map { it.range.last + 1 }

    /** Quello che si dice di [text] da [from] in poi: un indirizzo web, letto lettera per lettera, non si capirebbe. */
    fun say(text: String, from: Int = 0): Utterance {
        val out = StringBuilder()
        val starts = ArrayList<Int>()
        val ends = ArrayList<Int>()
        fun plain(to: Int, at: Int) {
            for (i in at until to) {
                out.append(text[i])
                starts += i
                ends += i + 1
            }
        }
        var at = from
        for (link in LINK.findAll(text)) {
            val end = link.range.first + link.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '»', '\'').length
            if (end <= at) continue
            plain(link.range.first, at)
            for (c in tr(R.string.audio_spoken_link)) {
                out.append(c)
                starts += link.range.first
                ends += end
            }
            at = end
        }
        plain(text.length, at)
        return Utterance(out.toString(), starts.toIntArray(), ends.toIntArray())
    }
}
