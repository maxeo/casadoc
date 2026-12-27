package net.maxeo.casadoc.view.model

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.l10n.trCount
import net.maxeo.casadoc.view.UnreadableException
import java.io.File
import java.io.InputStream
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalTime

/** Quello che si può dire di un file STEP senza ricostruirne la forma. */
class StepCard(val facts: List<Fact>, val products: List<String>)

/** STEP: si leggono solo l'intestazione, i nomi dei pezzi e quanti solidi ci sono, un'istruzione alla volta. */
object StepReader {
    private const val MAX_STATEMENT = 1 shl 16

    fun read(file: File): StepCard = read(file.content())

    fun read(file: Content): StepCard {
        val facts = LinkedHashMap<Int, String>() // l'etichetta è una risorsa
        val products = LinkedHashSet<String>()
        var solids = 0
        var surfaces = 0
        var unit: String? = null
        var first = true
        file.stream().buffered(1 shl 16).use { input ->
            while (true) {
                val s = statement(input) ?: break
                if (first && !s.startsWith("ISO-10303-21")) throw UnreadableException(tr(R.string.model_damaged_step))
                first = false
                val body = if (s.startsWith("#")) s.substringAfter('=', "").trimStart() else s
                when {
                    body.startsWith("FILE_NAME") -> {
                        val a = arguments(body)
                        facts[R.string.common_name] = strings(a.getOrNull(0))
                        facts[R.string.card_date] = date(strings(a.getOrNull(1)))
                        facts[R.string.pdf_author] = strings(a.getOrNull(2))
                        facts[R.string.model_company] = strings(a.getOrNull(3))
                        facts[R.string.common_program] = strings(a.getOrNull(5)).ifEmpty { strings(a.getOrNull(4)) }
                    }
                    body.startsWith("FILE_DESCRIPTION") -> facts[R.string.common_description] = strings(arguments(body).getOrNull(0))
                    body.startsWith("FILE_SCHEMA") -> facts[R.string.model_format] = strings(arguments(body).getOrNull(0)).substringBefore('{').trim()
                    body.startsWith("PRODUCT(") || body.startsWith("PRODUCT (") -> if (products.size < 500) {
                        val a = arguments(body)
                        products += strings(a.getOrNull(1)).ifEmpty { strings(a.getOrNull(0)) }.ifEmpty { tr(R.string.common_unnamed) }
                    }
                    body.startsWith("MANIFOLD_SOLID_BREP") || body.startsWith("BREP_WITH_VOIDS") || body.startsWith("FACETED_BREP") -> solids++
                    body.startsWith("SHELL_BASED_SURFACE_MODEL") -> surfaces++
                    "LENGTH_UNIT" in body -> unit = unit(body, unit)
                }
            }
        }
        if (first) throw UnreadableException(tr(R.string.common_file_empty))
        unit?.let { facts[R.string.model_unit] = it }
        facts[R.string.model_solids] = quantity(solids.toLong()).let { if (surfaces > 0) trCount(R.plurals.model_solids_and_surfaces, surfaces, it, surfaces) else it }
        facts[R.string.model_pieces] = quantity(products.size.toLong())
        return StepCard(facts.filterValues { it.isNotBlank() }.map { Fact(tr(it.key), it.value.take(300)) }, products.toList())
    }

    // i pollici si dicono in termini di millimetri: se ci sono tutti e due valgono i pollici
    private fun unit(s: String, before: String?): String? = when {
        "CONVERSION_BASED_UNIT" in s -> if ("INCH" in s.uppercase()) tr(R.string.model_unit_inches) else if ("FOOT" in s.uppercase()) tr(R.string.model_unit_feet) else before
        "SI_UNIT" !in s || before != null -> before
        ".MILLI." in s -> tr(R.string.model_unit_millimeters)
        ".CENTI." in s -> tr(R.string.model_unit_centimeters)
        ".MICRO." in s -> tr(R.string.model_unit_microns)
        else -> tr(R.string.model_unit_meters)
    }

    /** Fino al punto e virgola, saltando commenti e a capo; delle istruzioni lunghissime (elenchi di punti) si tiene l'inizio. */
    private fun statement(input: InputStream): String? {
        val out = StringBuilder()
        var quoted = false
        var last = 0
        while (true) {
            var c = input.read()
            if (c < 0) return out.toString().trim().ifEmpty { null }
            if (!quoted && last == '/'.code && c == '*'.code) {
                if (out.isNotEmpty()) out.setLength(out.length - 1)
                var star = false
                while (true) {
                    c = input.read()
                    if (c < 0) return null
                    if (star && c == '/'.code) break
                    star = c == '*'.code
                }
                last = 0
                continue
            }
            if (c == '\''.code) quoted = !quoted
            if (c == ';'.code && !quoted) return out.toString().trim()
            last = c
            if (c != 10 && c != 13 && out.length < MAX_STATEMENT) out.append(c.toChar())
        }
    }

    /** Gli argomenti di primo livello di «NOME(a, b, (c, d))». */
    private fun arguments(s: String): List<String> {
        val out = ArrayList<String>()
        val now = StringBuilder()
        var depth = 0
        var quoted = false
        for (c in s.substring(s.indexOf('(') + 1)) {
            if (c == '\'') quoted = !quoted
            if (!quoted) {
                if (c == '(') depth++
                if (c == ')' && --depth < 0) break
                if (c == ',' && depth == 0) {
                    out += now.toString()
                    now.clear()
                    continue
                }
            }
            now.append(c)
        }
        return out + now.toString()
    }

    /** I testi fra apici di un argomento, uniti da una virgola. */
    private fun strings(s: String?): String = Regex("'((?:[^']|'')*)'").findAll(s.orEmpty()).map { decode(it.groupValues[1].replace("''", "'")).trim() }.filter { it.isNotEmpty() }.joinToString(", ")

    /** Le lettere accentate: «\X\E0», «\X2\00E0\X0\», «\S\`». */
    private fun decode(s: String): String {
        val wide = Regex("\\\\X2\\\\((?:[0-9A-Fa-f]{4})*)\\\\X0\\\\").replace(s) { m -> m.groupValues[1].chunked(4).map { it.toInt(16).toChar() }.joinToString("") }
        val narrow = Regex("\\\\X\\\\([0-9A-Fa-f]{2})").replace(wide) { it.groupValues[1].toInt(16).toChar().toString() }
        val shifted = Regex("\\\\S\\\\(.)").replace(narrow) { (it.groupValues[1][0].code + 128).toChar().toString() }
        // chi non segue la regola scrive in UTF-8
        return if (shifted.any { it in '\u0080'..'\u00ff' } && shifted == s) String(shifted.toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8) else shifted
    }

    /** «2024-03-01T10:20:30» come si scrive nella lingua dell'app; com'è se non è una data. */
    private fun date(s: String): String = Regex("^(\\d{4}-\\d{2}-\\d{2})(?:T(\\d{2}:\\d{2}))?").find(s)?.destructured?.let { (day, time) ->
        try {
            Formats.numericDate(LocalDate.parse(day)) + if (time.isEmpty()) "" else " ${Formats.time(LocalTime.parse(time))}"
        } catch (_: DateTimeException) {
            null
        }
    } ?: s
}
