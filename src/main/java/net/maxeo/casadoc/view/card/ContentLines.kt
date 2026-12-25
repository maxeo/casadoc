package net.maxeo.casadoc.view.card

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.Base64

/** Una riga di vCard o iCalendar, già ricucita: `gruppo.NOME;PARAMETRO=valore:contenuto`. */
internal class ContentLine(val group: String, val name: String, private val parameters: List<Pair<String, String>>, private val content: ByteArray, val at: Long, val length: Int) {
    fun parameter(name: String): String? = parameters.firstOrNull { it.first == name }?.second

    /** I valori di TYPE, in maiuscolo; quelli di vCard 2.1 sono scritti senza «TYPE=». */
    val types: Set<String> by lazy { parameters.filter { it.first == "TYPE" || it.first.isEmpty() }.flatMap { it.second.split(',') }.map { it.trim().uppercase() }.toSet() }

    val encoded: Boolean get() = parameter("ENCODING")?.uppercase() in setOf("B", "BASE64") || "BASE64" in types

    /** Il contenuto come testo, coi caratteri accentati a posto ma le barre rovesciate ancora dentro. */
    val raw: String by lazy {
        val bytes = if (parameter("ENCODING").equals("QUOTED-PRINTABLE", true) || "QUOTED-PRINTABLE" in types) unquote(content) else content
        Cards.charset(parameter("CHARSET"))?.let { String(bytes, it) } ?: Cards.decode(bytes)
    }

    val value: String get() = unescape(raw)

    /** I pezzi separati da [separator], tolte le barre rovesciate. */
    fun pieces(separator: Char): List<String> {
        val out = ArrayList<String>()
        var from = 0
        var i = 0
        while (i < raw.length) {
            if (raw[i] == '\\') i++ else if (raw[i] == separator) {
                out += unescape(raw.substring(from, i))
                from = i + 1
            }
            i++
        }
        return out + unescape(raw.substring(minOf(from, raw.length)))
    }

    private fun unescape(s: String): String {
        if ('\\' !in s) return s
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i++]
            if (c != '\\' || i == s.length) out.append(c) else when (val next = s[i++]) {
                'n', 'N' -> out.append('\n')
                else -> out.append(next)
            }
        }
        return out.toString()
    }

    private fun unquote(b: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(b.size)
        var i = 0
        while (i < b.size) {
            val high = if (b[i] == '='.code.toByte() && i + 2 < b.size) Character.digit(b[i + 1].toInt(), 16) else -1
            val low = if (high >= 0) Character.digit(b[i + 2].toInt(), 16) else -1
            if (low >= 0) out.write(high * 16 + low) else out.write(b[i].toInt())
            i += if (low >= 0) 3 else 1
        }
        return out.toByteArray()
    }
}

/**
 * Le righe di un file vCard o iCalendar, lette man mano. Di una riga lunghissima (una foto) si tiene solo il posto nel file:
 * la si rilegge con [data] quando serve, così una rubrica con centinaia di foto non riempie la memoria.
 */
internal class ContentLines(private val file: File) {
    // i file in UTF-16 sono rari e piccoli: si riscrivono in UTF-8 e si leggono da lì
    private val converted: ByteArray? = file.inputStream().use { s -> ByteArray(2).also { s.read(it) } }.let { b ->
        if (b[0] == 0xff.toByte() && b[1] == 0xfe.toByte() || b[0] == 0xfe.toByte() && b[1] == 0xff.toByte()) Cards.decode(Cards.bytes(file, MAX_CONVERTED)).toByteArray() else null
    }

    init {
        if (file.length() == 0L) throw UnreadableException(tr(R.string.common_file_empty))
        if (file.length() > MAX_FILE) throw UnreadableException(tr(R.string.common_file_too_large_here))
    }

    fun forEach(action: (ContentLine) -> Unit) = (converted?.inputStream() ?: file.inputStream()).buffered(1 shl 16).use { Scanner(it).run(action) }

