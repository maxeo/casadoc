package net.maxeo.casadoc.edit

import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.view.text.TextFile
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** Come sono scritti i caratteri di un file; [bom] è il segno che può stare in testa. */
data class TextEncoding(val charset: Charset = Charsets.UTF_8, val bom: Boolean = false) {
    private val mark: ByteArray get() = when {
        !bom -> ByteArray(0)
        charset == Charsets.UTF_16LE -> byteArrayOf(0xff.toByte(), 0xfe.toByte())
        charset == Charsets.UTF_16BE -> byteArrayOf(0xfe.toByte(), 0xff.toByte())
        else -> byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte())
    }
    internal val markSize get() = mark.size

    /** I byte di [text]; se un carattere non ci sta si passa a UTF-8, e la codifica che torna è un'altra. */
    fun encode(text: String): Pair<ByteArray, TextEncoding> {
        val unicode = charset == Charsets.UTF_8 || charset == Charsets.UTF_16LE || charset == Charsets.UTF_16BE
        if (unicode) return mark + text.toByteArray(charset) to this
        return try {
            val bytes = charset.newEncoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(text))
            ByteArray(bytes.remaining()).also { bytes.get(it) } to this
        } catch (e: CharacterCodingException) {
            text.toByteArray() to TextEncoding()
        }
    }
}

/** Il testo di un file da modificare: [text] ha gli a capo come sono nel file. */
class EditableText(val text: String, val encoding: TextEncoding) {
    companion object {
        const val MAX_BYTES = 1024 * 1024
        val TOO_LONG = UiText(R.string.edit_too_long)

        /** Legge [bytes] solo se riscrivendoli tornerebbero uguali: un file che si rovinerebbe non si apre in modifica. */
        fun read(bytes: ByteArray): EditableText {
            if (bytes.size > MAX_BYTES) throw CasadocException(TOO_LONG)
            val charset = TextFile(bytes).charset
            fun starts(vararg b: Int) = bytes.size >= b.size && b.indices.all { bytes[it] == b[it].toByte() }
            val encoding = TextEncoding(charset, starts(0xff, 0xfe) || starts(0xfe, 0xff) || starts(0xef, 0xbb, 0xbf))
            val text = try {
                charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes, encoding.markSize, bytes.size - encoding.markSize)).toString()
            } catch (e: CharacterCodingException) {
                throw CasadocException(DAMAGED)
            }
            // fuga e avanzamento pagina stanno anche nei testi veri
            val strange = text.count { it < ' ' && it !in "\t\n\r\u000c\u001b" }
            if ('\u0000' in text || strange * 100 > text.length) throw CasadocException(UiText(R.string.edit_not_text))
            if (!encoding.encode(text).first.contentEquals(bytes)) throw CasadocException(DAMAGED)
            return EditableText(text, encoding)
        }

        private val DAMAGED = UiText(R.string.edit_damaged)
    }
}

/** Gli a capo: nel campo di testo sono tutti `\n`, nel file restano quelli che erano. */
object LineEndings {
    fun plain(raw: String) = TextFile.newlines(raw)

    /** L'a capo più usato in [raw]. */
    fun usual(raw: String): String = split(raw).second.filter { it.isNotEmpty() }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: "\n"

    /** [text], con gli a capo di [original]: in un file che li ha misti ogni riga non toccata tiene il suo. */
    fun restore(original: String, text: String): String {
        if ('\r' !in original) return text
        val (old, ends) = split(original)
        val usual = usual(original)
        if (ends.all { it == usual || it.isEmpty() }) return text.replace("\n", usual)
        val new = text.split('\n')
        var head = 0
        while (head < old.size && head < new.size && old[head] == new[head]) head++
        var tail = 0
        while (tail < old.size - head && tail < new.size - head && old[old.lastIndex - tail] == new[new.lastIndex - tail]) tail++
        // da quale riga di prima viene ognuna, -1 se è nuova
        val from = IntArray(new.size) { i -> if (i < head) i else if (i >= new.size - tail) old.size - (new.size - i) else -1 }
        between(old, new, from, head, tail)
        return buildString(text.length + new.size) {
            for (i in new.indices) {
                append(new[i])
                if (i < new.lastIndex) append(ends.getOrNull(from[i])?.ifEmpty { null } ?: usual)
            }
        }
    }

    // le modifiche sono in più punti: fra la prima e l'ultima si riconoscono le righe che ci sono una volta sola, e poi le loro vicine
    private fun between(old: List<String>, new: List<String>, from: IntArray, head: Int, tail: Int) {
        val inside = head until new.size - tail
        val before = (head until old.size - tail).groupBy { old[it] }
        val now = inside.groupingBy { new[it] }.eachCount()
        var last = head - 1
        for (i in inside) {
            val at = before[new[i]]?.singleOrNull() ?: continue
            if (at <= last || now[new[i]] != 1) continue
            from[i] = at
            last = at
        }
        for (i in inside) if (from[i] < 0 && i > 0 && from[i - 1] >= 0) from[i - 1].let { if (old.getOrNull(it + 1) == new[i]) from[i] = it + 1 }
        for (i in inside.reversed()) if (from[i] < 0 && i < new.lastIndex && from[i + 1] > 0) from[i + 1].let { if (old[it - 1] == new[i]) from[i] = it - 1 }
        // tante righe quante ce n'erano: sono quelle, cambiate
        var i = head
        while (i < new.size - tail) {
            var end = i
            while (end < new.size - tail && from[end] < 0) end++
            val start = if (i == 0) 0 else from[i - 1] + 1
            if ((if (end < new.size) from[end] else old.size) - start == end - i) for (k in i until end) from[k] = start + k - i
            i = end + 1
        }
    }

    // le righe e l'a capo che chiude ognuna; quello dell'ultima è vuoto
    private fun split(raw: String): Pair<List<String>, List<String>> {
        val lines = ArrayList<String>()
        val ends = ArrayList<String>()
        var from = 0
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c != '\n' && c != '\r') {
                i++
                continue
            }
            val end = if (c == '\r' && raw.getOrNull(i + 1) == '\n') "\r\n" else c.toString()
            lines += raw.substring(from, i)
            ends += end
            i += end.length
            from = i
        }
        lines += raw.substring(from)
        ends += ""
        return lines to ends
    }
}
