package net.maxeo.casadoc.view.text

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI
import java.nio.charset.Charset
import java.util.Base64

/** Un archivio web (mht): la pagina e quello che si porta dentro. All'apertura si segna dove sta ogni pezzo, poi si legge quando serve. */
internal class Mhtml(private val file: Content) {
    class Part(val type: String, val charset: String?, val encoding: String, val location: String, val id: String, val from: Long, var to: Long = 0)

    private val parts = ArrayList<Part>()
    private var at = 0L   // fin dove si è letto
    val page: Part

    init {
        BufferedInputStream(file.stream(), 1 shl 16).use(::index)
        page = parts.firstOrNull { it.type == "text/html" || it.type == "application/xhtml+xml" } ?: throw UnreadableException(tr(R.string.text_web_archive_empty))
    }

    private fun index(input: InputStream) {
        val boundaries = ArrayList<String>()
        fun headers(): Map<String, String> {
            val out = HashMap<String, String>()
            var name = ""
            while (true) {
                val line = line(input) ?: break
                if (line.isBlank()) break
                if (line[0] == ' ' || line[0] == '\t') out[name] = out[name].orEmpty() + " " + line.trim()
                else {
                    name = line.substringBefore(':').trim().lowercase()
                    out[name] = line.substringAfter(':', "").trim()
                }
                if (out.size > 200) break
            }
            return out
        }

        fun part() {
            val h = headers()
            val type = h["content-type"].orEmpty()
            val boundary = parameter(type, "boundary")
            if (type.startsWith("multipart/", true) && boundary != null) boundaries += "--$boundary"
            else if (parts.size < MAX_PARTS) parts += Part(type.substringBefore(';').trim().lowercase(), parameter(type, "charset"), h["content-transfer-encoding"].orEmpty().lowercase(), h["content-location"].orEmpty(), h["content-id"].orEmpty().trim('<', '>'), at)
        }
        part()
        while (true) {
            val before = at
            val line = line(input) ?: break
            if (!line.startsWith("--")) continue
            val found = boundaries.firstOrNull { line.startsWith(it) } ?: continue
            parts.lastOrNull()?.let { if (it.to == 0L) it.to = before }
            if (!line.startsWith("$found--")) part()
        }
        parts.lastOrNull()?.let { if (it.to == 0L) it.to = at }
    }

    // una riga fino all'a capo; di quelle lunghissime basta l'inizio
    private fun line(input: InputStream): String? {
        val out = StringBuilder()
        while (true) {
            val x = input.read()
            if (x < 0) return if (out.isEmpty()) null else out.toString()
            at++
            if (x == '\n'.code) return out.toString().trimEnd('\r')
            if (out.length < 4000) out.append(x.toChar())
        }
    }

    private fun parameter(header: String, name: String) = Regex("[;\\s]$name\\s*=\\s*(?:\"([^\"]*)\"|([^;\\s]+))", RegexOption.IGNORE_CASE).find(header)?.let { it.groupValues[1] + it.groupValues[2] }

    fun bytes(p: Part): ByteArray {
        if (p.to - p.from > MAX_PART) throw UnreadableException(tr(R.string.text_web_page_too_large))
        val raw = file.stream().use { input ->
            var left = p.from
            while (left > 0) left -= input.skip(left).also { if (it <= 0) return ByteArray(0) }
            val b = ByteArray((p.to - p.from).toInt())
            var n = 0
            while (n < b.size) n += input.read(b, n, b.size - n).also { if (it < 0) return b.copyOf(n) }
            b
        }
        return when (p.encoding) {
            "base64" -> try {
                Base64.getMimeDecoder().decode(raw)
            } catch (e: IllegalArgumentException) {
                ByteArray(0)
            }
            "quoted-printable" -> quoted(raw)
            else -> raw
        }
    }

    private fun quoted(b: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(b.size)
        var i = 0
        while (i < b.size) {
            if (b[i] != '='.code.toByte()) out.write(b[i].toInt())
            else {
                val high = digit(b, i + 1)
                val low = digit(b, i + 2)
                if (high >= 0 && low >= 0) {
                    out.write(high * 16 + low)
                    i += 2
                } else {
                    // «=» in fondo: la riga continua in quella dopo
                    var end = i + 1
                    while (end < b.size && (b[end] == ' '.code.toByte() || b[end] == '\r'.code.toByte())) end++
                    if (end < b.size && b[end] == '\n'.code.toByte()) i = end else out.write('='.code)
                }
            }
            i++
        }
        return out.toByteArray()
    }

    private fun digit(b: ByteArray, at: Int) = if (at < b.size) Character.digit(b[at].toInt().toChar(), 16) else -1

    fun text(p: Part): String {
        val b = bytes(p)
        val charset = p.charset?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: return WebPage.decode(b)
        return String(b, charset)
    }

    private val byName = HashMap<String, Int>().apply {
        for ((i, p) in parts.withIndex()) {
            if (p.location.isNotEmpty()) putIfAbsent(p.location, i)
            if (p.id.isNotEmpty()) putIfAbsent("cid:" + p.id, i)
        }
    }

    /** Il pezzo che un indirizzo, scritto dentro [from], indica; null se nell'archivio non c'è. */
    fun find(address: String, from: Part): Int? {
        val a = address.trim().substringBefore('#').ifEmpty { return null }
        byName[a]?.let { return it }
        return try {
            byName[URI(from.location).resolve(a).toString()]
        } catch (e: Exception) {
            null   // un indirizzo scritto male
        }
    }

    fun part(index: Int) = parts.getOrNull(index)

    private companion object {
        const val MAX_PARTS = 5000
        const val MAX_PART = 40_000_000L
    }
}
