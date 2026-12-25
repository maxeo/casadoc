package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.view.cfb.i32
import net.maxeo.casadoc.view.cfb.u16
import net.maxeo.casadoc.view.cfb.u8
import net.maxeo.casadoc.view.word.model.Css

/** Una modifica di formato (sprm): il suo codice e dove sta il suo valore. */
internal class DocSprm(val code: Int, private val data: ByteArray, private val at: Int, val size: Int) {
    val byte: Int get() = u8(0)
    val on: Boolean get() = byte != 0
    val short: Int get() = u16(0).toShort().toInt()
    val word: Int get() = u16(0)
    val int: Int get() = if (size >= 4) data.i32(at) else 0

    fun u8(i: Int) = if (i < size) data.u8(at + i) else 0
    fun u16(i: Int) = if (i + 1 < size) data.u16(at + i) else 0
    fun i16(i: Int) = u16(i).toShort().toInt()
    fun i32(i: Int) = if (i + 3 < size) data.i32(at + i) else 0

    companion object {
        /** Le modifiche scritte di seguito in [data] da [from] a [to]; una scritta male chiude la lettura. */
        inline fun each(data: ByteArray, from: Int, to: Int, action: (DocSprm) -> Unit) {
            val end = minOf(to, data.size)
            var at = from
            while (at + 2 < end) {
                val code = data.u16(at)
                at += 2
                val size = size(code, data, at, end)
                val start = at + prefix(code)
                if (size < 0 || start + size > end) return
                action(DocSprm(code, data, start, size))
                at = start + size
            }
        }

        // quanto è lungo il valore lo dicono i tre bit più alti; se è variabile, il primo byte
        fun size(code: Int, data: ByteArray, at: Int, end: Int): Int = when (code shr 13) {
            0, 1 -> 1
            2, 4, 5 -> 2
            3 -> 4
            7 -> 3
            else -> when {
                code == TABLE -> if (at + 1 < end) data.u16(at) - 1 else -1
                at >= end -> -1
                // le tabulazioni, quando sono troppe, non dicono quanto sono lunghe: si contano
                code == TABS && data.u8(at) == 255 -> {
                    val removed = if (at + 1 < end) data.u8(at + 1) else return -1
                    val added = (at + 2 + removed * 4).let { if (it < end) data.u8(it) else return -1 }
                    2 + removed * 4 + added * 3
                }
                else -> data.u8(at)
            }
        }

        fun prefix(code: Int) = if (code shr 13 != 6) 0 else if (code == TABLE) 2 else 1

        const val TABLE = 0xD608
        const val TABS = 0xC615
    }
}

/** I colori e i bordi di Word 97-2003. */
internal object DocLook {
    private val COLORS = listOf(null, "#000000", "#0000ff", "#00ffff", "#00ff00", "#ff00ff", "#ff0000", "#ffff00", "#ffffff", "#000080", "#008080", "#008000", "#800080", "#800000", "#808000", "#808080", "#c0c0c0")

    /** Un colore dell'elenco fisso; null se è quello automatico. */
    fun color(index: Int): String? = COLORS.getOrNull(index)

    /** Un colore scritto per intero, col rosso nel byte più basso; null se è automatico. */
    fun rgb(value: Int): String? = if (value ushr 24 != 0) null else "#%02x%02x%02x".format(value and 0xFF, value shr 8 and 0xFF, value shr 16 and 0xFF)

    /** Un bordo di 4 byte, come lo scriveva Word 97: spessore, tipo e colore dell'elenco. Null se non dice niente. */
    fun border(data: ByteArray, at: Int): String? {
        if (at + 4 > data.size) return null
        if (data.i32(at) == -1) return null
        return border(data.u8(at), data.u8(at + 1), color(data.u8(at + 2)))
    }

    /** Un bordo di 8 byte: colore per intero, spessore, tipo. */
    fun wideBorder(data: ByteArray, at: Int): String? {
        if (at + 8 > data.size || data.i32(at + 4) == -1) return null
        return border(data.u8(at + 4), data.u8(at + 5), rgb(data.i32(at)))
    }

    // lo spessore è in ottavi di punto
    private fun border(width: Int, type: Int, color: String?): String {
        if (type == 0 || type == 0xFF) return "none"
        val style = when (type) {
            3, 10 -> "double"
            6 -> "dotted"
            7, 8, 9, 22 -> "dashed"
            else -> "solid"
        }
        return Css.border(width / 8.0 * 4 / 3, style, color ?: "#000000")
    }

    /** Lo sfondo di 10 byte (colore del motivo, colore di fondo, motivo); null se non c'è. */
    fun shade(data: ByteArray, at: Int): String? {
        if (at + 10 > data.size) return null
        val pattern = data.u16(at + 8)
        return if (pattern == 0xFFFF) null else mix(rgb(data.i32(at)), rgb(data.i32(at + 4)), pattern)
    }

    /** Lo sfondo di 2 byte: due colori dell'elenco e il motivo. */
    fun oldShade(value: Int): String? = if (value == 0xFFFF) null else mix(color(value and 0x1F), color(value shr 5 and 0x1F), value shr 10)

    // un motivo a puntini diventa la tinta che si vede da lontano
    private fun mix(front: String?, back: String?, pattern: Int): String? {
        val share = when (pattern) {
            0 -> return back
            1 -> return front ?: "#000000"
            in SHARES.indices -> SHARES[pattern]
            else -> return back
        } / 100.0
        fun parts(c: String) = c.drop(1).chunked(2).map { it.toInt(16) }
        return parts(front ?: "#000000").zip(parts(back ?: "#ffffff")) { f, b -> "%02x".format(Math.round(f * share + b * (1 - share)).toInt()) }.joinToString("", "#")
    }

    private val SHARES = listOf(0, 100, 5, 10, 20, 25, 30, 40, 50, 60, 70, 75, 80, 90)
}
