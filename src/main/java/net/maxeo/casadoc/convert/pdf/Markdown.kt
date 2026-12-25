package net.maxeo.casadoc.convert.pdf

import net.maxeo.casadoc.format.isUnspaced

/**
 * Le righe di un PDF rimesse insieme: capoversi, titoli (più grandi del testo, o in grassetto da soli) ed elenchi. Un PDF dice solo dove sta
 * ogni lettera: dove non si capisce restano capoversi.
 */
internal object Markdown {
    private val BULLET = Regex("^([•●▪■◦○‣⁃·–*-]|\uF0B7|\uF0A7)\\s+(?=\\S)")
    private val NUMBER = Regex("^(\\d{1,3})[.)]\\s+(?=\\S)")
    private const val MAX_TITLE = 120
    private const val MAX_LEVELS = 4

    fun of(pages: List<List<Line>>): String {
        val body = usual(pages.flatten())
        val kept = withoutRepeated(pages)
        val titles = kept.flatten().filter { isLarge(it, body) }.map { it.size }.distinct().sortedDescending()
        val out = StringBuilder()
        var block: Block? = null
        fun end() {
            block?.let { out.append(it.text(titles.size)).append(if (it.item) "\n" else "\n\n") }
            block = null
        }
        var before: Line? = null
        for (page in kept) {
            page.forEachIndexed { i, line ->
                val last = before
                val open = block
                val mark = BULLET.find(line.text) ?: NUMBER.find(line.text)
                val level = if (isLarge(line, body)) titles.indexOf(line.size).coerceAtMost(MAX_LEVELS - 1) else if (mark == null && isAlone(page, i, body)) titles.size else -1
                val follows = open != null && last != null && mark == null && level == open.level && (level < 0 || line.size == last.size) && joins(last, line, i == 0)
                if (follows) open!!.lines += line
                else {
                    val wasItem = open?.item == true
                    end()
                    // dopo un elenco serve una riga vuota, se no il capoverso ne fa parte
                    if (wasItem && mark == null) out.append('\n')
                    block = Block(level, mark?.value?.trim(), line.left).also { it.lines += line }
                }
                before = line
            }
        }
        end()
        return out.toString().trim() + "\n"
    }

    /** Le righe come sono, con una vuota dove c'è più spazio. */
    fun plain(pages: List<List<Line>>): String = pages.filter { it.isNotEmpty() }.joinToString("\n\n") { page ->
        buildString {
            page.forEachIndexed { i, line ->
                if (i > 0) append(if (isNear(page[i - 1], line)) "\n" else "\n\n")
                append(line.text)
            }
        }
    } + "\n"

    private class Block(val level: Int, val mark: String?, val left: Float) {
        val lines = ArrayList<Line>()
        val item get() = mark != null && level < 0

        fun text(titles: Int): String {
            val runs = ArrayList<Run>()
            for (l in lines) {
                val last = runs.lastOrNull()
                val first = l.runs.first().text.trimStart()
                // una parola divisa a fine riga torna intera
                if (last != null && last.text.trimEnd().let { it.length > 1 && it.endsWith('-') && it[it.length - 2].isLetter() } && first.firstOrNull()?.isLowerCase() == true) runs[runs.size - 1] = Run(last.text.trimEnd().dropLast(1), last.bold, last.italic)
                else if (last != null) runs[runs.size - 1] = Run(last.text.trimEnd() + if (last.text.trimEnd().lastOrNull()?.isUnspaced == true && first.firstOrNull()?.isUnspaced == true) "" else " ", last.bold, last.italic)
                runs += Run(first, l.runs[0].bold, l.runs[0].italic)
                runs += l.runs.drop(1)
            }
            if (level >= 0) return "#".repeat(minOf(level, titles) + 1) + " " + escape(runs.joinToString("") { it.text }.trim())
            val text = write(runs)
            return if (mark == null) guard(text) else (if (mark[0].isDigit()) mark.dropLast(1) + ". " else "- ") + text.substringAfter(escape(mark), text).trim()
        }
    }

