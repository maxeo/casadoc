package net.maxeo.casadoc.view.text

import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.PageSource

/** Una battuta: quando comincia e finisce, in millisecondi ([end] negativo se non si sa), e che cosa dice. */
internal class Cue(val start: Long, val end: Long, val text: String)

/** Sottotitoli e testi delle canzoni come elenco di battute coi tempi. */
internal object SubtitleReader {
    // le graffe e le quadre chiuse vogliono la barra anche dove Java ne fa a meno: Android le rifiuta
    private const val MAX_BYTES = 5_000_000
    private val TIME = Regex("(?:(\\d{1,3}):)?(\\d{1,2}):(\\d{1,2})(?:[.,:](\\d{1,3}))?")
    private val ARROW = Regex("^\\s*([\\d:.,]+)\\s*-->\\s*([\\d:.,]+)")
    private val FRAMES = Regex("^\\{(\\d{1,9})\\}\\{(\\d{0,9})\\}(.*)$")
    private val COMMA = Regex("^\\s*(\\d+:\\d+:\\d+[.,]\\d+)\\s*,\\s*(\\d+:\\d+:\\d+[.,]\\d+)\\s*$")
    private val LYRIC = Regex("^\\[(\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?)\\]")
    private val STYLES = Regex("\\{\\\\[^}]{0,500}\\}|\\{[A-Za-z]:[^}]{0,100}\\}|</?[a-zA-Z][^>]{0,100}>|<\\d[\\d:.]{0,20}>")

    fun open(file: TextFile): PageSource {
        val cues = if (file.size > MAX_BYTES) emptyList() else parse(file.whole())
        if (cues.isEmpty()) return TextSource(file)
        val pages = cues.chunked(500)
        return HtmlSource(pages.size) { part ->
            pages[part].joinToString("", "<table class=\"cues\">", "</table>") { c ->
                "<tr><th>${clock(c.start)}${if (c.end >= 0) "<br>${clock(c.end)}" else ""}</th><td>${Html.text(c.text)}</td></tr>"
            }
        }
    }

    fun parse(text: String): List<Cue> {
        val lines = text.split('\n')
        return when {
            lines.any { it.startsWith("Dialogue:") } -> ass(lines)
            lines.any { ARROW.containsMatchIn(it) } -> blocks(lines, ARROW)
            lines.any { FRAMES.matches(it) } -> frames(lines)
            lines.any { COMMA.matches(it) } -> blocks(lines, COMMA)
            else -> lyrics(lines)
        }
    }

    // srt, vtt e SubViewer: la riga dei tempi e poi il testo fino alla riga vuota
    private fun blocks(lines: List<String>, times: Regex): List<Cue> {
        val out = ArrayList<Cue>()
        var i = 0
        while (i < lines.size) {
            val m = times.find(lines[i++]) ?: continue
            val said = ArrayList<String>()
            while (i < lines.size && lines[i].isNotBlank() && !times.containsMatchIn(lines[i])) said += lines[i++]
            // se manca la riga vuota, l'ultima è il numero della battuta dopo
            if (i < lines.size && lines[i].isNotBlank() && said.lastOrNull()?.trim()?.toIntOrNull() != null) said.removeAt(said.size - 1)
            add(out, millis(m.groupValues[1]), millis(m.groupValues[2]), said.joinToString("\n").replace("[br]", "\n"))
        }
        return out
    }

    // MicroDVD conta i fotogrammi; la prima riga può dire quanti al secondo
    private fun frames(lines: List<String>): List<Cue> {
        val out = ArrayList<Cue>()
        var rate = 25.0
        for (line in lines) {
            val (from, to, said) = FRAMES.find(line)?.destructured ?: continue
            val declared = said.trim().toDoubleOrNull()
            if (out.isEmpty() && declared != null && declared in 10.0..120.0) rate = declared
            else add(out, (from.toLong() * 1000 / rate).toLong(), to.toLongOrNull()?.let { (it * 1000 / rate).toLong() } ?: -1, said.replace('|', '\n'))
        }
        return out
    }

    private fun ass(lines: List<String>): List<Cue> {
        val out = ArrayList<Cue>()
        var start = 1
        var end = 2
        var text = 9
        for (line in lines) {
            // l'ordine dei campi lo dice l'ultima riga Format prima delle battute
            if (line.startsWith("Format:")) {
                val names = line.substringAfter(':').split(',').map { it.trim() }
                if ("Start" in names && "Text" in names) {
                    start = names.indexOf("Start")
                    end = names.indexOf("End")
                    text = names.indexOf("Text")
                }
            }
            if (!line.startsWith("Dialogue:")) continue
            val fields = line.substringAfter(':').split(",", limit = text + 1)
            if (fields.size <= text) continue
            add(out, millis(fields[start]), fields.getOrNull(end)?.let(::millis) ?: -1, fields[text].replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " "))
        }
        return out.sortedBy { it.start }
    }

    private fun lyrics(lines: List<String>): List<Cue> {
        val out = ArrayList<Cue>()
        for (line in lines) {
            // un verso che si ripete ha più tempi davanti
            val times = ArrayList<Long>()
            var rest = line.trim()
            while (true) {
                val m = LYRIC.find(rest) ?: break
                times += millis(m.groupValues[1])
                rest = rest.substring(m.range.last + 1).trimStart()
            }
            for (t in times) add(out, t, -1, rest)
        }
        return out.sortedBy { it.start }
    }

    private fun add(out: MutableList<Cue>, start: Long, end: Long, text: String) {
        val clean = STYLES.replace(text, "").replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&").trim()
        if (clean.isNotEmpty() && start >= 0) out += Cue(start, end, clean)
    }

    private fun millis(s: String): Long {
        val (h, m, sec, part) = TIME.find(s)?.destructured ?: return -1
        return ((h.ifEmpty { "0" }.toLong() * 60 + m.toLong()) * 60 + sec.toLong()) * 1000 + part.padEnd(3, '0').toLong()
    }

    private fun clock(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }
}
