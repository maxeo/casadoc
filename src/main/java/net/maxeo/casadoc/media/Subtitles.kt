package net.maxeo.casadoc.media

import net.maxeo.casadoc.l10n.Formats
import java.io.File
import java.util.Locale

enum class SubtitleKind { SRT, VTT, ASS }

/** Sottotitoli presi da un file: [text] è già nel formato [kind], [language] il codice scritto nel nome («film.it.srt»). */
class SideSubtitle(val name: String, val language: String?, val kind: SubtitleKind, val text: String)

/** I sottotitoli in un file accanto al video. Quelli `.sub` di testo si riscrivono come SRT, che il lettore conosce. */
object Subtitles {
    private val EXTENSIONS = setOf("srt", "vtt", "ass", "ssa", "sub")

    fun isSubtitles(name: String) = name.substringAfterLast('.', "").lowercase() in EXTENSIONS

    /** I file accanto a [video] col suo stesso nome, anche con una lingua in più; prima quello col nome uguale, poi la lingua dell'app. */
    fun beside(video: File): List<File> {
        val base = video.nameWithoutExtension
        return video.parentFile?.listFiles().orEmpty()
            .filter { isSubtitles(it.name) && it.isFile && tagOf(it.name, base) != null }
            .sortedWith(compareBy({ tagOf(it.name, base) != "" }, { languageOf(it.name, base) != Formats.locale.language }, { it.name }))
    }

    // quello che c'è fra il nome del video e l'estensione: "" se niente, null se il file è di un altro video
    private fun tagOf(name: String, base: String): String? {
        val own = name.substringBeforeLast('.')
        return when {
            own.equals(base, ignoreCase = true) -> ""
            own.startsWith("$base.", ignoreCase = true) -> own.substring(base.length + 1)
            else -> null
        }
    }

    /** Il codice di due lettere della lingua («it» anche da «ita» e «italian»), o null. */
    fun languageOf(name: String, base: String): String? {
        val tag = tagOf(name, base)?.takeIf { it.isNotEmpty() } ?: return null
        val word = tag.split('.', '-', '_', ' ').first().lowercase()
        return languages[word]
    }

    private val languages: Map<String, String> by lazy {
        HashMap<String, String>().apply {
            for (code in Locale.getISOLanguages()) {
                val l = Locale.forLanguageTag(code)
                put(code, code)
                runCatching { put(l.isO3Language, code) }
                put(l.getDisplayLanguage(Locale.ENGLISH).lowercase(), code)
                put(l.getDisplayLanguage(Locale.ITALIAN).lowercase(), code)
                // e come la chiama chi la parla: «deutsch», «español»
                putIfAbsent(l.getDisplayLanguage(l).lowercase(l), code)
            }
        }
    }

    /** Capisce il formato dal contenuto, non dal nome; null se non sono sottotitoli di testo. [frameRate] serve solo a MicroDVD. */
    fun parse(name: String, language: String?, text: String, frameRate: Double = DEFAULT_RATE): SideSubtitle? {
        val start = text.trimStart()
        fun of(kind: SubtitleKind, t: String) = SideSubtitle(name, language, kind, t)
        return when {
            start.startsWith("WEBVTT") -> of(SubtitleKind.VTT, start)
            start.startsWith("[Script Info]", ignoreCase = true) || Regex("(?m)^Dialogue:").containsMatchIn(start) -> of(SubtitleKind.ASS, start)
            SRT_TIME.containsMatchIn(start) -> of(SubtitleKind.SRT, start)
            MICRO.containsMatchIn(start) -> of(SubtitleKind.SRT, microDvd(start, frameRate))
            VIEWER.containsMatchIn(start) -> of(SubtitleKind.SRT, subViewer(start))
            else -> null
        }
    }

    private const val DEFAULT_RATE = 23.976
    private val SRT_TIME = Regex("""\d+:\d\d:\d\d[,.]\d+\s*-->""")
    // su Android anche le graffe chiuse vanno protette
    private val MICRO = Regex("""(?m)^\{(\d{1,9})\}\{(\d{0,9})\}(.*)$""")
    private val VIEWER = Regex("""(?m)^(\d\d):(\d\d):(\d\d)[.,](\d\d),(\d\d):(\d\d):(\d\d)[.,](\d\d)\s*\n(.*)$""")

    // {inizio}{fine}testo|altra riga, in fotogrammi; la prima voce può dire quanti ce ne sono in un secondo
    private fun microDvd(text: String, frameRate: Double): String {
        var rate = frameRate.takeIf { it > 1 } ?: DEFAULT_RATE
        val rows = MICRO.findAll(text.replace("\r", "")).map { it.destructured }.toList()
        rows.firstOrNull()?.let { (a, _, t) -> if (a.toLong() <= 1) t.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it in 5.0..200.0 }?.let { rate = it } }
        return srt(rows.mapNotNull { (a, b, t) ->
            if (t.trim().replace(',', '.').toDoubleOrNull() != null && a.toLong() <= 1) return@mapNotNull null
            val from = a.toLong() / rate
            Triple(from, b.toLongOrNull()?.div(rate) ?: (from + 4), t.replace(Regex("""\{[a-zA-Z]:[^}]*\}"""), "").replace('|', '\n'))
        })
    }

    private fun subViewer(text: String) = srt(VIEWER.findAll(text.replace("\r", "")).map { m ->
        fun at(i: Int) = m.groupValues.let { it[i].toInt() * 3600 + it[i + 1].toInt() * 60 + it[i + 2].toInt() + it[i + 3].toInt() / 100.0 }
        Triple(at(1), at(5), m.groupValues[9].replace("[br]", "\n", ignoreCase = true))
    }.toList())

    private fun srt(rows: List<Triple<Double, Double, String>>) = buildString {
        rows.forEachIndexed { i, (from, to, t) -> append("${i + 1}\n${stamp(from)} --> ${stamp(to)}\n${t.trim()}\n\n") }
    }

    private fun stamp(seconds: Double): String {
        val ms = Math.round(seconds * 1000)
        return "%02d:%02d:%02d,%03d".format(Locale.ROOT, ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)
    }
}
