package net.maxeo.casadoc.format

import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.VisitFields.fail
import net.maxeo.casadoc.format.VisitFields.list
import net.maxeo.casadoc.format.VisitFields.number
import net.maxeo.casadoc.format.VisitFields.objects
import net.maxeo.casadoc.format.VisitFields.required
import net.maxeo.casadoc.format.VisitFields.text
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr

/** Una visita registrata: visit.json, controllato con le regole della specifica (§8). */
class Visit(
    val meetingType: String?,
    val summary: String?,
    val notes: List<String>,
    val todos: List<Todo>,
    val sections: List<VisitSection>,
    val people: List<Person>,
    val turns: List<Turn>,
    /** Id di una registrazione del manifesto → la sua copia per l'ascolto («audio/…»). */
    val listening: Map<String, String>,
) {
    data class Todo(val id: String, val text: String, val date: String?, val done: Boolean)
    data class Person(val id: String, val name: String, val role: String?, val color: String?)
    data class Turn(
        val id: String, val person: String, val audio: String?,
        val start: Double, val end: Double, val clean: String?, val verbatim: String?,
    )

    /** Gli interventi in ordine di tempo; con più registrazioni solo quelli di [recording] (i tempi partono dal suo inizio). */
    fun turnsOf(recording: String?, many: Boolean): List<Turn> =
        turns.filter { !many || it.audio == recording }.sortedBy { it.start }

    companion object {
        internal const val MAX_LONG = 20_000
        private val COLOR = Regex("#[0-9a-fA-F]{6}")

        fun json(data: ByteArray): JsonObject = try {
            Json.parse(CasadocFormat.utf8(data, CasadocFormat.VISIT)) as? JsonObject ?: fail(R.string.format_json_object)
        } catch (e: JsonException) {
            fail(R.string.format_json_invalid)
        }

        fun parse(data: ByteArray, manifest: Manifest): Visit = of(json(data), manifest)

        fun of(v: JsonObject, manifest: Manifest): Visit {
            if (manifest.unknownFeatures.isNotEmpty())
                throw CasadocException(UiText(R.string.format_visit_needs, manifest.unknownFeatures.joinToString { tr(R.string.library_quoted, it) }))
            val version = v["version"] as? JsonNumber ?: fail(R.string.format_visit_version_missing)
            if (version.double != 1.0 && version.double != 2.0) fail(R.string.format_visit_version, version.raw)
            val audio = manifest.audio.map { it.id }.toSet()

            val notes = list(v, "notes").mapIndexed { i, x -> required(x, "notes.${i + 1}", MAX_LONG) }
            val todos = objects(v, "todos", ids = true) { x, w ->
                val date = text(x["when"], "$w.when", 40)
                if (date != null && !CasadocFormat.validDate(date)) fail(R.string.format_when_like, "$w.when")
                val done = x.fields["done"]
                if (done != null && done !is JsonBool) fail(R.string.format_true_or_false, "$w.done")
                Todo(x["id"].text!!, required(x["text"], "$w.text", MAX_LONG), date, (done as? JsonBool)?.value == true)
            }
            val people = objects(v, "people", ids = true) { x, w ->
                val color = text(x["color"], "$w.color", 7)
                if (color != null && !COLOR.matches(color)) fail(R.string.format_detail, "$w.color", "#rrggbb")
                voice(x["voice"], "$w.voice")
                Person(x["id"].text!!, required(x["name"], "$w.name", 200), text(x["role"], "$w.role", 200), color)
            }
            val known = people.map { it.id }.toSet()
            val turns = objects(v, "turns", ids = true) { x, w ->
                val person = x["person"].text
                if (person == null || person !in known) fail(R.string.format_unknown_person, "$w.person")
                val source = x["audio"]
                if (if (source == null) audio.size > 1 else source.text !in audio)
                    fail(if (audio.size > 1) R.string.format_audio_id_required else R.string.format_audio_id, "$w.audio")
                val start = number(x["start"], "$w.start") ?: 0.0
                val end = number(x["end"], "$w.end") ?: 0.0
                if (end < start) fail(R.string.format_end_before_start, w)
                Turn(x["id"].text!!, person, source.text, start, end,
                    text(x["clean"], "$w.clean", MAX_LONG), text(x["verbatim"], "$w.verbatim", MAX_LONG))
            }
            val sections = if (version.double == 1.0) VisitV1.sections(v) else VisitSection.read(v)
            return Visit(text(v["meetingType"], "meetingType", 300), text(v["summary"], "summary", MAX_LONG), notes, todos,
                sections, people, turns, listening(v["listening"], manifest))
        }

        private fun listening(value: JsonValue?, manifest: Manifest): Map<String, String> {
            if (value == null) return emptyMap()
            if (value !is JsonObject) fail(R.string.format_listening_object)
            val files = manifest.audio.map { it.file.lowercase() }.toHashSet()
            return value.fields.mapValues { (id, x) ->
                val file = x.text
                if (manifest.audio.none { it.id == id } || file == null || !file.startsWith("audio/") ||
                    !CasadocFormat.validAudioName(file.removePrefix("audio/")) || !files.add(file.lowercase()))
                    fail(R.string.format_listening_entry, CasadocFormat.short(id))
                file
            }
        }

        private fun voice(value: JsonValue?, where: String) {
            if (value == null) return
            if (value !is JsonObject) fail(R.string.format_an_object, where)
            text(value["gender"], "$where.gender", 200)
            val pitch = value["pitch"]
            if (pitch != null && (pitch !is JsonNumber || !pitch.double.isFinite())) fail(R.string.format_a_number, "$where.pitch")
            val names = value["preferences"] ?: return
            if (names !is JsonArray || names.items.any { x -> x.text.let { it == null || it.length > 200 } })
                fail(R.string.format_names_list, "$where.preferences")
        }
    }
}
