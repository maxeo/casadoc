package net.maxeo.casadoc.code

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Che cosa c'è scritto in un codice. Il testo viene da fuori e non ci si fida: si riconosce solo quello che ha la forma giusta, il resto è
 * testo. Niente qui apre qualcosa: lo fa solo chi usa l'app, toccando un pulsante.
 */
internal sealed interface CodeContent {
    /** Un indirizzo http o https: l'unico che si può aprire. */
    data class Link(val url: String) : CodeContent

    /** Un indirizzo di un altro tipo: si mostra soltanto. */
    data class Address(val value: String) : CodeContent

    data class Wifi(val name: String, val password: String, val security: String, val hidden: Boolean) : CodeContent {
        override fun toString() = "Wifi"
    }

    data class Contact(
        val name: String = "", val phones: List<String> = emptyList(), val emails: List<String> = emptyList(),
        val company: String = "", val address: String = "", val title: String = "", val note: String = "",
    ) : CodeContent

    data class Event(
        val summary: String = "", val start: Long? = null, val end: Long? = null, val allDay: Boolean = false,
        val location: String = "", val description: String = "",
    ) : CodeContent

    data class Email(val to: String, val subject: String = "", val body: String = "") : CodeContent
    data class Phone(val number: String) : CodeContent
    data class Sms(val number: String, val body: String = "") : CodeContent
    data class Location(val latitude: Double, val longitude: Double) : CodeContent
    data class Product(val number: String) : CodeContent
    data class Text(val text: String) : CodeContent

