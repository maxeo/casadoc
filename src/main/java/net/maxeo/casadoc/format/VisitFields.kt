package net.maxeo.casadoc.format

import androidx.annotation.StringRes
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText

/** I controlli sui campi di visit.json, uguali per tutte le versioni: l'errore dice dove, contando da 1. */
internal object VisitFields {
    private val ID = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,63}")

    fun fail(@StringRes problem: Int, vararg args: Any): Nothing =
        throw CasadocException(UiText(R.string.format_detail, CasadocFormat.VISIT, UiText(problem, *args)))

    fun list(v: JsonObject, field: String, where: String = field): List<JsonValue> {
        val x = v[field] ?: return emptyList()
        return (x as? JsonArray ?: fail(R.string.format_a_list, where)).items
    }

    fun <T> objects(v: JsonObject, field: String, ids: Boolean = false, at: String = field, convert: (JsonObject, String) -> T): List<T> {
        val seen = HashSet<String>()
        return list(v, field, at).mapIndexed { i, x ->
            val where = "$at.${i + 1}"
            if (x !is JsonObject) fail(R.string.format_an_object, where)
            if (ids) {
                val id = x["id"].text
                if (id == null || !ID.matches(id) || !seen.add(id)) fail(R.string.format_id_invalid, where)
            }
            convert(x, where)
        }
    }

    fun text(x: JsonValue?, where: String, max: Int): String? {
        if (x == null) return null
        val s = x.text
        if (s == null || s.length > max) fail(R.string.format_text_max, where, max)
        return s
    }

    fun required(x: JsonValue?, where: String, max: Int): String {
        val s = x.text
        if (s == null || s.length > max || s.isBlank()) fail(R.string.format_text_required, where, max)
        return s
    }

    // breve, su una riga, senza spazi in testa e in coda
    fun line(x: JsonValue?, where: String, max: Int): String {
        val s = x.text
        if (s.isNullOrEmpty() || s.length > max || s.trim() != s || s.any { it.isISOControl() })
            fail(R.string.format_text_line, where, max)
        return s
    }

    fun number(x: JsonValue?, where: String): Double? {
        if (x == null) return null
        val n = (x as? JsonNumber)?.double
        if (n == null || n < 0 || !n.isFinite()) fail(R.string.format_number_from_zero, where)
        return n
    }

    fun day(x: JsonValue?, where: String, from: String? = null): String {
        val s = x.text
        if (s == null || s.length != 10 || !CasadocFormat.validDate(s) || from != null && s < from)
            if (from != null) fail(R.string.format_day_after, where, from) else fail(R.string.format_day, where)
        return s
    }

    /** L'id facoltativo di una sezione o di un dettaglio, che serve solo a chi ha scritto il file: unico in [seen]. */
    fun key(x: JsonValue?, where: String, seen: MutableSet<String>) {
        if (x == null) return
        val s = x.text
        if (s == null || !ID.matches(s) || !seen.add(s)) fail(R.string.format_section_key, where)
    }

    fun finite(x: JsonValue?, where: String): Double {
        val n = (x as? JsonNumber)?.double
        if (n == null || !n.isFinite()) fail(R.string.format_a_number, where)
        return n
    }
}