    /** I byte scritti in base64 nella riga [line]; null se è troppo lunga o rovinata. */
    fun data(line: ContentLine): ByteArray? {
        if (line.length > MAX_DATA) return null
        val b = ByteArray(line.length)
        if (converted != null) converted.copyInto(b, 0, line.at.toInt(), line.at.toInt() + line.length)
        else RandomAccessFile(file, "r").use {
            it.seek(line.at)
            it.readFully(b)
        }
        val from = colon(b, b.size) + 1
        // in vCard 4 il contenuto è un indirizzo «data:image/jpeg;base64,…»
        val comma = if (String(b, from, minOf(5, b.size - from), Charsets.ISO_8859_1).equals("data:", true)) (from until b.size).firstOrNull { b[it] == ','.code.toByte() } ?: return null else from - 1
        return try {
            Base64.getMimeDecoder().decode(b.copyOfRange(comma + 1, b.size))
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    private class Scanner(private val input: InputStream) {
        private var position = 0L
        private var pending: ByteArray? = null
        private var pendingAt = 0L
        private var pendingEnd = 0L
        private var lineEnd = 0L

        // una riga fisica senza l'a capo; quelle più lunghe del limite si accorciano, ma si contano intere
        private fun physical(): ByteArray? {
            pending?.let {
                pending = null
                lineEnd = pendingEnd
                return it
            }
            pendingAt = position
            val out = ByteArrayOutputStream(80)
            while (true) {
                val c = input.read()
                if (c < 0) {
                    if (position == pendingAt) return null
                    break
                }
                position++
                if (c == '\n'.code) break
                if (out.size() < MAX_LINE) out.write(c)
            }
            pendingEnd = position
            lineEnd = position
            val b = out.toByteArray()
            return if (b.isNotEmpty() && b.last() == '\r'.code.toByte()) b.copyOf(b.size - 1) else b
        }

        fun run(action: (ContentLine) -> Unit) {
            while (true) {
                val first = physical() ?: return
                val at = pendingAt
                val line = ByteArrayOutputStream(first.size)
                line.write(first)
                val quoted = String(first, 0, maxOf(0, colon(first, first.size)), Charsets.ISO_8859_1).contains("QUOTED-PRINTABLE", true)
                var last = first
                var end = lineEnd
                while (true) {
                    val next = physical() ?: break
                    val soft = quoted && last.isNotEmpty() && last.last() == '='.code.toByte()
                    val folded = next.isNotEmpty() && (next[0] == ' '.code.toByte() || next[0] == '\t'.code.toByte())
                    if (!soft && !folded) {
                        pending = next
                        break
                    }
                    if (line.size() < MAX_LINE) {
                        if (soft) {
                            val kept = line.toByteArray()
                            line.reset()
                            line.write(kept, 0, kept.size - 1)
                            line.write(next)
                        } else line.write(next, 1, next.size - 1)
                    }
                    last = next
                    end = lineEnd
                }
                parse(line.toByteArray(), at, minOf(end - at, Int.MAX_VALUE.toLong()).toInt())?.let(action)
            }
        }

        private fun parse(b: ByteArray, at: Long, length: Int): ContentLine? {
            val colon = colon(b, b.size)
            if (colon <= 0) return null
            val head = split(Cards.decode(b.copyOf(colon)))
            val name = head[0].trim().uppercase()
            val parameters = head.drop(1).take(MAX_PARAMETERS).map { p ->
                val key = p.substringBefore('=', "").trim().uppercase()
                key to p.substringAfter('=').trim().replace("\"", "").replace("^n", "\n").replace("^'", "\"").replace("^^", "^")
            }
            return ContentLine(name.substringBeforeLast('.', ""), name.substringAfterLast('.'), parameters, b.copyOfRange(colon + 1, b.size), at, length)
        }

        private fun split(s: String): List<String> {
            val out = ArrayList<String>()
            var quotes = false
            var from = 0
            for (i in s.indices) if (s[i] == '"') quotes = !quotes else if (s[i] == ';' && !quotes) {
                out += s.substring(from, i)
                from = i + 1
            }
            return out + s.substring(from)
        }
    }

    private companion object {
        const val MAX_FILE = 500L shl 20
        const val MAX_CONVERTED = 20L shl 20
        const val MAX_LINE = 256 shl 10
        const val MAX_DATA = 24 shl 20
        const val MAX_PARAMETERS = 50

        // i due punti che separano il nome dal contenuto, saltando quelli fra virgolette; -1 se non ci sono
        fun colon(b: ByteArray, end: Int): Int {
            var quotes = false
            for (i in 0 until end) if (b[i] == '"'.code.toByte()) quotes = !quotes else if (b[i] == ':'.code.toByte() && !quotes) return i
            return -1
        }
    }
}
