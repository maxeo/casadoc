package net.maxeo.casadoc.books

import java.util.Locale

/** Una parola coi suoi tempi dentro una [Cue]: [chars] sono i suoi caratteri nel testo della riga. */
class TimedWord(val start: Double, val chars: IntRange)

/** Una riga detta: da [start] a [end] secondi, nel file. [words] c'è solo se il file dà i tempi parola per parola. */
class Cue(val start: Double, val end: Double, val text: String, val words: List<TimedWord> = emptyList())

/**
 * I tempi del testo di un audio, da un file accanto: `.lrc` (anche coi tempi delle parole, `<00:01.20>`), `.srt` e `.vtt` (anche coi
 * tempi dentro la riga, `<00:00:01.200>`). Senza Android, così si prova sul PC.
 */
object Timings {
    val EXTENSIONS = listOf("lrc", "srt", "vtt")

    private val LRC_TIME = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val LRC_WORD = Regex("""<(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?>""")
    private val OFFSET = Regex("""(?im)^\[offset:\s*([+-]?\d+)\s*]""")
    private val ARROW = Regex("""^\s*((?:\d+:)?\d{1,2}:\d{1,2}[.,]\d{1,3})\s*-->\s*((?:\d+:)?\d{1,2}:\d{1,2}[.,]\d{1,3})""")
    private val INLINE = Regex("""<((?:\d+:)?\d{1,2}:\d{1,2}[.,]\d{1,3})>""")
    private val TAG = Regex("""<[^>]*>""")

    /** Capisce il formato dal contenuto; vuoto se non sono tempi di un testo. */
    fun parse(text: String): List<Cue> {
        val clean = text.replace("\r\n", "\n").replace('\r', '\n').removePrefix("\uFEFF")
        val cues = if (clean.lineSequence().any { ARROW.containsMatchIn(it) }) arrows(clean) else lrc(clean)
        return cues.filter { it.text.isNotBlank() }.sortedBy { it.start }.take(MAX_CUES)
    }

    private fun lrc(text: String): List<Cue> {
        val offset = OFFSET.find(text)?.groupValues?.get(1)?.toDoubleOrNull()?.div(1000) ?: 0.0
        val rows = ArrayList<Pair<Double, String>>()
        for (line in text.lineSequence()) {
            var at = 0
            val row = line.trim()
            val times = ArrayList<Double>()
            while (true) {
                val m = LRC_TIME.matchAt(row, at) ?: break
                times += lrcSeconds(m)
                at = m.range.last + 1
            }
            for (t in times) rows += (t - offset).coerceAtLeast(0.0) to row.substring(at)
        }
        rows.sortBy { it.first }
        return rows.mapIndexed { i, (start, raw) ->
            val end = rows.getOrNull(i + 1)?.first ?: (start + 10)
            words(raw, LRC_WORD, ::lrcSeconds, start, end)
        }
    }

    private fun lrcSeconds(m: MatchResult): Double {
        val (min, sec, part) = m.destructured
        return min.toInt() * 60 + sec.toInt() + if (part.isEmpty()) 0.0 else "0.$part".toDouble()
    }

    private fun arrows(text: String): List<Cue> {
        val out = ArrayList<Cue>()
        val lines = text.split('\n')
        var i = 0
        while (i < lines.size) {
            val m = ARROW.find(lines[i])
            if (m == null) {
                i++
                continue
            }
            val start = clock(m.groupValues[1])
            val end = clock(m.groupValues[2])
            val body = ArrayList<String>()
            i++
            while (i < lines.size && lines[i].isNotBlank() && !ARROW.containsMatchIn(lines[i])) body += lines[i++]
            out += words(body.joinToString(" "), INLINE, { clock(it.groupValues[1]) }, start, end)
        }
        return out
    }

    /** Toglie i segni del formato; se ci sono tempi dentro la riga, ne fa le parole. */
    private fun words(raw: String, times: Regex, seconds: (MatchResult) -> Double, start: Double, end: Double): Cue {
        val text = StringBuilder()
        val words = ArrayList<TimedWord>()
        var at = 0
        var pending: Double? = null
        var wordStart = -1
        fun close() {
            val t = pending ?: return
            if (wordStart in 0 until text.length) {
                val chars = text.substring(wordStart).trimEnd()
                if (chars.isNotBlank()) words += TimedWord(t, wordStart until wordStart + chars.length)
            }
            pending = null
        }
        for (m in times.findAll(raw)) {
            text.append(strip(raw.substring(at, m.range.first)))
            close()
            pending = seconds(m)
            while (text.isNotEmpty() && text.last() == ' ' && text.length > 1 && text[text.length - 2] == ' ') text.setLength(text.length - 1)
            wordStart = text.length
            at = m.range.last + 1
        }
        text.append(strip(raw.substring(at)))
        close()
        val shown = text.toString()
        // gli spazi in testa spostano i caratteri: si contano
        val lead = shown.length - shown.trimStart().length
        val trimmed = shown.trim()
        val fixed = words.mapNotNull { w -> (w.chars.first - lead).takeIf { it >= 0 }?.let { TimedWord(w.start, it..minOf(w.chars.last - lead, trimmed.length - 1)) } }
        return Cue(start, maxOf(end, start), trimmed, fixed)
    }

    private fun strip(s: String) = s.replace(TAG, "").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")

    private fun clock(s: String): Double {
        val parts = s.replace(',', '.').split(':')
        var total = 0.0
        for (p in parts) total = total * 60 + (p.toDoubleOrNull() ?: 0.0)
        return total
    }

    /** La riga che si sente a [seconds]; -1 se nessuna. */
    fun current(cues: List<Cue>, seconds: Double): Int {
        var low = 0
        var high = cues.size - 1
        var found = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (cues[mid].start <= seconds + 0.05) {
                found = mid
                low = mid + 1
            } else high = mid - 1
        }
        return found
    }

    fun stamp(seconds: Double) = String.format(Locale.ROOT, "%.2f", seconds)

    private const val MAX_CUES = 100_000
}

/**
 * Le righe dei tempi ritrovate nel testo di un capitolo: [sentences] le lettere di ognuna (null se non si è riconosciuta), [words] quelle
 * delle parole, se il file dà i loro tempi. Così il testo segue la voce dove si riconosce e non si segna dove no.
 */
class TimedChapter(val cues: List<Cue>, letters: Letters) {
    /** Le lettere del capitolo. */
    val count = letters.count

    val sentences: List<IntRange?>
    val words: List<List<IntRange?>>

    init {
        val aligner = Aligner(letters)
        val found = cues.map { aligner.find(it.text) }
        sentences = found.map { a -> a.range(0, Int.MAX_VALUE) }
        words = cues.mapIndexed { i, c -> c.words.map { w -> found[i].range(w.chars.first, w.chars.last + 1) } }
    }

    /** Quante righe si sono riconosciute. */
    val recognized get() = sentences.count { it != null }

    /** La riga che contiene [letter], o la prima dopo; -1 se non ce n'è. */
    fun cueAt(letter: Int): Int {
        var after = -1
        for ((i, r) in sentences.withIndex()) {
            if (r == null) continue
            if (letter in r) return i
            if (r.first > letter) {
                after = i
                break
            }
        }
        return after
    }

    /** La parola che si sente a [seconds] nella riga [cue]. */
    fun word(cue: Int, seconds: Double): IntRange? {
        val timed = cues.getOrNull(cue)?.words ?: return null
        val i = timed.indexOfLast { it.start <= seconds + 0.05 }
        return if (i < 0) null else words[cue].getOrNull(i)
    }
}
