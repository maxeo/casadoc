package net.maxeo.casadoc.log

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Il telefono e l'app, come li legge la segnalazione: niente che riguardi la persona o i suoi file. */
internal data class ReportDevice(val version: String, val code: Int, val android: String, val api: Int, val model: String)

/** Una segnalazione pronta: [title] e [body] sono il testo, [left] quante righe del registro sono rimaste fuori. */
internal data class Report(val title: String, val body: String, val left: Int)

/**
 * La segnalazione di un problema su GitHub. I testi fissi sono in inglese, perché il repository è pubblico; del registro vanno solo nome
 * dell'evento, livello, argomento e traccia ripulita, mai il testo tradotto.
 */
internal object ProblemReport {
    const val ISSUES = "https://github.com/maxeo/casadoc/issues/new"

    /** GitHub rifiuta gli indirizzi troppo lunghi: si resta sotto, con margine. */
    const val URL_LIMIT = 7000

    /** Il testo intero, da condividere o copiare: anche lui ha un tetto, perché passa da Android in un colpo solo. */
    const val FULL_LIMIT = 100_000

    private const val TITLE_WORDS = 60

    /** Le righe del registro: prima chiusure ed errori, poi il resto, ognuno dal più recente; ogni traccia sotto la sua voce. */
    fun lines(entries: List<Entry>, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): List<String> {
        val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).apply { timeZone = zone }
        val (serious, other) = entries.sortedByDescending { it.time }.partition { it.level == Level.CRASH || it.level == Level.ERROR }
        return (serious + other).flatMap { e ->
            listOf("${format.format(Date(e.time))} ${e.level} ${e.topic} ${e.event}") + e.trace.lines().filter { it.isNotBlank() }
        }
    }

    /**
     * La segnalazione col registro accorciato a righe intere, togliendo dal fondo (le meno importanti e le più vecchie) finché [fits] dice
     * che ci sta. Se non basta nemmeno senza registro, si accorcia la descrizione. [upTo] è quante righe al più, quando si sa già che le
     * altre non ci stanno.
     */
    fun build(device: ReportDevice, description: String, log: List<String>?, upTo: Int = log?.size ?: 0, fits: (Report) -> Boolean): Report {
        val all = log.orEmpty()
        fun make(kept: Int, words: String) = compose(device, words, log?.let { all.take(kept) }, all.size - kept)
        val whole = make(upTo, description)
        if (fits(whole)) return whole
        // la più lunga che ci sta: si cerca per dimezzamenti
        var low = 0
        var high = upTo
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (fits(make(mid, description))) low = mid else high = mid - 1
        }
        val best = make(low, description)
        if (low > 0 || fits(best)) return best
        val points = description.codePoints().toArray()
        var a = 0
        var b = points.size
        while (a < b) {
            val mid = (a + b + 1) / 2
            if (fits(make(0, cut(points, mid)))) a = mid else b = mid - 1
        }
        return make(0, cut(points, a))
    }

    private fun cut(points: IntArray, n: Int) = if (n == points.size) String(points, 0, n) else String(points, 0, n).trimEnd() + "…"

    private fun compose(device: ReportDevice, description: String, log: List<String>?, left: Int): Report {
        val words = description.trim()
        val first = words.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        val title = "CasaDoc ${device.version}: " + when {
            first.isEmpty() -> "problem report"
            first.codePointCount(0, first.length) <= TITLE_WORDS -> first
            else -> first.substring(0, first.offsetByCodePoints(0, TITLE_WORDS)).trimEnd() + "…"
        }
        val body = buildString {
            appendLine("### What happened")
            appendLine()
            appendLine(words.ifEmpty { "_Not described._" })
            appendLine()
            appendLine("### Device")
            appendLine()
            appendLine("- CasaDoc ${device.version} (${device.code})")
            appendLine("- Android ${device.android} (API ${device.api})")
            appendLine("- ${device.model}")
            appendLine()
            appendLine("### Log")
            appendLine()
            when {
                log == null -> appendLine("_Not included._")
                log.isEmpty() && left == 0 -> appendLine("_Empty._")
                else -> {
                    appendLine("Crashes and errors first, then the rest, newest first.")
                    if (left > 0) appendLine("Shortened to fit: $left lines left out.")
                    if (log.isNotEmpty()) {
                        appendLine()
                        val text = log.joinToString("\n")
                        val fence = fence(text)
                        appendLine(fence)
                        appendLine(text)
                        appendLine(fence)
                    }
                }
            }
            appendLine()
            append("_Prepared by CasaDoc and sent by its user._")
        }
        return Report(title, body, left)
    }

    /** Un recinto di apici inversi più lungo di ogni fila che c'è nel testo, così il testo non lo chiude. */
    fun fence(text: String): String {
        var longest = 0
        var run = 0
        for (c in text) {
            run = if (c == '`') run + 1 else 0
            if (run > longest) longest = run
        }
        return "`".repeat(maxOf(3, longest + 1))
    }

    /** L'indirizzo che apre su GitHub una segnalazione già scritta. */
    fun url(report: Report) = "$ISSUES?title=${encode(report.title)}&body=${encode(report.body)}"

    /** Ci sta nell'indirizzo. */
    fun fitsUrl(report: Report) = url(report).length <= URL_LIMIT

    /** Ci sta nel testo intero. */
    fun fitsFull(report: Report) = report.title.length + report.body.length <= FULL_LIMIT

    /** Codifica da indirizzo: restano solo lettere e cifre ASCII e `-._~`, tutto il resto in byte UTF-8. */
    fun encode(text: String): String {
        val out = StringBuilder(text.length * 3)
        for (byte in text.toByteArray(Charsets.UTF_8)) {
            val b = byte.toInt() and 0xFF
            val c = b.toChar()
            if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in "-._~") out.append(c)
            else out.append('%').append(HEX[b shr 4]).append(HEX[b and 0xF])
        }
        return out.toString()
    }

    private const val HEX = "0123456789ABCDEF"

    /** Il testo per chi condivide o incolla: titolo in cima e poi il corpo. */
    fun plain(report: Report) = "${report.title}\n\n${report.body}"
}
