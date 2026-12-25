package net.maxeo.casadoc.format

import androidx.annotation.StringRes
import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.CasadocFormat.MANIFEST
import net.maxeo.casadoc.l10n.UiText

/** Una voce degli elenchi audio o allegati; [raw] è l'oggetto intero, con i campi che l'app non conosce. */
class ManifestItem(val id: String, val file: String, val title: String, val raw: JsonObject) {
    val start: String get() = raw["inizio"].text.orEmpty()
    val duration: Double get() = (raw["durata_s"] as? JsonNumber)?.double ?: 0.0
    val type: String get() = raw["tipo"].text.orEmpty()
    val size: Long get() = (raw["dimensione"] as? JsonNumber)?.double?.toLong() ?: 0

    /** La cartella in cui un allegato sta dentro il casadoc, «Bollette/2026»; null in cima, o se quella scritta non va bene. */
    val folder: String? by lazy { raw["folder"].text?.takeIf(CasadocFormat::validFolder) }
}

/** Il manifesto casadoc.json controllato; [raw] intero, perché i campi sconosciuti si conservano. */
class Manifest private constructor(
    val raw: JsonObject,
    val title: String,
    val date: String?,
    val kind: String,
    val audio: List<ManifestItem>,
    val attachments: List<ManifestItem>,
    requires: List<String>,
) {
    val created: String? get() = raw["creato"].text
    val modified: String? get() = raw["modificato"].text

    /** Le funzioni richieste che l'app non conosce: se ce n'è una il documento si può solo leggere. */
    val unknownFeatures: List<String> = requires.filter { it !in CasadocFormat.KNOWN_FEATURES }

    fun bytes(): ByteArray = Json.write(raw).toByteArray()

    companion object {
        private fun fail(@StringRes problem: Int, vararg args: Any): Nothing = throw CasadocException(UiText(R.string.format_detail, MANIFEST, UiText(problem, *args)))

        fun parse(data: ByteArray): Manifest {
            val value = try {
                Json.parse(CasadocFormat.utf8(data, MANIFEST))
            } catch (e: JsonException) {
                fail(R.string.format_json_invalid)
            }
            return of(value as? JsonObject ?: fail(R.string.format_json_object))
        }

        fun of(m: JsonObject): Manifest {
            for (k in listOf("formato", "titolo", "data", "lingua", "creato", "modificato", "tipologia"))
                if (m[k] != null && m[k] !is JsonText) fail(R.string.format_must_be_text, k)
            if (m["formato"].text != "casadoc") fail(R.string.format_must_be_casadoc)
            val version = (m["versione"] as? JsonNumber)?.double ?: 0.0
            if (version < 1 || version % 1.0 != 0.0) fail(R.string.format_version_whole)
            if (version > CasadocFormat.VERSION)
                throw CasadocException(UiText(R.string.format_newer_version, JsonNumber(version).raw, CasadocFormat.VERSION))
            val title = title(m, null)
            val date = m["data"].text
            if (date != null && !CasadocFormat.validDate(date)) fail(R.string.format_date_like)
            val kind = m["tipologia"].text ?: CasadocFormat.KIND_NOTES
            if (!CasadocFormat.validKind(kind)) fail(R.string.format_kind_lowercase)
            val requires = features(m, "richiede")
            features(m, "usa")
            val audio = items(m, "audio", "audio") { x ->
                if (!CasadocFormat.validAudioName(x.file.removePrefix("audio/")))
                    fail(R.string.format_audio_file, x.id)
                if (!CasadocFormat.validInstant(x.start)) fail(R.string.format_audio_start, x.id)
                val seconds = (x.raw["durata_s"] as? JsonNumber)?.double
                if (seconds == null || seconds < 0 || !seconds.isFinite()) fail(R.string.format_audio_length, x.id)
            }
            val attachments = items(m, "allegati", "attachments") { x ->
                if (!CasadocFormat.validAttachmentName(x.file.removePrefix("attachments/")))
                    fail(R.string.format_attachment_file, x.id)
                if (!CasadocFormat.validMime(x.type)) fail(R.string.format_attachment_type, x.id)
                val size = (x.raw["dimensione"] as? JsonNumber)?.double
                if (size == null || size < 0 || size % 1.0 != 0.0) fail(R.string.format_attachment_size, x.id)
                if (!CasadocFormat.validInstant(x.raw["aggiunto"].text.orEmpty()))
                    fail(R.string.format_attachment_added, x.id)
            }
            return Manifest(m, title, date, kind, audio, attachments, requires)
        }

        private fun title(o: JsonObject, where: String?): String {
            val t = o["titolo"].text?.trim().orEmpty()
            if (t.length !in 1..CasadocFormat.MAX_TITLE) {
                if (where == null) fail(R.string.format_title_length, CasadocFormat.MAX_TITLE)
                fail(R.string.format_detail, where, UiText(R.string.format_title_length, CasadocFormat.MAX_TITLE))
            }
            return t
        }

        private fun features(m: JsonObject, field: String): List<String> {
            val list = m[field] ?: return emptyList()
            val names = (list as? JsonArray)?.items?.map { it.text }
            if (names == null || names.any { it == null || !CasadocFormat.validFeature(it) })
                fail(R.string.format_feature_list, field)
            return names.filterNotNull()
        }

        private fun items(m: JsonObject, list: String, folder: String, check: (ManifestItem) -> Unit): List<ManifestItem> {
            val array = m[list] ?: return emptyList()
            if (array !is JsonArray) fail(R.string.format_must_be_list, list)
            val ids = HashSet<String>()
            val files = HashSet<String>()
            return array.items.map { o ->
                if (o !is JsonObject) fail(R.string.format_items_objects, list)
                val id = o["id"].text.orEmpty()
                if (!CasadocFormat.validItemId(id) || !ids.add(id)) fail(R.string.format_id_invalid, list)
                val file = o["file"].text.orEmpty()
                if (!file.startsWith("$folder/") || !files.add(file.lowercase())) fail(R.string.format_item_file, list, id, folder)
                ManifestItem(id, file, title(o, "$list $id"), o).also(check)
            }
        }
    }
}