    companion object {
        fun of(text: String, format: CodeFormat): CodeContent {
            if (format.product) return Product(text)
            val t = text.trim()
            val scheme = SCHEME.find(t)?.groupValues?.get(1)?.lowercase() ?: ""
            return when {
                scheme == "http" || scheme == "https" -> link(t)
                scheme == "wifi" -> wifi(t.substring(5)) ?: Text(text)
                t.startsWith("BEGIN:VCARD", true) -> vcard(t)
                scheme == "mecard" -> mecard(t.substring(7))
                t.startsWith("BEGIN:VEVENT", true) || t.startsWith("BEGIN:VCALENDAR", true) -> event(t)
                scheme == "mailto" -> mailto(t.substring(7)) ?: Text(text)
                scheme == "matmsg" -> matmsg(t.substring(7)) ?: Text(text)
                scheme == "tel" -> number(t.substring(4))?.let(::Phone) ?: Text(text)
                scheme == "sms" || scheme == "smsto" -> sms(t.substring(scheme.length + 1)) ?: Text(text)
                scheme == "geo" -> geo(t.substring(4)) ?: Text(text)
                scheme == "urlto" -> t.substring(6).substringAfter(':').let { if (WEB.matches(it)) link(it) else Text(text) }
                // «schema:qualcosa» senza spazi è un indirizzo; «Nota: ciao» è una frase
                scheme.isNotEmpty() && t.none { it.isWhitespace() } && t.length > scheme.length + 1 -> Address(t)
                else -> Text(text)
            }
        }

        private val SCHEME = Regex("^([A-Za-z][A-Za-z0-9+.-]+):")
        private val WEB = Regex("(?i)https?://[^\\s/?#]+\\S*")

        // con spazi, caratteri di controllo o che cambiano il verso della scrittura l'indirizzo che si legge può non essere quello che si apre
        private fun link(t: String): CodeContent =
            if (WEB.matches(t) && t.indices.none { hidden(t.codePointAt(it)) }) Link(t) else Address(t)

        /** Il testo da mostrare: i caratteri che ne cambiano il verso o non si vedono diventano un segno, così niente si traveste. */
        fun visible(text: String) = buildString {
            var i = 0
            var before = 0
            while (i < text.length) {
                val point = text.codePointAt(i)
                i += Character.charCount(point)
                val after = if (i < text.length) text.codePointAt(i) else 0
                if (point == '\n'.code || point == '\t'.code || !hidden(point) || composes(before, point, after)) appendCodePoint(point) else append('\uFFFD')
                before = point
            }
        }

        private fun hidden(point: Int) = Character.isISOControl(point) || Character.getType(point) == Character.FORMAT.toInt()

        // le sole emoji fatte di più pezzi: due figure unite (👩‍🚒) e le bandiere scritte a lettere dopo quella nera
        private fun composes(before: Int, point: Int, after: Int) = when (point) {
            0x200D -> pictured(before) && pictured(after)
            in 0xE0020..0xE007F -> before == 0x1F3F4 || before in 0xE0020..0xE007E
            else -> false
        }

        // una figura, il suo colore della pelle, o il segno che la vuole disegnata come figura
        private fun pictured(point: Int) = point == 0xFE0F || Character.getType(point).let {
            it == Character.OTHER_SYMBOL.toInt() || it == Character.MODIFIER_SYMBOL.toInt()
        }

        // i campi «K:valore;» di WIFI, MECARD e MATMSG, con «\» davanti ai caratteri che hanno un senso
        private fun fields(body: String): List<Pair<String, String>> {
            val out = ArrayList<Pair<String, String>>()
            val part = StringBuilder()
            var key: String? = null
            var escaped = false
            for (c in body) when {
                escaped -> {
                    part.append(c)
                    escaped = false
                }
                c == '\\' -> escaped = true
                c == ':' && key == null -> {
                    key = part.toString().uppercase()
                    part.clear()
                }
                c == ';' -> {
                    key?.let { out += it to part.toString() }
                    key = null
                    part.clear()
                }
                else -> part.append(c)
            }
            key?.let { out += it to part.toString() }
            return out
        }

        private fun wifi(body: String): Wifi? {
            val f = fields(body).toMap()
            val name = f["S"]?.takeIf { it.isNotEmpty() } ?: return null
            val security = f["T"].orEmpty()
            return Wifi(name, f["P"].orEmpty(), if (security.equals("nopass", true)) "" else security, f["H"].equals("true", true))
        }

        private fun mecard(body: String): Contact {
            val f = fields(body)
            fun all(k: String) = f.filter { it.first == k }.map { it.second }.filter { it.isNotBlank() }
            fun one(k: String) = all(k).firstOrNull().orEmpty()
            // il nome in MECARD è «Cognome,Nome»
            val name = one("N").split(',', limit = 2).map { it.trim() }.filter { it.isNotEmpty() }.reversed().joinToString(" ")
            return Contact(name, all("TEL"), all("EMAIL"), one("ORG"), one("ADR"), one("TITLE"), one("NOTE"))
        }

        // le righe di vCard e iCalendar: quelle che cominciano con uno spazio continuano la precedente
        private fun lines(text: String): List<Pair<String, String>> {
            val joined = ArrayList<StringBuilder>()
            for (line in text.split(Regex("\r\n|\r|\n"))) {
                if ((line.startsWith(' ') || line.startsWith('\t')) && joined.isNotEmpty()) joined.last().append(line, 1, line.length)
                else joined += StringBuilder(line)
            }
            return joined.mapNotNull {
                val at = it.indexOf(":")
                if (at < 0) null else it.substring(0, at).uppercase() to it.substring(at + 1)
            }
        }

        private fun unescaped(v: String) = Regex("\\\\(.)").replace(v) { if (it.groupValues[1].equals("n", true)) "\n" else it.groupValues[1] }

        // «TEL;TYPE=cell» e «item1.TEL» sono TEL
        private fun name(key: String) = key.substringBefore(';').substringAfterLast('.')

        private fun vcard(text: String): Contact {
            val f = lines(text).map { name(it.first) to it.second }
            fun all(k: String) = f.filter { it.first == k }.map { unescaped(it.second).trim() }.filter { it.isNotEmpty() }
            fun parts(v: String) = v.split(Regex("(?<!\\\\);")).map { unescaped(it).trim() }.filter { it.isNotEmpty() }
            val name = all("FN").firstOrNull()
                ?: f.firstOrNull { it.first == "N" }?.second?.let { parts(it).take(2).reversed().joinToString(" ") }.orEmpty()
            fun joined(k: String, by: String) = f.firstOrNull { it.first == k }?.second?.let { parts(it).joinToString(by) }.orEmpty()
            return Contact(name, all("TEL").map { it.removePrefix("tel:") }, all("EMAIL"), joined("ORG", ", "), joined("ADR", ", "),
                all("TITLE").firstOrNull().orEmpty(), all("NOTE").firstOrNull().orEmpty())
        }

        private fun event(text: String): Event {
            val all = lines(text)
            val from = all.indexOfFirst { name(it.first) == "BEGIN" && it.second.equals("VEVENT", true) }.coerceAtLeast(0)
            val f = all.drop(from).map { name(it.first) to it.second }.distinctBy { it.first }.toMap()
            fun one(k: String) = f[k]?.let(::unescaped)?.trim().orEmpty()
            val start = f["DTSTART"]?.trim()
            return Event(one("SUMMARY"), start?.let(::moment), f["DTEND"]?.trim()?.let(::moment), start?.length == 8, one("LOCATION"), one("DESCRIPTION"))
        }

        // «20260131», «20260131T1830» o con la Z dell'ora universale; una data sola vale a mezzanotte universale, come vuole il calendario
        private fun moment(v: String): Long? = runCatching {
            if (v.length == 8) return LocalDate.parse(v, DateTimeFormatter.BASIC_ISO_DATE).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            val utc = v.endsWith("Z")
            val plain = v.removeSuffix("Z")
            val time = LocalDateTime.parse(plain, DateTimeFormatter.ofPattern(if (plain.length == 13) "yyyyMMdd'T'HHmm" else "yyyyMMdd'T'HHmmss"))
            time.atZone(if (utc) ZoneOffset.UTC else ZoneId.systemDefault()).toInstant().toEpochMilli()
        }.getOrNull()

        private val MAIL = Regex("[^\\s@<>,;?&\"]+@[^\\s@<>,;?&\"]+")

        private fun decoded(v: String) = runCatching { java.net.URLDecoder.decode(v.replace("+", "%2B"), "UTF-8") }.getOrDefault(v)

        // solo indirizzo, oggetto e testo: il resto di un «mailto» (allegati, copie nascoste) non passa
        private fun mailto(body: String): Email? {
            val to = decoded(body.substringBefore('?')).takeIf { MAIL.matches(it) } ?: return null
            val query = body.substringAfter('?', "").split('&').associate { it.substringBefore('=').lowercase() to decoded(it.substringAfter('=', "")) }
            return Email(to, query["subject"].orEmpty(), query["body"].orEmpty())
        }

        private fun matmsg(body: String): Email? {
            val f = fields(body).toMap()
            val to = f["TO"]?.takeIf { MAIL.matches(it) } ?: return null
            return Email(to, f["SUB"].orEmpty(), f["BODY"].orEmpty())
        }

        private val NUMBER = Regex("\\+?[0-9*#][0-9*#() .-]{0,30}")

        private fun number(v: String) = v.trim().takeIf { NUMBER.matches(it) }

        private fun sms(body: String): Sms? {
            val to = number(body.substringBefore(':').substringBefore('?')) ?: return null
            val text = if (':' in body) body.substringAfter(':') else decoded(body.substringAfter("body=", ""))
            return Sms(to, text)
        }

        private fun geo(body: String): Location? {
            val parts = body.substringBefore('?').substringBefore(';').split(',')
            if (parts.size < 2) return null
            val latitude = parts[0].trim().toDoubleOrNull()?.takeIf { it in -90.0..90.0 } ?: return null
            val longitude = parts[1].trim().toDoubleOrNull()?.takeIf { it in -180.0..180.0 } ?: return null
            return Location(latitude, longitude)
        }
    }
}
