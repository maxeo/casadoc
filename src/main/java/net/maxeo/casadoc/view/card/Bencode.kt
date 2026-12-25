package net.maxeo.casadoc.view.card

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException

/** I valori di un file torrent (bencode): numeri, [ByteArray], [List] e [Map]. */
internal class Bencode(private val b: ByteArray) {
    private var at = 0
    private var values = 0

    fun read(): Any = value(0)

    private fun value(depth: Int): Any {
        if (depth > 60 || ++values > 1_000_000) throw broken()
        return when (val c = peek()) {
            'i' -> {
                at++
                number('e')
            }
            'l' -> {
                at++
                ArrayList<Any>().also {
                    while (peek() != 'e') it += value(depth + 1)
                    at++
                }
            }
            'd' -> {
                at++
                LinkedHashMap<String, Any>().also {
                    while (peek() != 'e') {
                        val key = Cards.decode(string())
                        it[key] = value(depth + 1)
                    }
                    at++
                }
            }
            else -> if (c in '0'..'9') string() else throw broken()
        }
    }

    private fun peek() = if (at < b.size) b[at].toInt().toChar() else throw broken()

    private fun number(end: Char): Long {
        val from = at
        while (peek() != end) if (++at - from > 20) throw broken()
        return String(b, from, at++ - from, Charsets.ISO_8859_1).toLongOrNull() ?: throw broken()
    }

    private fun string(): ByteArray {
        val length = number(':')
        if (length < 0 || length > b.size - at) throw broken()
        return b.copyOfRange(at, at + length.toInt()).also { at += length.toInt() }
    }

    private fun broken() = UnreadableException(tr(R.string.card_torrent_damaged))
}
