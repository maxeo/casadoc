package net.maxeo.casadoc.view.card

import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.JsonArray
import net.maxeo.casadoc.format.JsonBool
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.JsonValue
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.ooxml.OfficePackage
import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

/** Le parole della tessera nella lingua dell'app: i nomi in pass.json si cercano in it.lproj/pass.strings (o es, fr…), poi in inglese. */
internal class PassStrings(pack: OfficePackage) {
    /** Le cartelle da cui prendere parole e immagini, dalla preferita; l'ultima è quella principale. */
    val folders: List<String> = pack.names.map { it.substringBefore('/') }.filter { it.endsWith(".lproj", true) }.distinct()
        .sortedBy { f -> PREFERRED.indexOf(f.lowercase().substringBefore(".lproj").take(2)).let { if (it < 0) PREFERRED.size else it } }.take(1) + ""

    private val words = HashMap<String, String>()

    init {
        val name = folders.first().let { if (it.isEmpty()) "pass.strings" else "$it/pass.strings" }
        if (pack.size(name) < 1 shl 20) pack.bytes(name)?.let(::decode)?.let { s -> for (m in PAIR.findAll(s)) words[unescape(m.groupValues[1])] = unescape(m.groupValues[2]) }
    }

    operator fun get(s: String) = words[s] ?: s

    // spesso è in UTF-16 senza dirlo
    private fun decode(b: ByteArray) = if (b.size > 3 && b[0] != 0.toByte() && b[1] == 0.toByte()) String(b, Charsets.UTF_16LE) else if (b.size > 3 && b[0] == 0.toByte()) String(b, Charsets.UTF_16BE) else Cards.decode(b)

    private fun unescape(s: String) = s.replace("\\n", "\n").replace("\\\"", "\"").replace("\\\\", "\\")

    private companion object {
        val PREFERRED get() = listOf(Formats.locale.language, "en")
        val PAIR = Regex(""""([^"\\]*+(?:\\.[^"\\]*+)*+)"\s*=\s*"([^"\\]*+(?:\\.[^"\\]*+)*+)"\s*;""", RegexOption.DOT_MATCHES_ALL)
    }
}

/** Un campo della tessera, col valore già scritto nella lingua dell'app. */
internal class PassField(val label: String, val value: String)

/** Legge i campi di pass.json; le ore si dicono nel fuso [home], tranne dove la tessera chiede di no. */
internal class PassFields(private val strings: PassStrings, private val home: ZoneId) {
    fun read(o: JsonObject?, name: String): List<PassField> = (o?.get(name) as? JsonArray)?.items.orEmpty().filterIsInstance<JsonObject>().take(MAX_FIELDS).mapNotNull { f ->
        val value = value(f)
        val label = strings[f["label"].text.orEmpty()]
        if (value.isBlank() && label.isBlank()) null else PassField(label, value)
    }

    private fun value(f: JsonObject): String {
        // il valore «arricchito» è HTML: se ne tiene il testo, con gli indirizzi in chiaro
        f["attributedValue"].text?.let { return Cards.plain(strings[it].replace(ANCHOR) { m -> if (m.groupValues[2] == m.groupValues[1]) m.groupValues[1] else "${m.groupValues[2]} (${m.groupValues[1]})" }) }
        val v = f["value"]
        if (v is JsonNumber) return number(f, v)
        val s = (v as? JsonText)?.value ?: return ""
        val dateStyle = f["dateStyle"].text
        val timeStyle = f["timeStyle"].text
        if (dateStyle != null || timeStyle != null) moment(s, (f["ignoresTimeZone"] as? JsonBool)?.value == true)?.let { t ->
            val date = if (dateStyle == NONE || dateStyle == null && timeStyle != null) null else if (dateStyle == "PKDateStyleFull") Formats.fullDate(t.toLocalDate()) else Formats.writtenDate(t.toLocalDate())
            val time = if (timeStyle == NONE || timeStyle == null) null else Formats.time(t.toLocalTime())
            return if (date != null && time != null) tr(R.string.common_moment, date, time) else date ?: time ?: s
        }
        return strings[s]
    }

    private fun number(f: JsonObject, n: JsonNumber): String {
        val d = n.double
        val currency = f["currencyCode"].text
        return when {
            currency != null -> money(d, currency)
            f["numberStyle"].text == "PKNumberStylePercent" -> "${Cards.number(d * 100, 0)}%"
            f["numberStyle"].text == null -> n.raw.replace('.', Formats.symbols.decimalSeparator)
            d % 1.0 == 0.0 -> Cards.number(d, 0)
            else -> Cards.number(d, 2)
        }
    }

    fun moment(s: String, ignoreZone: Boolean = false): LocalDateTime? = try {
        val t = OffsetDateTime.parse(if (SHORT.matches(s)) s.replace(ZONE, ":00$0") else s)
        if (ignoreZone) t.toLocalDateTime() else t.atZoneSameInstant(home).toLocalDateTime()
    } catch (e: DateTimeException) {
        null
    }

    companion object {
        private const val MAX_FIELDS = 60
        private const val NONE = "PKDateStyleNone"
        private val ANCHOR = Regex("""<a\s[^>]*href\s*=\s*["']([^"']*)["'][^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

        // «2026-03-03T10:00+01:00», senza i secondi
        private val SHORT = Regex("""\d{4}-\d\d-\d\dT\d\d:\d\d(Z|[+-]\d\d:?\d\d)""")
        private val ZONE = Regex("""(Z|[+-]\d\d:?\d\d)$""")

        fun money(n: Double, currency: String) = "${Cards.number(n, 2)} ${if (currency.equals("EUR", true)) "€" else currency}"

        /** «rgb(12, 34, 56)» o «#0c2238» come numero; null se è scritto in un altro modo. */
        fun color(v: JsonValue?): Int? {
            val s = v.text?.trim() ?: return null
            RGB.matchEntire(s)?.let { m -> return m.groupValues.drop(1).fold(0) { n, c -> n * 256 + minOf(255, c.toInt()) } }
            return if (HEX.matches(s)) s.drop(1).toInt(16) else null
        }

        private val RGB = Regex("""rgba?\(\s*(\d{1,3})\s*,\s*(\d{1,3})\s*,\s*(\d{1,3})\s*(?:,[^)]*)?\)""", RegexOption.IGNORE_CASE)
        private val HEX = Regex("""#[0-9a-fA-F]{6}""")
    }
}
