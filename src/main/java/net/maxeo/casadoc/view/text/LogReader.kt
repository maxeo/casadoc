package net.maxeo.casadoc.view.text

import androidx.annotation.StringRes
import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonException
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.l10n.trCount
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.PageResource

/** Una riga di log divisa nei pezzi che si leggono da soli; senza [stamp] e [level] continua quella di sopra (uno stack). */
internal class LogLine(val stamp: String?, val level: String, val message: String) {
    val continues get() = stamp == null && level.isEmpty()

    companion object {
        private const val LEVELS = "TRACE|VERBOSE|DEBUG|INFO|NOTICE|WARN|WARNING|ERROR|SEVERE|FATAL|CRITICAL"
        private val STAMP = Regex("^\\[?(\\d{4}[-/]\\d\\d[-/]\\d\\d[ T]\\d\\d:\\d\\d:\\d\\d(?:[.,]\\d{1,9})?(?:Z|[+-]\\d\\d:?\\d\\d)?|\\d\\d:\\d\\d:\\d\\d(?:[.,]\\d{1,9})?|[A-Z][a-z]{2} {1,2}\\d{1,2} \\d\\d:\\d\\d:\\d\\d)\\]?(?=\\s|$|\\[)")
        private val LOGCAT = Regex("^((?:\\d{4}-)?\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d{3})\\s+\\d+\\s+\\d+\\s+([VDIWEF])\\s")
        private val LEVEL = Regex("\\[(?:$LEVELS)\\]|\\b(?:$LEVELS)\\b")
        private val BRACKETED = Regex("\\[(?:$LEVELS)\\]", RegexOption.IGNORE_CASE)

        /** Riconosce data e livello di log4j e simili, syslog e logcat. */
        fun of(raw: String): LogLine {
            val line = raw.trimEnd()
            LOGCAT.find(line)?.let { return LogLine(it.groupValues[1], normal(it.groupValues[2]), line.substring(it.range.last + 1)) }
            val stamp = STAMP.find(line)
            val rest = (if (stamp == null) line else line.substring(stamp.range.last + 1)).trimStart()
            // il livello sta vicino all'inizio: più in là è una parola del messaggio
            val start = rest.take(if (stamp == null) 12 else 100)
            val level = (LEVEL.find(start) ?: BRACKETED.find(start))?.takeIf { stamp != null || it.range.first == 0 && !line[0].isWhitespace() }
                ?: return LogLine(stamp?.groupValues?.get(1), "", if (stamp == null) line else rest)
            val message = if (level.range.first == 0) rest.substring(level.range.last + 1).trimStart(' ', ':', '-') else rest
            return LogLine(stamp?.groupValues?.get(1), normal(level.value.trim('[', ']').uppercase()), message)
        }

        private fun normal(level: String) = when (level) {
            "V", "VERBOSE", "TRACE" -> "TRACE"
            "D" -> "DEBUG"
            "I", "NOTICE" -> "INFO"
            "W", "WARNING" -> "WARN"
            "E", "SEVERE" -> "ERROR"
            "F", "CRITICAL" -> "FATAL"
            else -> level
        }
    }
}

/** Un log: data e livello in evidenza, gli stack e il JSON ripiegati, il filtro per livello su tutto il file. */
internal class LogSource(file: TextFile) : TextSource(file) {
    override fun bar() = Switches.bar(
        Switches.views("all" to tr(R.string.text_log_all)),
        "<span>" + FILTERS.entries.joinToString("") { (name, f) -> "<button data-view=\"$name\" data-load=\"$name\" aria-pressed=\"false\">${tr(f.label)}</button>" } + "</span>",
    )

    override fun body(part: Int): String {
        val out = StringBuilder()
        records(part, null) { level, html ->
            if (out.isEmpty()) out.append("<div class=\"log\">")
            out.append(html(level))
        }
        return out.append("</div>").toString()
    }

    // nella vista di tutto il log una riga è una voce, col testo com'è scritta nella pagina
    override val split = false

    override fun texts(part: Int): List<String> {
        val out = ArrayList<String>()
        records(part, null) { level, html -> out += shown(html(level)) }
        return out
    }