    private fun write(runs: List<Run>): String {
        val out = StringBuilder()
        var i = 0
        // tutto in grassetto è un modo di scrivere, non un risalto
        val allBold = runs.all { it.bold || it.text.isBlank() }
        while (i < runs.size) {
            val r = runs[i]
            var text = r.text
            while (i + 1 < runs.size && (runs[i + 1].bold == r.bold && runs[i + 1].italic == r.italic || runs[i + 1].text.isBlank())) text += runs[++i].text
            i++
            val sign = (if (r.bold && !allBold) "**" else "") + if (r.italic) "*" else ""
            val core = text.trim()
            if (sign.isEmpty() || core.none { it.isLetterOrDigit() }) out.append(escape(text))
            else out.append(text.takeWhile { it.isWhitespace() }).append(sign).append(escape(core)).append(sign.reversed()).append(text.takeLastWhile { it.isWhitespace() })
        }
        return out.toString().replace(Regex("\\s+"), " ").trim()
    }

    private fun escape(s: String) = buildString {
        s.forEachIndexed { i, c ->
            if (c in "\\`*[]<" || c == '_' && !(s.getOrNull(i - 1)?.isLetterOrDigit() == true && s.getOrNull(i + 1)?.isLetterOrDigit() == true)) append('\\')
            append(c)
        }
    }

    // un capoverso che comincia come un titolo o una citazione
    private fun guard(s: String) = if (s.isNotEmpty() && s[0] in "#>+=-|~") "\\$s" else s

    private fun usual(lines: List<Line>): Float = lines.filter { it.size > 0 }.groupBy { it.size }.maxByOrNull { (_, all) -> all.sumOf { it.text.length } }?.key ?: 0f

    private fun isLarge(l: Line, body: Float) = body > 0 && l.size >= body * 1.15f && l.text.length <= MAX_TITLE && l.text.any(Char::isLetter)

    /** In grassetto, corta e staccata da quello che ha attorno: un titolo della stessa grandezza del testo. */
    private fun isAlone(page: List<Line>, i: Int, body: Float): Boolean {
        val l = page[i]
        if (body == 0f || !l.bold || l.size < body * 0.95f || l.text.length > 80 || l.text.none(Char::isLetter) || l.text.last() in ".,;:") return false
        return (i == 0 || !isNear(page[i - 1], l) || !page[i - 1].bold) && (i == page.size - 1 || !page[i + 1].bold) && (i == 0 || !isNear(page[i - 1], l))
    }

    private fun isNear(a: Line, b: Line) = b.top - a.bottom < (a.bottom - a.top) * 0.6f && b.top > a.top - (a.bottom - a.top)

    private fun joins(a: Line, b: Line, newPage: Boolean) =
        if (newPage || b.top < a.top - 1) a.text.last() !in ".!?:;" && b.text.first().isLowerCase()   // un'altra pagina o un'altra colonna
        else isNear(a, b)

    /** Via le intestazioni e i numeri di pagina: righe in cima o in fondo che tornano quasi uguali in almeno metà delle pagine. */
    private fun withoutRepeated(pages: List<List<Line>>): List<List<Line>> {
        if (pages.size < 3) return pages
        fun key(l: Line) = l.text.replace(Regex("\\d+"), "#") + "@" + Math.round(l.top / 6)
        fun edges(p: List<Line>) = p.sortedBy { it.top }.let { it.take(2) + it.takeLast(2) }.distinct()
        val counts = HashMap<String, Int>()
        for (p in pages) edges(p).map(::key).distinct().forEach { counts.merge(it, 1, Int::plus) }
        val least = maxOf(3, (pages.size + 1) / 2)
        return pages.map { p ->
            val gone = edges(p).filter { counts.getValue(key(it)) >= least }.toSet()
            p.filter { it !in gone }
        }
    }
}
