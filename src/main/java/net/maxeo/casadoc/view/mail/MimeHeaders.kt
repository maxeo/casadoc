package net.maxeo.casadoc.view.mail

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Il valore di un'intestazione come `text/plain; charset=utf-8`: la prima parola, minuscola, e i parametri già in chiaro. */
class HeaderValue(val value: String, val params: Map<String, String>)

/** Le intestazioni di un'email o di una sua parte, già senza pieghe. */
class MimeHeaders(private val fields: List<Pair<String, String>>) {
    val isEmpty get() = fields.isEmpty()

    fun raw(name: String): String = fields.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second.orEmpty()

    fun has(name: String) = fields.any { it.first.equals(name, ignoreCase = true) }

    fun text(name: String): String = decodeWords(raw(name)).replace(SPACES, " ").trim()

    /** Gli indirizzi di tutte le intestazioni con questo nome. */
    fun addresses(name: String): List<Address> = fields.filter { it.first.equals(name, ignoreCase = true) }.flatMap { parseAddresses(it.second) }

    fun date(): Instant? = parseDate(raw("Date"))

    fun value(name: String): HeaderValue = parseValue(raw(name))

    companion object {
        private val SPACES = Regex("\\s+")
        private val WORD = Regex("=\\?([^?\\s]+)\\?([bBqQ])\\?([^?]*)\\?=")
        private val DATE = Regex("(\\d{1,2})[\\s-]+([A-Za-z]{3})[a-z]*\\.?[\\s-]+(\\d{2,4})[\\s,]+(\\d{1,2})[:.](\\d{2})(?:[:.](\\d{2}))?(?:\\.\\d+)?\\s*([+-]\\d{4}|[A-Za-z]{1,4})?")
        private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
        private val ZONES = mapOf("EST" to -5, "EDT" to -4, "CST" to -6, "CDT" to -5, "MST" to -7, "MDT" to -6, "PST" to -8, "PDT" to -7, "CET" to 1, "CEST" to 2, "BST" to 1, "EET" to 2, "EEST" to 3)

        /** Legge righe già divise; una che comincia con uno spazio continua quella prima. */
        fun of(lines: List<ByteArray>): MimeHeaders {
            val fields = ArrayList<Pair<String, StringBuilder>>()
            for (line in lines) {
                val text = MailCharsets.decode(line)
                if (text.startsWith(' ') || text.startsWith('\t')) fields.lastOrNull()?.second?.append(' ')?.append(text.trim())
                else {
                    val colon = text.indexOf(':')
                    if (colon > 0) fields += text.substring(0, colon).trim() to StringBuilder(text.substring(colon + 1).trim())
                }
            }
            return MimeHeaders(fields.map { it.first to it.second.toString() })
        }

        /** Le parole codificate di RFC 2047. */
        fun decodeWords(s: String): String {
            if ("=?" !in s) return s
            val out = StringBuilder()
            // una lettera può essere divisa fra due parole vicine: i loro byte si decodificano insieme
            val bytes = ByteArrayOutputStream()
            var charset: Charset? = null
            var end = 0
            var after = false
            fun flush() {
                if (bytes.size() > 0) out.append(MailCharsets.decode(bytes.toByteArray(), charset))
                bytes.reset()
            }
            for (m in WORD.findAll(s)) {
                val between = s.substring(end, m.range.first)
                if (!after || between.isNotBlank()) {
                    flush()
                    out.append(between)
                }
                // dopo la codifica può esserci la lingua: utf-8*it
                val next = MailCharsets.find(m.groupValues[1].substringBefore('*'))
                if (next != charset) flush()
                charset = next
                val data = m.groupValues[3]
                bytes.write((if (m.groupValues[2].equals("b", ignoreCase = true)) Base64Decoder(data.byteInputStream()) else QuotedPrintableDecoder(data.replace('_', ' ').byteInputStream())).readBytes())
                end = m.range.last + 1
                after = true
            }
            flush()
            return out.append(s, end, s.length).toString()
        }

        fun parseValue(s: String): HeaderValue {
            val pieces = split(s, ';')
            val plain = LinkedHashMap<String, String>()
            val pieced = LinkedHashMap<String, MutableMap<Int, Pair<String, Boolean>>>()
            for (piece in pieces.drop(1)) {
                val equal = piece.indexOf('=')
                if (equal < 0) continue
                val key = piece.substring(0, equal).trim().lowercase()
                val value = unquote(piece.substring(equal + 1).trim())
                val star = key.indexOf('*')
                if (star < 0) plain.putIfAbsent(key, decodeWords(value))
                // RFC 2231: nome*0*=, nome*1=…, dove l'asterisco in fondo dice che ci sono byte scritti con %
                else pieced.getOrPut(key.substring(0, star)) { sortedMapOf() }[key.substring(star + 1).trimEnd('*').toIntOrNull() ?: 0] = value to key.endsWith('*')
            }
            for ((key, values) in pieced) {
                val bytes = ByteArrayOutputStream()
                var charset: Charset? = null
                values.entries.forEachIndexed { i, (_, value) ->
                    var text = value.first
                    if (i == 0 && value.second && text.count { it == '\'' } >= 2) {
                        charset = MailCharsets.find(text.substringBefore('\''))
                        text = text.substringAfter('\'').substringAfter('\'')
                    }
                    bytes.write(if (value.second) percent(text) else text.toByteArray(charset ?: Charsets.UTF_8))
                }
                plain[key] = MailCharsets.decode(bytes.toByteArray(), charset)
            }
            return HeaderValue(pieces.first().substringBefore('(').trim().lowercase(), plain)
        }

        /** I byte scritti con %XX. */
        fun percent(s: String): ByteArray {
            val out = ByteArrayOutputStream()
            var i = 0
            while (i < s.length) {
                val n = if (s[i] == '%' && i + 2 < s.length) s.substring(i + 1, i + 3).toIntOrNull(16) else null
                if (n != null) {
                    out.write(n)
                    i += 3
                } else out.write(s[i++].toString().toByteArray())
            }
            return out.toByteArray()
        }

        fun parseAddresses(s: String): List<Address> = split(s, ',', ';').mapNotNull { piece ->
            var text = piece
            // il nome di un gruppo: «Amici: uno@…, due@…;»
            val colon = text.indexOf(':')
            if (colon >= 0 && '"' !in text.substring(0, colon) && '<' !in text.substring(0, colon) && '@' !in text.substring(0, colon)) text = text.substring(colon + 1)
            val open = text.lastIndexOf('<')
            val address = if (open >= 0) text.substring(open + 1).substringBefore('>').trim() else closed(text).replace(Regex("\\([^)]*\\)"), "").plus(text.substring(closed(text).length)).trim()
            val name = if (open >= 0) text.substring(0, open) else Regex("\\(([^)]*)\\)").find(closed(text))?.groupValues?.get(1).orEmpty()
            val clean = clean(decodeWords(unquote(name.trim())))
            if (address.isEmpty() && clean.isEmpty()) null else Address(clean, clean(decodeWords(address)))
        }

        // fino all'ultima parentesi chiusa: dopo, cercarne una coppia per ogni aperta non finirebbe più
        private fun closed(s: String) = s.substring(0, s.lastIndexOf(')') + 1)

        // i segni invisibili che cambiano il verso della scrittura servono solo a imbrogliare
        private fun clean(s: String) = s.filter { it.code >= 32 && it !in '\u202a'..'\u202e' && it !in '\u2066'..'\u2069' }.trim().removeSurrounding("'").trim()

        fun parseDate(s: String): Instant? {
            val (day, month, year, hour, minute, second, zone) = DATE.find(s)?.destructured ?: return null
            val m = MONTHS.indexOf(month.lowercase()) + 1
            val y = year.toInt().let { if (it < 50) it + 2000 else if (it < 1000) it + 1900 else it }
            return try {
                val offset = when {
                    zone.length == 5 -> ZoneOffset.ofHoursMinutes("${zone[0]}${zone.substring(1, 3)}".toInt(), "${zone[0]}${zone.substring(3)}".toInt())
                    else -> ZoneOffset.ofHours(ZONES[zone.uppercase()] ?: 0)
                }
                LocalDateTime.of(y, m, day.toInt(), hour.toInt(), minute.toInt(), minOf(second.toIntOrNull() ?: 0, 59)).toInstant(offset)
            } catch (_: DateTimeException) {
                null
            }
        }

        private fun unquote(s: String): String {
            if (s.length < 2 || s[0] != '"') return s
            val end = s.lastIndexOf('"')
            return (if (end > 0) s.substring(1, end) else s.substring(1)).replace(Regex("\\\\(.)"), "$1")
        }

        /** Divide ai [separators] che non stanno fra virgolette, parentesi o `<>`. */
        private fun split(s: String, vararg separators: Char): List<String> {
            val out = ArrayList<String>()
            val piece = StringBuilder()
            var quoted = false
            var round = 0
            var angle = false
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && quoted && i + 1 < s.length) {
                    piece.append(c).append(s[i + 1])
                    i += 2
                    continue
                }
                when {
                    c == '"' && round == 0 -> quoted = !quoted
                    quoted -> {}
                    c == '(' -> round++
                    c == ')' -> if (round > 0) round--
                    c == '<' -> angle = true
                    c == '>' -> angle = false
                }
                if (c in separators && !quoted && round == 0 && !angle) {
                    out += piece.toString()
                    piece.clear()
                } else piece.append(c)
                i++
            }
            out += piece.toString()
            return out
        }
    }
}
