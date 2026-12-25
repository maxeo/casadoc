package net.maxeo.casadoc.view.data

import java.nio.ByteBuffer
import java.nio.charset.Charset

/** Le scritte della tabella `name`: nome, stile, autore, licenza. */
internal object FontNames {
    const val COPYRIGHT = 0
    const val FAMILY = 1
    const val STYLE = 2
    const val FULL = 4
    const val VERSION = 5
    const val MAKER = 8
    const val DESIGNER = 9
    const val LICENSE = 13
    const val LICENSE_LINK = 14
    const val WIDE_FAMILY = 16
    const val WIDE_STYLE = 17

    private const val MAX_TEXT = 20_000
    private val MAC = runCatching { Charset.forName("x-MacRoman") }.getOrDefault(Charsets.ISO_8859_1)

    /** Ogni scritta nella lingua migliore che c'è: italiano, inglese, poi quella che capita. */
    fun read(b: ByteBuffer): Map<Int, String> {
        val best = HashMap<Int, Pair<Int, String>>()
        runCatching {
            val texts = b.u16(4)
            for (i in 0 until b.u16(2)) {
                val at = 6 + i * 12
                val platform = b.u16(at)
                val language = b.u16(at + 4)
                val id = b.u16(at + 6)
                val score = when {
                    platform == 3 && language == 0x410 -> 5
                    platform == 3 && language == 0x409 -> 4
                    platform == 1 && language == 0 -> 3
                    platform == 0 -> 2
                    else -> 1
                }
                if (score <= (best[id]?.first ?: 0)) continue
                val from = texts + b.u16(at + 10)
                val length = minOf(b.u16(at + 8), MAX_TEXT)
                if (from + length > b.limit()) continue
                val text = String(b.array(), from, length, if (platform == 1) MAC else Charsets.UTF_16BE).filter { it >= ' ' || it == '\n' }.trim()
                if (text.isNotEmpty()) best[id] = score to text
            }
        }
        return best.mapValues { it.value.second }
    }
}

/** I caratteri che un file di caratteri sa disegnare, dalla tabella `cmap`. */
internal object FontCharacters {
    /** I codici Unicode in ordine; null se la tabella non si capisce. */
    fun read(b: ByteBuffer): IntArray? = runCatching {
        val tables = List(b.u16(2)) { i -> Triple(b.u16(4 + i * 8), b.u16(6 + i * 8), b.getInt(8 + i * 8)) }
        // prima quella di tutto Unicode, poi quella dei primi 65.536, poi i segni, poi il vecchio Mac
        val order = tables.sortedByDescending { (platform, encoding, _) ->
            when {
                platform == 3 && encoding == 10 -> 6
                platform == 0 && (encoding == 4 || encoding == 6) -> 5
                platform == 3 && encoding == 1 -> 4
                platform == 0 && encoding < 4 -> 3
                platform == 3 && encoding == 0 -> 2
                platform == 1 -> 1
                else -> 0
            }
        }
        order.firstNotNullOfOrNull { (platform, _, at) -> codes(b, at, platform == 1) }
    }.getOrNull()

    private fun codes(b: ByteBuffer, at: Int, mac: Boolean): IntArray? {
        val out = java.util.BitSet()
        // gli intervalli sono in ordine: saltando gli altri, un file rovinato non fa ripassare gli stessi codici all'infinito
        var last = -1
        when (b.u16(at)) {
            0 -> for (c in 0..255) if (b.get(at + 6 + c).toInt() != 0) out.set(c)
            6 -> for (i in 0 until b.u16(at + 8)) if (b.u16(at + 10 + i * 2) != 0) out.set(b.u16(at + 6) + i)
            4 -> {
                val size = b.u16(at + 6)
                for (i in 0 until size / 2) {
                    val end = b.u16(at + 14 + i * 2)
                    val from = b.u16(at + 16 + size + i * 2)
                    if (from <= last || end < from) continue
                    last = end
                    val delta = b.u16(at + 16 + size * 2 + i * 2)
                    val place = at + 16 + size * 3 + i * 2
                    val offset = b.u16(place)
                    for (c in from..end) {
                        if (c == 0xFFFF) break
                        val at2 = place + offset + (c - from) * 2
                        val glyph = if (offset == 0) c + delta else if (at2 + 2 > b.limit()) 0 else b.u16(at2).let { if (it == 0) 0 else it + delta }
                        if (glyph and 0xFFFF != 0) out.set(c)
                    }
                }
            }
            12 -> for (i in 0 until b.getInt(at + 12)) {
                val from = b.getInt(at + 16 + i * 12)
                val end = b.getInt(at + 20 + i * 12)
                if (from <= last || end < from || end > 0x10FFFF) continue
                last = end
                out.set(from, end + 1)
                if (b.getInt(at + 24 + i * 12) == 0) out.clear(from)
            }
            else -> return null
        }
        // nel vecchio Mac i codici oltre 127 non sono Unicode
        if (mac) out.clear(128, out.length().coerceAtLeast(128))
        return out.stream().toArray()
    }
}

private fun ByteBuffer.u16(at: Int) = getShort(at).toInt() and 0xFFFF
