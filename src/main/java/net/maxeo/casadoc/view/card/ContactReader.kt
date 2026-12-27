package net.maxeo.casadoc.view.card

import androidx.annotation.StringRes
import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.l10n.trCount
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import java.io.File
import java.text.Normalizer
import java.time.DateTimeException
import java.time.LocalDate

/** Biglietti da visita (vCard 2.1, 3.0 e 4.0), anche una rubrica intera. */
object ContactReader {
    private const val MAX_CONTACTS = 2000
    private const val MAX_LINES = 300
    private const val INDEX_FROM = 12

    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource {
        val lines = ContentLines(file)
        val contacts = ArrayList<Contact>()
        var total = 0
        var depth = 0
        var current: Contact? = null
        lines.forEach { line ->
            when {
                line.name == "BEGIN" && line.raw.trim().equals("VCARD", true) -> if (depth++ == 0) {
                    total++
                    current = if (total <= MAX_CONTACTS) Contact() else null
                }
                line.name == "END" && line.raw.trim().equals("VCARD", true) -> {
                    if (depth > 0) depth--
                    if (depth == 0) {
                        current?.let(contacts::add)
                        current = null
                    }
                }
                // un biglietto dentro un altro (AGENT) non si mescola al primo
                depth == 1 -> current?.let { if (it.lines.size < MAX_LINES) it.lines += line }
            }
        }
        // un file tagliato a metà mostra quello che c'è
        current?.let(contacts::add)
        if (contacts.isEmpty()) throw UnreadableException(tr(R.string.card_no_contacts))
        val warnings = if (total > MAX_CONTACTS) listOf(tr(R.string.card_contacts_cut, Formats.number(total.toLong()), Formats.number(MAX_CONTACTS.toLong()))) else emptyList()
        return ContactPage(lines, contacts.sortedBy { it.sortKey }, warnings)
    }

    private fun parts(contacts: List<Contact>): List<Pair<String, String>> {
        fun cards(some: List<IndexedValue<Contact>>) = some.joinToString("") { it.value.html(it.index) }
        val numbered = contacts.withIndex().toList()
        if (contacts.size < INDEX_FROM) return listOf((if (contacts.size == 1) contacts[0].title else tr(R.string.card_contacts)) to cards(numbered))
        val letters = numbered.groupBy { it.value.letter }
        val index = letters.keys.withIndex().joinToString("", "<nav>", "</nav>") { (i, letter) -> "<button data-go=\"$i\">$letter</button>" }
        val count = "<p class=\"count\">${trCount(R.plurals.card_contacts_count, contacts.size, Formats.number(contacts.size.toLong()))}</p>"
        return letters.entries.mapIndexed { i, (letter, some) -> letter to (if (i == 0) count + index else "") + Cards.heading(letter) + cards(some) }
    }

    private class ContactPage(private val lines: ContentLines, private val contacts: List<Contact>, warnings: List<String>) : CardPage(parts(contacts), warnings) {
        override fun resource(name: String): PageResource? {
            val line = name.removePrefix("photo/").toIntOrNull()?.let(contacts::getOrNull)?.photo ?: return null
            val bytes = lines.data(line) ?: return null
            val type = when (CasadocFormat.sniffImage(bytes)) {
                "jpg" -> "image/jpeg"
                "png" -> "image/png"
                "webp" -> "image/webp"
                else -> if (bytes.size > 4 && String(bytes, 0, 4, Charsets.ISO_8859_1) == "GIF8") "image/gif" else return null
            }
            return PageResource(type, bytes)
        }
    }
}

private class Contact {
    val lines = ArrayList<ContentLine>()

    private fun all(name: String) = lines.filter { it.name == name && it.raw.isNotBlank() }
    private fun first(name: String) = all(name).firstOrNull()

    /** Solo le foto scritte nel file: quelle in rete non si chiedono. */
    val photo by lazy { all("PHOTO").firstOrNull { it.encoded || it.raw.startsWith("data:", true) } }

    private val company by lazy { first("ORG")?.pieces(';')?.filter { it.isNotBlank() }?.joinToString(", ").orEmpty() }

    val title: String by lazy {
        val name = first("N")?.pieces(';').orEmpty()
        val written = listOf(3, 1, 2, 0, 4).mapNotNull { name.getOrNull(it)?.trim()?.takeIf(String::isNotEmpty) }.joinToString(" ")
        first("FN")?.value?.trim()?.ifBlank { null } ?: written.ifBlank { null } ?: company.ifBlank { null } ?: first("EMAIL")?.value ?: first("TEL")?.value ?: tr(R.string.common_unnamed)
    }

