package net.maxeo.casadoc.view.model

import java.io.Closeable
import java.io.InputStream
import java.nio.charset.Charset

/**
 * Legge un file di testo una riga alla volta, a byte e senza creare stringhe: i modelli hanno milioni di righe.
 * Dopo [next] la riga si consuma con [word] e [number].
 */
class LineScanner(private val input: InputStream) : Closeable {
    private val buffer = ByteArray(1 shl 16)
    private var from = 0
    private var filled = 0
    private var returned = false

    var line = ByteArray(256)
        private set
    var length = 0
        private set
    var at = 0

    /** Passa alla riga dopo; falso alla fine del file. Le righe smisurate si tagliano a [MAX_LINE]. */
    fun next(): Boolean {
        length = 0
        at = 0
        var any = false
        while (true) {
            if (from == filled) {
                filled = maxOf(0, input.read(buffer))
                from = 0
                if (filled == 0) return any
            }
            // il file viene da Windows: «\r\n» è un a capo solo
            if (returned) {
                returned = false
                if (buffer[from] == NEW_LINE) {
                    from++
                    continue
                }
            }
            any = true
            var end = from
            while (end < filled && buffer[end] != NEW_LINE && buffer[end] != RETURN) end++
            val more = minOf(end - from, MAX_LINE - length)
            if (length + more > line.size) line = line.copyOf(maxOf(line.size * 2, length + more))
            System.arraycopy(buffer, from, line, length, more)
            length += more
            from = end
            if (end < filled) {
                returned = buffer[end] == RETURN
                from++
                return true
            }
        }
    }

    /** Il primo byte della parola che viene, o 0 se la riga è finita. */
    fun peek(): Int {
        while (at < length && line[at] <= SPACE && line[at] >= 0) at++
        return if (at < length) line[at].toInt() else 0
    }

    fun word(): String? {
        if (peek() == 0) return null
        val start = at
        while (at < length && (line[at] > SPACE || line[at] < 0)) at++
        return String(line, start, at - start, Charsets.UTF_8)
    }

    /** Vero, e la salta, se la parola che viene è [text]. */
    fun skip(text: String): Boolean {
        peek()
        if (!has(text) || at + text.length < length && line[at + text.length] > SPACE) return false
        at += text.length
        return true
    }

    /** Vero se da qui la riga continua con [text]. */
    fun has(text: String): Boolean {
        if (at + text.length > length) return false
        for (i in text.indices) if (line[at + i] != text[i].code.toByte()) return false
        return true
    }

    fun rest(charset: Charset = Charsets.UTF_8): String = String(line, at, length - at, charset).trim()

    /** Il numero che viene; NaN se non c'è. Senza [exponent] la «E» non fa parte del numero, come nel G-code. */
    fun number(exponent: Boolean = true): Double {
        peek()
        val start = at
        var negative = false
        if (at < length && (line[at] == MINUS || line[at] == PLUS)) negative = line[at++] == MINUS
        var mantissa = 0L
        var scale = 0
        var digits = 0
        var point = false
        while (at < length) {
            val c = line[at].toInt()
            if (c in 48..57) {
                digits++
                if (mantissa < 100_000_000_000_000_000L) {
                    mantissa = mantissa * 10 + (c - 48)
                    if (point) scale--
                } else if (!point) scale++
            } else if (c == '.'.code && !point) point = true
            else break
            at++
        }
        if (digits == 0) {
            at = start
            return Double.NaN
        }
        if (exponent && at < length && (line[at] == 'e'.code.toByte() || line[at] == 'E'.code.toByte())) {
            val mark = at++
            val minus = at < length && line[at] == MINUS
            if (at < length && (line[at] == MINUS || line[at] == PLUS)) at++
            var e = 0
            val first = at
            while (at < length && line[at] in 48..57) e = minOf(9999, e * 10 + (line[at++] - 48))
            if (at == first) at = mark else scale += if (minus) -e else e
        }
        val value = when {
            scale == 0 || mantissa == 0L -> mantissa.toDouble()
            scale in -22..-1 -> mantissa / POWERS[-scale]
            scale in 1..22 -> mantissa * POWERS[scale]
            else -> mantissa * Math.pow(10.0, scale.toDouble())
        }
        return if (negative) -value else value
    }

    override fun close() = input.close()

    private companion object {
        const val MAX_LINE = 1 shl 20
        const val NEW_LINE = 10.toByte()
        const val RETURN = 13.toByte()
        const val SPACE = 32.toByte()
        const val MINUS = 45.toByte()
        const val PLUS = 43.toByte()
        val POWERS = DoubleArray(23).also { p -> p[0] = 1.0; for (i in 1..22) p[i] = p[i - 1] * 10 }
    }
}
