package net.maxeo.casadoc.view.sheet.format

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import java.util.concurrent.ConcurrentHashMap

/** Il testo di una cella come lo scrive il suo formato, col colore CSS che il formato impone (`[Red]`), se c'è. */
class Formatted(val text: String, val color: String?)

/**
 * I formati dei numeri di Excel. I codici sono come nel file (`.` per i decimali, `,` per le migliaia), il risultato
 * è scritto come nella lingua dell'app: la cache tiene solo i codici scomposti, che non dipendono dalla lingua.
 */
object NumberFormat {
    private const val GENERAL = "General"
    private const val MAX_CODE = 1024
    private const val MAX_CACHE = 2000

    private val cache = ConcurrentHashMap<String, List<FormatSection>>()

    fun format(value: Double, code: String?, date1904: Boolean = false): Formatted {
        if (value.isNaN() || value.isInfinite()) return Formatted(tr(R.string.office_error_number), null)
        val sections = parse(if (code.isNullOrBlank()) GENERAL else code)
        val count = minOf(sections.size, 3)
        val index = (0 until count).firstOrNull { matches(sections[it], it, count, value) } ?: (count - 1)
        val section = sections[index]
        // la sezione dei negativi mette il segno da sé
        val minus = value < 0 && !(index == 1 && section.condition == null)
        return Formatted(when (section.kind) {
            FormatSection.Kind.DATE -> DateRenderer.render(section, value, date1904)
            FormatSection.Kind.TEXT -> (if (value < 0) "-" else "") + NumberRenderer.general(Math.abs(value))
            else -> (if (minus) "-" else "") + NumberRenderer.render(section, Math.abs(value))
        }, section.color)
    }

    fun formatText(text: String, code: String?): Formatted {
        if (code.isNullOrBlank()) return Formatted(text, null)
        val sections = parse(code)
        val section = sections.getOrNull(3) ?: sections.singleOrNull()?.takeIf { it.kind == FormatSection.Kind.TEXT } ?: return Formatted(text, null)
        return Formatted(buildString {
            for (t in section.tokens) when (t.kind) {
                TokenKind.PLACEHOLDER, TokenKind.GENERAL -> append(text)
                TokenKind.LITERAL -> append(t.text)
                else -> {}
            }
        }, section.color)
    }

    /** I codici della data breve e di quella estesa, nell'ordine della lingua dell'app («dd/mm/yyyy»). */
    val shortDate: String get() = DateWords.current.shortDate
    val longDate: String get() = DateWords.current.longDate
    val shortMoment: String get() = "$shortDate hh:mm"

    /** Il codice del formato predefinito [id], con le date nell'ordine della lingua dell'app; null se non è predefinito. */
    fun builtIn(id: Int): String? = BUILT_IN[id] ?: when (id) {
        14, in 27..31, in 34..36, in 50..58 -> shortDate
        22 -> shortMoment
        32, 33 -> "h:mm:ss"
        else -> null
    }

    private fun matches(section: FormatSection, index: Int, count: Int, value: Double): Boolean {
        section.condition?.let { return it.matches(value) }
        return when {
            index == count - 1 -> true
            index == 1 -> value < 0
            count == 2 -> value >= 0
            else -> value > 0
        }
    }

    private fun parse(written: String): List<FormatSection> {
        val code = FormatParser.resolve(written)
        cache[code]?.let { return it }
        // un file può inventarsi quanti codici vuole
        if (cache.size >= MAX_CACHE) cache.clear()
        return FormatParser.parse(if (code.length > MAX_CODE) GENERAL else code).also { cache[code] = it }
    }

    private val BUILT_IN = mapOf(
        0 to GENERAL, 1 to "0", 2 to "0.00", 3 to "#,##0", 4 to "#,##0.00",
        5 to "#,##0 \"€\";-#,##0 \"€\"", 6 to "#,##0 \"€\";[Red]-#,##0 \"€\"",
        7 to "#,##0.00 \"€\";-#,##0.00 \"€\"", 8 to "#,##0.00 \"€\";[Red]-#,##0.00 \"€\"",
        9 to "0%", 10 to "0.00%", 11 to "0.00E+00", 12 to "# ?/?", 13 to "# ??/??",
        15 to "d-mmm-yy", 16 to "d-mmm", 17 to "mmm-yy",
        18 to "h:mm AM/PM", 19 to "h:mm:ss AM/PM", 20 to "h:mm", 21 to "h:mm:ss",
        37 to "#,##0;-#,##0", 38 to "#,##0;[Red]-#,##0", 39 to "#,##0.00;-#,##0.00", 40 to "#,##0.00;[Red]-#,##0.00",
        41 to "#,##0;-#,##0;\"-\"", 42 to "#,##0 \"€\";-#,##0 \"€\";\"-\"",
        43 to "#,##0.00;-#,##0.00;\"-\"", 44 to "#,##0.00 \"€\";-#,##0.00 \"€\";\"-\"",
        45 to "mm:ss", 46 to "[h]:mm:ss", 47 to "mm:ss.0", 48 to "##0.0E+0", 49 to "@",
    )
}
