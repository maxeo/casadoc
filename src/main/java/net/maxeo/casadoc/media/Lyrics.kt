package net.maxeo.casadoc.media

import java.io.File

/** Una riga del testo di una canzone e il secondo in cui si canta. */
class LyricLine(val start: Double, val text: String)

/** Le parole di una canzone coi tempi, da un file `.lrc`. */
object Lyrics {
    private val TIME = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val OFFSET = Regex("""(?im)^\[offset:\s*([+-]?\d+)\s*]""")
    // i tempi delle singole parole («<00:01.20>») qui non servono
    private val WORD = Regex("""<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>""")

    fun beside(audio: File): List<LyricLine> {
        val base = audio.nameWithoutExtension
        val file = audio.parentFile?.listFiles().orEmpty().firstOrNull { it.name.equals("$base.lrc", ignoreCase = true) && it.isFile } ?: return emptyList()
        return TextFiles.read(file)?.let(::parse).orEmpty()
    }

    fun parse(text: String): List<LyricLine> {
        // positivo = le parole escono prima
        val offset = OFFSET.find(text)?.groupValues?.get(1)?.toDoubleOrNull()?.div(1000) ?: 0.0
        val out = ArrayList<LyricLine>()
        for (line in text.lineSequence()) {
            var at = 0
            val times = ArrayList<Double>()
            val row = line.trim()
            while (true) {
                val m = TIME.matchAt(row, at) ?: break
                val (min, sec, part) = m.destructured
                times += min.toInt() * 60 + sec.toInt() + (if (part.isEmpty()) 0.0 else "0.$part".toDouble())
                at = m.range.last + 1
            }
            val words = row.substring(at).replace(WORD, "").trim()
            for (t in times) out += LyricLine((t - offset).coerceAtLeast(0.0), words)
        }
        return out.sortedBy { it.start }
    }

    /** La riga che si sta cantando a [seconds]; -1 prima della prima. */
    fun current(lines: List<LyricLine>, seconds: Double) = lines.indexOfLast { it.start <= seconds + 0.05 }
}