    val sortKey: String by lazy { Normalizer.normalize(title, Normalizer.Form.NFD).filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }.lowercase().let { if (it.firstOrNull() in 'a'..'z') it else "\uFFFF$it" } }

    val letter: String get() = sortKey[0].let { if (it in 'a'..'z') it.uppercase() else "#" }

    fun html(index: Int): String {
        val role = listOf("TITLE", "ROLE").mapNotNull { first(it)?.value }.distinct().joinToString(", ")
        val subtitle = listOf(role, company.takeIf { it != title }.orEmpty()).filter { it.isNotBlank() }.joinToString(" · ")
        val rows = ArrayList<Pair<String, String?>>()
        for (x in all("TEL")) rows += label(x, tr(R.string.card_phone)) to Cards.phone(x.value.trim().removePrefix("tel:"))
        for (x in all("EMAIL")) rows += label(x, tr(R.string.card_email)) to Cards.mail(x.value.trim().removePrefix("mailto:"))
        for (x in all("ADR")) address(x)?.let { rows += label(x, tr(R.string.common_address)) to Cards.map(it.replace('\n', ' '), it) }
        for (x in all("URL")) rows += label(x, tr(R.string.card_website)) to Cards.link(x.value.trim().let { if ("://" in it) it else "https://$it" }, x.value.trim())
        for (x in all("IMPP")) rows += tr(R.string.card_messaging) to Html.text(x.value)
        for ((name, label) in SOCIAL) for (x in all(name)) rows += (label ?: tr(R.string.card_profile)) to Html.text(x.value)
        rows += tr(R.string.card_nickname) to first("NICKNAME")?.let { Html.text(it.value) }
        rows += tr(R.string.card_birthday) to first("BDAY")?.let { Html.text(birthday(it.value)) }
        rows += tr(R.string.card_anniversary) to (first("ANNIVERSARY") ?: first("X-ANNIVERSARY"))?.let { Html.text(birthday(it.value)) }
        rows += tr(R.string.card_groups) to first("CATEGORIES")?.let { Html.text(it.pieces(',').joinToString(", ")) }
        val initials = title.split(' ').mapNotNull { w -> w.firstOrNull { it.isLetter() } }.let { listOfNotNull(it.firstOrNull(), it.drop(1).lastOrNull()) }.joinToString("").uppercase()
        val face = if (photo != null) "<img class=\"face\" loading=\"lazy\" alt=\"\" src=\"res/photo/$index\">" else "<span class=\"face\">${Html.text(initials.ifEmpty { "?" })}</span>"
        val head = "<header>$face<div><h2>${Html.text(title)}</h2>${if (subtitle.isEmpty()) "" else "<p class=\"subtitle\">${Html.text(subtitle)}</p>"}</div></header>"
        return Cards.card("", "", head + Cards.rows(rows) + all("NOTE").joinToString("") { Cards.long(it.value) }, "contact")
    }

    // il nome dato a mano nella rubrica di Apple (item1.X-ABLabel), poi il tipo
    private fun label(x: ContentLine, plain: String): String {
        val custom = if (x.group.isEmpty()) null else lines.firstOrNull { it.group == x.group && it.name == "X-ABLABEL" }?.value?.removePrefix("_\$!<")?.removeSuffix(">!\$_")?.trim()
        val known = custom?.let { TYPES[it.uppercase()] }
        if (known != null) return join(plain, known)
        val given = custom ?: x.parameter("LABEL")?.takeIf { x.name != "ADR" }
        // può essere già una delle parole che si usano qui, come «lavoro»
        if (!given.isNullOrBlank()) return TYPES.values.firstOrNull { tr(it) == given }?.let { join(plain, it) } ?: given
        val types = x.types
        return when {
            "FAX" in types -> join(tr(R.string.card_fax), listOf("WORK", "HOME").firstOrNull { it in types }?.let(TYPES::get))
            "PAGER" in types -> tr(R.string.card_pager)
            "CELL" in types || "IPHONE" in types -> join(tr(R.string.card_mobile), "WORK".takeIf { it in types }?.let(TYPES::get))
            else -> join(plain, listOf("WORK", "HOME", "MAIN").firstOrNull { it in types }?.let(TYPES::get))
        }
    }

    private fun join(what: String, @StringRes where: Int?) = if (where == null) what else tr(R.string.card_label_place, what, tr(where))

    // casella; interno; via; città; provincia; CAP; nazione
    private fun address(x: ContentLine): String? {
        val p = x.pieces(';').map { it.trim().replace("\n", ", ") }
        if (p.size < 3) return p.joinToString(" ").ifBlank { null }
        fun at(i: Int) = p.getOrElse(i) { "" }
        val town = listOf(at(5), at(3), at(4).let { if (it.length == 2) "($it)" else it }).filter { it.isNotEmpty() }.joinToString(" ")
        return listOf(at(2), at(1), at(0), town, at(6)).filter { it.isNotEmpty() }.joinToString("\n").ifBlank { null }
    }

    // 1985-04-12, 19850412, --0412 (senza l'anno), con o senza ora; il resto resta com'è scritto
    private fun birthday(s: String): String {
        val m = DAY.find(s.trim()) ?: return s
        val (year, month, day) = m.destructured
        if (month.toInt() !in 1..12 || day.toInt() !in 1..31) return s
        // 1604 è l'anno finto di chi non lo sa
        if (year == "--" || year == "1604") return Cards.day(day.toInt(), month.toInt())
        return try {
            Formats.writtenDate(LocalDate.of(year.toInt(), month.toInt(), day.toInt()))
        } catch (e: DateTimeException) {
            "${Cards.day(day.toInt(), month.toInt())} $year"
        }
    }

    private companion object {
        val DAY = Regex("""^(\d{4}|--)-?(\d{2})-?(\d{2})(?!\d)""")
        val TYPES = mapOf("WORK" to R.string.card_place_work, "HOME" to R.string.card_place_home, "MAIN" to R.string.card_place_main, "OTHER" to R.string.card_place_other, "MOBILE" to R.string.card_place_mobile, "HOMEPAGE" to R.string.card_place_personal)

        // un servizio senza nome proprio è un «profilo»
        val SOCIAL = listOf("X-SKYPE" to "Skype", "X-SKYPE-USERNAME" to "Skype", "X-JABBER" to "Jabber", "X-ICQ" to "ICQ", "X-SOCIALPROFILE" to null)
    }
}
