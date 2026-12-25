package net.maxeo.casadoc.format

import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.VisitFields.fail
import net.maxeo.casadoc.format.VisitFields.line
import net.maxeo.casadoc.format.VisitFields.objects
import net.maxeo.casadoc.format.VisitFields.required
import net.maxeo.casadoc.format.VisitFields.text
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import java.time.LocalDate

/** Una sezione di una visita, col titolo scritto nel documento: un testo ([text]) o delle voci ([items]). */
class VisitSection(val title: String, val symbol: String?, val text: String?, val items: List<Item>) {
    /** Una voce; senza [title] è una riga di un elenco semplice. */
    class Item(val title: String?, val text: String?, val date: String? = null, val details: List<Detail> = emptyList())

    /** [label] sta nel documento; il valore si scrive nella lingua del telefono. */
    class Detail(val label: String?, val value: Value) {
        fun shown(): String {
            val shown = when (value) {
                is Value.Text -> value.text
                is Value.Day -> Formats.shortDate(LocalDate.parse(value.date))
                is Value.Number -> Formats.decimal(value.number)
                is Value.Money -> Formats.euro(value.euros)
            }
            return if (label == null) shown else tr(R.string.visit_detail, label, shown)
        }
    }

    sealed interface Value {
        class Text(val text: String) : Value
        class Day(val date: String) : Value
        class Number(val number: Double) : Value
        class Money(val euros: Double) : Value
    }

    val isEmpty get() = text == null && items.isEmpty()

    /** Tutto quello che si legge, per la ricerca. */
    fun words(): List<String> = listOfNotNull(title, text) + items.flatMap { x -> listOfNotNull(x.title, x.text) + x.details.map { it.shown() } }

    companion object {
        private const val MAX_SECTIONS = 30
        private const val MAX_ITEMS = 200
        private const val MAX_DETAILS = 12
        private val TYPES = listOf("text", "list", "entries")
        private val DETAIL_TYPES = listOf("text", "date", "number", "money")

        // un'emoji sola: una bandiera, un tasto, o segni (col tono della pelle o la variante) uniti da U+200D. Stessi intervalli
        // in casadoc.mjs e nella specifica, così un file vale o non vale dappertutto
        private const val SIGN = "[\\u00A9\\u00AE\\u203C\\u2049\\u2122\\u2139\\u2194-\\u21AA\\u231A-\\u23FF\\u24C2\\u25AA-\\u25FE\\u2600-\\u27BF\\u2934\\u2935" +
            "\\u2B05-\\u2B55\\u3030\\u303D\\u3297\\u3299\\x{1F000}-\\x{1F1E5}\\x{1F200}-\\x{1FAFF}]"
        private const val PART = "$SIGN(?:\\uFE0F|[\\x{1F3FB}-\\x{1F3FF}])?(?:[\\x{E0020}-\\x{E007E}]{1,10}\\x{E007F})?"
        private val EMOJI = Regex("[\\x{1F1E6}-\\x{1F1FF}]{2}|[0-9#*]\\uFE0F?\\u20E3|$PART(?:\\u200D$PART){0,7}")

        fun read(v: JsonObject): List<VisitSection> {
            atMost(v, "sections", "sections", MAX_SECTIONS)
            val keys = HashSet<String>()
            return objects(v, "sections") { x, w ->
                val title = line(x["title"], "$w.title", 80)
                val symbol = x["symbol"]?.let { s -> s.text?.takeIf(EMOJI::matches) ?: fail(R.string.format_section_symbol, "$w.symbol") }
                VisitFields.key(x["key"], "$w.key", keys)
                val type = oneOf(x["type"], "$w.type", TYPES)
                if (type == "text") return@objects VisitSection(title, symbol, required(x["text"], "$w.text", Visit.MAX_LONG), emptyList())
                if (x["items"] == null) fail(R.string.format_a_list, "$w.items")
                atMost(x, "items", "$w.items", MAX_ITEMS)
                VisitSection(title, symbol, null, objects(x, "items", at = "$w.items") { item, at -> if (type == "list") row(item, at) else entry(item, at) })
            }
        }

        private fun row(x: JsonObject, w: String): Item {
            sources(x, w)
            return Item(null, required(x["text"], "$w.text", Visit.MAX_LONG))
        }

        private fun entry(x: JsonObject, w: String): Item {
            sources(x, w)
            atMost(x, "details", "$w.details", MAX_DETAILS)
            val keys = HashSet<String>()
            return Item(required(x["title"], "$w.title", 200), text(x["text"], "$w.text", Visit.MAX_LONG), x["date"]?.let { VisitFields.day(it, "$w.date") },
                objects(x, "details", at = "$w.details") { d, at ->
                    VisitFields.key(d["key"], "$at.key", keys)
                    val value = d["value"]
                    Detail(d["label"]?.let { line(it, "$at.label", 40) }, when (d["type"]?.let { oneOf(it, "$at.type", DETAIL_TYPES) }) {
                        "date" -> Value.Day(VisitFields.day(value, "$at.value"))
                        "number" -> Value.Number(VisitFields.finite(value, "$at.value"))
                        "money" -> Value.Money(VisitFields.finite(value, "$at.value"))
                        else -> Value.Text(line(value, "$at.value", 120))
                    })
                })
        }

        private fun oneOf(x: JsonValue?, where: String, all: List<String>): String =
            x.text?.takeIf { it in all } ?: fail(R.string.format_one_of, where, all.joinToString())

        private fun atMost(v: JsonObject, field: String, where: String, max: Int) {
            if (VisitFields.list(v, field, where).size > max) fail(R.string.format_at_most_entries, where, max)
        }

        // l'app non li usa, ma un tipo sbagliato è un errore come negli altri campi
        private fun sources(x: JsonObject, w: String) {
            val ids = x["sources"] ?: return
            if (ids !is JsonArray || ids.items.any { it !is JsonText }) fail(R.string.format_a_list, "$w.sources")
        }
    }
}
