package net.maxeo.casadoc.format

import androidx.annotation.StringRes
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import java.time.LocalDate
import java.util.Locale

/** Minuti e secondi: «05:07», «75:12». */
fun clock(seconds: Double): String {
    val t = if (seconds.isFinite()) maxOf(0L, seconds.toLong()) else 0L
    return "%02d:%02d".format(Locale.ROOT, t / 60, t % 60)
}

/** «14 novembre 2026» da una data del formato (l'ora, se c'è, non si guarda). */
fun longDay(date: String): String =
    runCatching { Formats.longDate(LocalDate.parse(date.take(10))) }.getOrDefault(date)

enum class DialogueVersion(val id: String, @StringRes val label: Int) {
    CLEAN("ripulito", R.string.library_dialogue_clean), VERBATIM("fedele", R.string.library_dialogue_verbatim);

    /** Il testo dell'intervento in questa versione, o nell'altra se manca. */
    fun of(t: Visit.Turn): String = (if (this == CLEAN) t.clean ?: t.verbatim else t.verbatim ?: t.clean).orEmpty()
}

/** Il dialogo da solo, come testo o come JSON «casa-dialogo» (docs/casadoc-format.md, §8). */
class Dialogue(private val manifest: Manifest, private val visit: Visit) {
    private val names = visit.people.associate { it.id to it.name }
    private val many = manifest.audio.size > 1

    /** Le versioni che ci sono davvero. */
    fun versions(): List<DialogueVersion> = DialogueVersion.entries.filter { v ->
        visit.turns.any { !(if (v == DialogueVersion.CLEAN) it.clean else it.verbatim).isNullOrBlank() }
    }

    fun text(v: DialogueVersion): String {
        fun lines(turns: List<Visit.Turn>) = turns.joinToString("\n") { t ->
            "[${clock(t.start)}] ${names[t.person]}: ${v.of(t).trim().replace(LINE_BREAKS, " ")}"
        }
        val parts = if (many) manifest.audio.map { it.title to visit.turnsOf(it.id, true) }.filter { it.second.isNotEmpty() }
            .map { (title, turns) -> "$title\n\n${lines(turns)}" }
        else listOf(lines(visit.turnsOf(null, false)))
        val head = listOfNotNull(manifest.title, manifest.date?.let(::longDay), tr(v.label)).joinToString("\n")
        return "$head\n\n${parts.joinToString("\n\n")}\n"
    }

    fun json(v: DialogueVersion): String {
        val turns = if (many) manifest.audio.flatMap { visit.turnsOf(it.id, true) } else visit.turnsOf(null, false)
        return Json.write(JsonObject(
            "formato" to JsonText("casa-dialogo"),
            "versione" to JsonNumber(1L),
            "titolo" to JsonText(manifest.title),
            "data" to manifest.date?.let(::JsonText),
            "dialogo" to JsonText(v.id),
            "persone" to JsonArray(visit.people.map { JsonObject("id" to JsonText(it.id), "nome" to JsonText(it.name)) }),
            "registrazioni" to if (!many) null else JsonArray(manifest.audio.map {
                JsonObject("id" to JsonText(it.id), "titolo" to JsonText(it.title), "inizio" to JsonText(it.start))
            }),
            "interventi" to JsonArray(turns.map { t ->
                JsonObject("audio" to if (many) t.audio?.let(::JsonText) else null,
                    "inizio_s" to JsonNumber(t.start), "fine_s" to JsonNumber(t.end), "persona" to JsonText(t.person),
                    "nome" to JsonText(names[t.person].orEmpty()), "testo" to JsonText(v.of(t)))
            }),
        ))
    }

    private companion object {
        // gli spazi attorno agli a capo: al più 200 di seguito, così un testo fatto di soli spazi non costa tempo
        val LINE_BREAKS = Regex("[ \\t\\r]{0,200}\\n\\s{0,200}")
    }
}