    private fun shown(html: String) = html.replace(TAG, "").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    /** Le righe di almeno un certo livello, cercate in tutto il file. */
    override fun resource(name: String): PageResource? {
        val levels = FILTERS[name]?.levels ?: return null
        val out = StringBuilder()
        var found = 0
        var level: String? = null
        for (part in 0 until file.parts) {
            if (found >= MAX_FOUND || out.length > MAX_HTML) break
            level = records(part, level) { l, html ->
                if (l in levels && found < MAX_FOUND && out.length <= MAX_HTML) {
                    out.append(html(l))
                    found++
                }
            }
        }
        val note = when {
            found == 0 -> "<p class=\"note\">${tr(R.string.text_log_none)}</p>"
            found >= MAX_FOUND || out.length > MAX_HTML -> "<p class=\"hint\">${trCount(R.plurals.text_log_many, found, found)}</p>"
            else -> ""
        }
        return PageResource("text/html", "$note<div class=\"log\">$out</div>".toByteArray())
    }

    /** Le voci di una parte. [level] è quello dell'ultima voce della parte prima, che può continuare in questa; dà quello dell'ultima. */
    private fun records(part: Int, level: String?, use: (String, (String) -> String) -> Unit): String? {
        var first: LogLine? = null
        val more = ArrayList<String>()
        var last = level
        fun flush() {
            val head = first
            if (head != null) {
                last = head.level
                val rest = more.toList()
                use(head.level) { record(it, head, rest) }
            } else if (more.isNotEmpty()) {
                val rest = more.toList()
                use(last.orEmpty()) { record(it, LogLine(null, "", rest[0]), rest.drop(1)) }
            }
            first = null
            more.clear()
        }
        for (raw in file.text(part).split('\n')) {
            if (raw.isBlank()) continue
            val line = LogLine.of(if (raw.length > LONGEST) raw.take(LONGEST) + " … [${tr(R.string.text_line_cut)}]" else raw)
            when {
                !line.continues -> {
                    flush()
                    first = line
                }
                // in un file senza intestazioni ogni riga sta per sé
                first == null && last == null -> use("") { record(it, line, emptyList()) }
                else -> more += line.message
            }
        }
        flush()
        return last
    }

    private fun record(level: String, head: LogLine, rest: List<String>): String {
        val (message, json) = splitJson(head.message)
        val out = StringBuilder("<div class=\"r ").append(level.lowercase()).append("\">")
        if (head.stamp != null || head.level.isNotEmpty()) out.append("<b>").append(Html.text(listOfNotNull(head.stamp, head.level.ifEmpty { null }).joinToString(" · "))).append("</b>\n")
        out.append(Html.text(message))
        if (json != null) out.append("<details><summary>JSON</summary>").append(Html.text(json)).append("</details>")
        if (rest.size in 1..SHORT) out.append('\n').append(Html.text(rest.joinToString("\n")))
        else if (rest.isNotEmpty()) out.append('\n').append(Html.text(rest[0])).append("<details><summary>").append(trCount(R.plurals.text_log_more_lines, rest.size - 1, rest.size - 1)).append("</summary>").append(Html.text(rest.drop(1).joinToString("\n"))).append("</details>")
        return out.append("</div>").toString()
    }

    // il JSON dentro il messaggio, dalla prima parentesi all'ultima della stessa specie: se non si legge resta testo
    private fun splitJson(message: String): Pair<String, String?> {
        val start = message.indexOfFirst { it == '{' || it == '[' }
        if (start < 0) return message to null
        val end = message.lastIndexOf(if (message[start] == '{') '}' else ']')
        if (end - start < 24) return message to null
        return try {
            val json = Json.write(Json.parse(message.substring(start, end + 1))).trimEnd()
            (message.substring(0, start) + message.substring(end + 1)).trim() to json
        } catch (e: JsonException) {
            message to null
        }
    }

    private class Filter(@StringRes val label: Int, val levels: Set<String>)

    private companion object {
        val FILTERS = linkedMapOf(
            "error" to Filter(R.string.text_log_errors, setOf("ERROR", "FATAL")),
            "warn" to Filter(R.string.text_log_warnings, setOf("WARN")),
            "info" to Filter(R.string.text_log_info, setOf("INFO")),
            "debug" to Filter(R.string.text_log_debug, setOf("DEBUG", "TRACE")),
        )
        val TAG = Regex("<[^>]*>")
        const val LONGEST = 10_000
        const val SHORT = 3
        const val MAX_FOUND = 3000
        const val MAX_HTML = 4_000_000
    }
}
