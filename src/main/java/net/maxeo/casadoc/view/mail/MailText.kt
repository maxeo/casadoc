package net.maxeo.casadoc.view.mail

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Html

/** Il corpo di un'email scritto come testo semplice: collegamenti da toccare e testo citato ripiegato. */
object MailText {
    private val LINK = Regex("(?:https?://|www\\.)[^\\s<>\"]+|[\\w.+-]{1,64}@[\\w-]{1,63}(?:\\.[\\w-]{1,63}){1,8}", RegexOption.IGNORE_CASE)
    private const val MAX_DEPTH = 8

    private class Line(val depth: Int, val text: String)

    fun html(text: String, flowed: Boolean): String {
        val lines = lines(text, flowed)
        // una mail fatta solo di testo citato si vede aperta
        val folded = lines.any { it.depth == 0 && it.text.isNotBlank() }
        val out = StringBuilder("<div class=\"text\">")
        var depth = 0
        fun to(next: Int) {
            while (depth > next) out.append(if (--depth == 0) "</div></details>" else "</blockquote>")
            while (depth < next) out.append(if (depth++ == 0) "<details${if (folded) "" else " open"}><summary>${tr(R.string.mail_quoted)}</summary><div>" else "<blockquote>")
        }
        for (line in lines) {
            to(line.depth)
            out.append(linked(line.text)).append('\n')
        }
        to(0)
        return out.append("</div>").toString()
    }

    private fun lines(text: String, flowed: Boolean): List<Line> {
        val out = ArrayList<Line>()
        var open: StringBuilder? = null
        for (line in text.trimEnd().lineSequence()) {
            var depth = 0
            var at = 0
            while (at < line.length && (line[at] == '>' || line[at] == ' ' && depth > 0 && line.getOrNull(at + 1) == '>')) if (line[at++] == '>') depth++
            if (at < line.length && line[at] == ' ' && (depth > 0 || flowed)) at++
            val rest = line.substring(at)
            depth = minOf(depth, MAX_DEPTH)
            // format=flowed: una riga che finisce con uno spazio continua in quella dopo
            val joined = open?.takeIf { out.last().depth == depth }
            if (joined != null) {
                joined.append(rest)
                out[out.size - 1] = Line(depth, joined.toString())
            } else out += Line(depth, rest)
            open = if (flowed && rest.endsWith(' ') && rest != "-- ") joined ?: StringBuilder(rest) else null
        }
        return out
    }

    private fun linked(line: String): String {
        val out = StringBuilder()
        var at = 0
        for (m in LINK.findAll(line)) {
            // il punto o la parentesi che chiudono la frase non sono dell'indirizzo
            var address = m.value.trimEnd('.', ',', ';', ':', '!', '?', '\'', '*')
            if (address.endsWith(')') && address.count { it == ')' } > address.count { it == '(' }) address = address.dropLast(1)
            val link = Html.link(if (address.startsWith("www.", ignoreCase = true)) "http://$address" else if ("://" in address) address else "mailto:$address") ?: continue
            out.append(Html.text(line.substring(at, m.range.first))).append("<a href=\"").append(link).append("\">").append(Html.text(address)).append("</a>")
            at = m.range.first + address.length
        }
        return out.append(Html.text(line.substring(at))).toString()
    }
}
