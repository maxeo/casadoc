package net.maxeo.casadoc.format

import androidx.annotation.StringRes
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr

/** Una visita registrata: visit.json, controllato con le regole della specifica (§8). */
class Visit(
    val meetingType: String?,
    val summary: String?,
    val notes: List<String>,
    val todos: List<Todo>,
    val medicines: List<Medicine>,
    val vaccinations: List<Vaccination>,
    val works: List<Work>,
    val people: List<Person>,
    val turns: List<Turn>,
    /** Id di una registrazione del manifesto → la sua copia per l'ascolto («audio/…»). */
    val listening: Map<String, String>,
) {
    data class Todo(val id: String, val text: String, val date: String?, val done: Boolean)
    data class Medicine(val name: String, val decision: String?)
    data class Vaccination(val date: String, val vaccine: String, val dose: String?, val booster: String?, val batch: String?)
    data class Work(
        val date: String, val kind: String, val description: String,
        val km: Long?, val cost: Double?, val place: String?, val next: String?,
    )
    data class Person(val id: String, val name: String, val role: String?, val color: String?)
    data class Turn(
        val id: String, val person: String, val audio: String?,
        val start: Double, val end: Double, val clean: String?, val verbatim: String?,
    )

    /** Gli interventi in ordine di tempo; con più registrazioni solo quelli di [recording] (i tempi partono dal suo inizio). */
    fun turnsOf(recording: String?, many: Boolean): List<Turn> =
        turns.filter { !many || it.audio == recording }.sortedBy { it.start }

    companion object {
        private const val MAX_LONG = 20_000
        private val ID = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,63}")
        private val COLOR = Regex("#[0-9a-fA-F]{6}")
        private val WORK_KINDS =
            listOf("tagliando", "revisione", "riparazione", "gomme", "visita", "vaccino", "trattamento", "altro")

        private fun fail(@StringRes problem: Int, vararg args: Any): Nothing =
            throw CasadocException(UiText(R.string.format_detail, CasadocFormat.VISIT, UiText(problem, *args)))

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
            if (version.double != 1.0) fail(R.string.format_visit_version, version.raw)
            val audio = manifest.audio.map { it.id }.toSet()

            val notes = list(v, "notes").mapIndexed { i, x -> required(x, "notes.${i + 1}", MAX_LONG) }
            val todos = objects(v, "todos", ids = true) { x, w ->
                val date = text(x["when"], "$w.when", 40)
                if (date != null && !CasadocFormat.validDate(date)) fail(R.string.format_when_like, "$w.when")
                val done = x.fields["done"]
                if (done != null && done !is JsonBool) fail(R.string.format_true_or_false, "$w.done")
                Todo(x["id"].text!!, required(x["text"], "$w.text", MAX_LONG), date, (done as? JsonBool)?.value == true)
            }
            val medicines = objects(v, "medicines") { x, w ->
                Medicine(required(x["name"], "$w.name", 200), text(x["decision"], "$w.decision", MAX_LONG))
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
            for (field in listOf("vaccinations", "works")) if (list(v, field).size > 50) fail(R.string.format_at_most_entries, field)
            val vaccinations = objects(v, "vaccinations") { x, w ->
                val date = day(x["date"], "$w.date")
                Vaccination(date, line(x["vaccine"], "$w.vaccine", 80), x["dose"]?.let { line(it, "$w.dose", 40) },
                    x["booster"]?.let { day(it, "$w.booster", date) }, x["batch"]?.let { line(it, "$w.batch", 40) })
            }
            val works = objects(v, "works") { x, w ->
                val date = day(x["date"], "$w.date")
                val kind = x["kind"].text
                if (kind == null || kind !in WORK_KINDS) fail(R.string.format_one_of, "$w.kind", WORK_KINDS.joinToString())
                val km = number(x["km"], "$w.km")
                if (km != null && (km % 1.0 != 0.0 || km > 10_000_000)) fail(R.string.format_whole_number, "$w.km")
                Work(date, kind, line(x["description"], "$w.description", 120), km?.toLong(), number(x["cost"], "$w.cost"),
                    x["where"]?.let { line(it, "$w.where", 60) }, x["next"]?.let { day(it, "$w.next", date) })
            }
            return Visit(text(v["meetingType"], "meetingType", 300), text(v["summary"], "summary", MAX_LONG), notes, todos,
                medicines, vaccinations, works, people, turns, listening(v["listening"], manifest))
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

        private fun list(v: JsonObject, field: String): List<JsonValue> {
            val x = v[field] ?: return emptyList()
            return (x as? JsonArray ?: fail(R.string.format_a_list, field)).items
        }

        private fun <T> objects(v: JsonObject, field: String, ids: Boolean = false, convert: (JsonObject, String) -> T): List<T> {
            val seen = HashSet<String>()
            return list(v, field).mapIndexed { i, x ->
                val where = "$field.${i + 1}"
                if (x !is JsonObject) fail(R.string.format_an_object, where)
                if (ids) {
                    val id = x["id"].text
                    if (id == null || !ID.matches(id) || !seen.add(id)) fail(R.string.format_id_invalid, where)
                }
                convert(x, where)
            }
        }

        private fun text(x: JsonValue?, where: String, max: Int): String? {
            if (x == null) return null
            val s = x.text
            if (s == null || s.length > max) fail(R.string.format_text_max, where, max)
            return s
        }

        private fun required(x: JsonValue?, where: String, max: Int): String {
            val s = x.text
            if (s == null || s.length > max || s.isBlank()) fail(R.string.format_text_required, where, max)
            return s
        }

        // breve, su una riga, senza spazi in testa e in coda
        private fun line(x: JsonValue?, where: String, max: Int): String {
            val s = x.text
            if (s.isNullOrEmpty() || s.length > max || s.trim() != s || s.any { it.isISOControl() })
                fail(R.string.format_text_line, where, max)
            return s
        }

        private fun number(x: JsonValue?, where: String): Double? {
            if (x == null) return null
            val n = (x as? JsonNumber)?.double
            if (n == null || n < 0 || !n.isFinite()) fail(R.string.format_number_from_zero, where)
            return n
        }

        private fun day(x: JsonValue?, where: String, from: String? = null): String {
            val s = x.text
            if (s == null || s.length != 10 || !CasadocFormat.validDate(s) || from != null && s < from)
                if (from != null) fail(R.string.format_day_after, where, from) else fail(R.string.format_day, where)
            return s
        }
    }
}
