package net.maxeo.casadoc.soundedit

import java.io.File

/** Un capitolo di un file, o di quello che ne esce: comincia a [at], in microsecondi. */
data class SoundChapter(val at: Long, val title: String)

/** I capitoli dei file di partenza, rimessi dove sono finiti i loro pezzi. */
object SoundChapters {
    /** Di ogni pezzo valgono i capitoli che ci cominciano dentro e quello a metà del quale comincia lui; tagliato in più pezzi di fila, uno resta uno. */
    fun of(p: SoundProject, chapters: Map<File, List<SoundChapter>>): List<SoundChapter> {
        val out = ArrayList<SoundChapter>()
        var last: Pair<File, Int>? = null
        p.pieces.forEachIndexed { i, x ->
            val all = chapters[x.file].orEmpty().sortedBy { it.at }
            val first = all.indexOfLast { it.at <= x.start }
            for (n in maxOf(first, 0)..all.lastIndex) {
                val c = all[n]
                if (c.at >= x.end) break
                if (last == x.file to n) continue
                last = x.file to n
                out += SoundChapter(p.starts[i] + x.heard(maxOf(0, c.at - x.start)), c.title)
            }
            if (all.isEmpty()) last = null
        }
        return out
    }
}
