package net.maxeo.casadoc.view.mail

import java.io.Closeable
import java.io.File
import java.io.InputStream
import net.maxeo.casadoc.content.Content as Source
import net.maxeo.casadoc.content.content

/** Una parte di un'email: le sue intestazioni, dove sta il contenuto nel file e, se è un contenitore, le parti che ha dentro. */
class MimePart(val headers: MimeHeaders, val start: Long, val end: Long, private val letters: Long, val parts: List<MimePart>) {
    private val contentType = headers.value("Content-Type")

    // un contenitore senza parti è rovinato: almeno se ne vede il testo
    val type: String = contentType.value.takeIf { '/' in it && !(parts.isEmpty() && it.startsWith("multipart/")) } ?: "text/plain"
    val params: Map<String, String> get() = contentType.params
    val disposition: HeaderValue = headers.value("Content-Disposition")
    val id: String = headers.raw("Content-ID").trim().trim('<', '>')
    private val encoding = headers.value("Content-Transfer-Encoding").value

    fun content(file: File): Content = content(file.content())

    fun content(file: Source): Content = when (encoding) {
        "base64" -> Content(letters * 3 / 4) { Base64Decoder(slice(file, start, end)) }
        "quoted-printable" -> Content(end - start) { QuotedPrintableDecoder(slice(file, start, end)) }
        else -> Content(end - start) { slice(file, start, end) }
    }
}

/** Le righe di un pezzo di file, con dove cominciano: di quelle lunghissime si tiene solo l'inizio. */
class LineScanner(file: Source, start: Long, private val end: Long) : Closeable {
    private val input: InputStream = slice(file, start, end)
    private val buffer = ByteArray(MAX_LINE)
    private var limit = 0

    // la riga letta per ultima sta in buffer fra from e to, senza l'a capo
    private var from = 0
    private var to = 0
    private var position = 0

    /** Dove comincia la riga letta per ultima. */
    var at = start
        private set

    /** Dove comincia quella dopo. */
    var next = start
        private set

    /** Dove finisce il testo della riga, senza l'a capo. */
    var textEnd = start
        private set

    fun read(): Boolean {
        if (next >= end) return false
        at = next
        from = position
        var i = position
        var kept = -1
        var last = 0
        while (true) {
            if (i == limit) {
                if (kept < 0 && from > 0) {
                    buffer.copyInto(buffer, 0, from, limit)
                    i -= from
                    limit -= from
                    from = 0
                }
                // una riga più lunga del posto: se ne tiene la prima metà e il resto si conta soltanto
                if (limit == buffer.size) {
                    kept = MAX_LINE / 2
                    i = kept
                    limit = kept
                }
                val n = input.read(buffer, limit, buffer.size - limit)
                if (n < 0) break
                limit += n
            }
            val c = buffer[i++].toInt()
            next++
            if (c == '\n'.code) {
                textEnd = if (last == '\r'.code) next - 2 else next - 1
                position = i
                to = if (kept >= 0) kept else from + (textEnd - at).toInt()
                return true
            }
            last = c
        }
        textEnd = next
        position = i
        to = if (kept >= 0) kept else i
        return next > at
    }

    val bytes: ByteArray get() = buffer.copyOfRange(from, to)

    val isBlank get() = textEnd == at

    /** Se la riga comincia con due trattini può essere un confine fra le parti. */
    val dashed get() = to - from >= 2 && buffer[from] == DASH && buffer[from + 1] == DASH

    fun startsWith(text: String) = to - from >= text.length && text.indices.all { buffer[from + it] == text[it].code.toByte() }

    override fun close() = input.close()

    private companion object {
        const val MAX_LINE = 128 shl 10
        const val DASH = '-'.code.toByte()
    }
}

/** Trova le parti di un'email leggendola una volta sola dall'inizio alla fine, senza tenerne in memoria il contenuto. */
class MimeParser private constructor(private val lines: LineScanner, private val end: Long) {
    private var count = 0
    private val boundaries = ArrayList<String>()

    /** Il confine che ha chiuso l'ultima parte: a quale contenitore appartiene (-1: la fine del file) e se è quello finale. */
    private var closedBy = -1
    private var final = false

    private fun part(): MimePart {
        count++
        val headers = headers()
        val type = headers.value("Content-Type")
        val boundary = type.params["boundary"].orEmpty().trimEnd()
        val start = lines.next
        if (!type.value.startsWith("multipart/") || boundary.isEmpty() || boundaries.size >= MAX_DEPTH || closedBy != OPEN) return leaf(headers, start)

        boundaries += boundary
        val mine = boundaries.size - 1
        val before = body()
        val parts = ArrayList<MimePart>()
        while (closedBy == mine && !final && count < MAX_PARTS) {
            closedBy = OPEN
            parts += part()
        }
        // troppe parti: il resto si salta
        while (closedBy == mine && !final) body()
        boundaries.removeAt(mine)
        // quello che viene dopo il confine finale non si mostra, ma può contenere quello del contenitore di fuori
        if (closedBy == mine) body()
        return if (parts.isEmpty()) MimePart(headers, start, before.first, before.second, parts) else MimePart(headers, start, start, 0, parts)
    }

    private fun leaf(headers: MimeHeaders, start: Long): MimePart {
        val (stop, letters) = if (closedBy == OPEN) body() else start to 0L
        return MimePart(headers, start, maxOf(start, stop), letters, emptyList())
    }

    private fun headers(): MimeHeaders {
        closedBy = OPEN
        val out = ArrayList<ByteArray>()
        var size = 0
        while (lines.read()) {
            if (lines.isBlank) return MimeHeaders.of(out)
            if (lines.dashed && isBoundary()) return MimeHeaders.of(out)
            if (size < MAX_HEADERS) out += lines.bytes.also { size += it.size }
        }
        closedBy = -1
        return MimeHeaders.of(out)
    }

    /** Salta il contenuto fino a un confine; dà dove finisce e quanti caratteri ha senza gli a capo. */
    private fun body(): Pair<Long, Long> {
        var stop = lines.next
        var letters = 0L
        while (lines.read()) {
            if (lines.dashed && isBoundary()) return stop to letters
            // l'a capo prima di un confine è del confine
            stop = lines.textEnd
            letters += lines.textEnd - lines.at
        }
        closedBy = -1
        return (if (boundaries.isEmpty()) end else stop) to letters
    }

    private fun isBoundary(): Boolean {
        if (boundaries.isEmpty()) return false
        val text = String(lines.bytes, Charsets.UTF_8).trimEnd()
        // si guarda anche fuori: a una parte tagliata manca il suo confine finale
        for (i in boundaries.indices.reversed()) if (text.startsWith(boundaries[i], 2)) {
            val rest = text.substring(2 + boundaries[i].length)
            if (rest.isNotEmpty() && rest != "--") continue
            closedBy = i
            final = rest.isNotEmpty()
            return true
        }
        return false
    }

    companion object {
        private const val OPEN = -2
        private const val MAX_DEPTH = 20
        private const val MAX_PARTS = 2000
        private const val MAX_HEADERS = 1 shl 20

        fun parse(file: File, start: Long, end: Long): MimePart = parse(file.content(), start, end)

        fun parse(file: Source, start: Long, end: Long): MimePart = LineScanner(file, start, end).use { MimeParser(it, end).part() }
    }
}
