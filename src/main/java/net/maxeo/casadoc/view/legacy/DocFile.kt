package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.cfb.CompoundFile
import net.maxeo.casadoc.view.cfb.i32
import net.maxeo.casadoc.view.cfb.u16
import net.maxeo.casadoc.view.cfb.u8
import java.io.InputStream

/** Un pezzo di testo: i caratteri da [from] a [to] stanno di seguito nel file da [offset], a uno o due byte l'uno. */
internal class DocPiece(val from: Int, val to: Int, val offset: Int, val wide: Boolean, val changes: ByteArray?)

/**
 * Le parti di un documento Word 97-2003: l'intestazione (FIB) dice dove sta ogni tabella, e la tabella dei pezzi dove sta il testo, che dopo
 * i salvataggi veloci può essere sparso. I caratteri si contano da 0 attraverso corpo, note, intestazioni e caselle, uno dopo l'altro.
 */
internal class DocFile(private val compound: CompoundFile) {
    val main = compound.bytes("WordDocument")

    /** Prima di Word 97 il file è fatto in un altro modo, e se ne legge solo il testo. */
    val old: Boolean
    val table: ByteArray
    val pieces: List<DocPiece>

    init {
        if (main.size < 0x40) throw damaged()
        if (main.u16(0) != MAGIC && main.u16(0) != OLD_MAGIC) throw damaged()
        old = main.u16(0) == OLD_MAGIC || main.u16(2) < FIRST_97
        val flags = main.u16(0x0A)
        if (flags and ENCRYPTED != 0) throw UnreadableException(tr(R.string.common_password_protected))
        if (old) {
            table = main
            pieces = emptyList()
        } else {
            if (main.size < 0x1AA) throw damaged()
            val name = if (flags and SECOND_TABLE != 0) "1Table" else "0Table"
            table = compound.bytes(if (compound.exists(name)) name else if (name == "1Table") "0Table" else "1Table")
            pieces = pieces()
        }
    }

    /** Quanti caratteri ha ogni parte, nell'ordine: corpo, note, intestazioni, macro, commenti, note di chiusura, caselle, caselle delle intestazioni. */
    private val lengths = IntArray(8) { if (old) 0 else main.i32(0x4C + it * 4).coerceIn(0, MAX_TEXT) }

    /** I caratteri di una parte, contati dall'inizio di tutto. */
    fun story(index: Int): IntRange = lengths.take(index).sum().let { it until minOf(it + lengths[index], maxOf(it, pieces.lastOrNull()?.to ?: 0)) }

    /** Dove comincia la tabella numero [index] del FIB nel flusso delle tabelle, e quanto è lunga; null se non c'è. */
    fun place(index: Int): IntRange? {
        val at = 0x9A + index * 8
        if (old || at + 8 > main.size) return null
        val start = main.i32(at)
        val length = main.i32(at + 4)
        return if (length <= 0 || start < 0 || start > table.size - length) null else start until start + length
    }

    fun part(index: Int): ByteArray? = place(index)?.let { table.copyOfRange(it.first, it.last + 1) }

    /** Una tabella di posizioni (PLC): le posizioni, una più dei dati, e poi i dati, grandi [size]. */
    fun positions(index: Int, size: Int): DocPositions? = part(index)?.let { DocPositions(it, size) }

    /** Delle modifiche di formato nel flusso `Data`: i primi due byte dicono quanto sono lunghe. */
    fun changes(offset: Int): ByteArray? {
        if (offset < 0 || !compound.exists("Data")) return null
        compound.stream("Data").use { input ->
            var left = offset.toLong()
            while (left > 0) left -= input.skip(left).also { if (it <= 0) return null }
            val head = ByteArray(2)
            if (fill(input, head) < 2) return null
            val all = ByteArray(head.u16(0))
            return all.copyOf(fill(input, all))
        }
    }

    // riempie [into]; dà quanti byte c'erano
    private fun fill(input: InputStream, into: ByteArray): Int {
        var at = 0
        while (at < into.size) at += input.read(into, at, into.size - at).also { if (it < 0) return at }
        return at
    }

    private fun pieces(): List<DocPiece> {
        val clx = part(CLX) ?: throw damaged()
        val changes = ArrayList<ByteArray>()
        var at = 0
        while (at + 3 <= clx.size && clx.u8(at) == 1) {
            val length = clx.u16(at + 1)
            changes += clx.copyOfRange(at + 3, minOf(clx.size, at + 3 + length))
            at += 3 + length
        }
        if (at + 5 > clx.size || clx.u8(at) != 2) throw damaged()
        val positions = DocPositions(clx.copyOfRange(at + 5, minOf(clx.size.toLong(), at + 5L + clx.i32(at + 1).coerceAtLeast(0)).toInt()), 8)
        // ogni carattere ha i suoi byte: un testo molto più lungo del file è una tabella rovinata, e lì ci si ferma
        var left = main.size * 4L
        return List(positions.count) { i ->
            val fc = positions.data.i32(positions.at(i) + 2)
            val prm = positions.data.u16(positions.at(i) + 6)
            val wide = fc and 0x40000000 == 0
            val offset = fc and 0x3FFFFFFF
            DocPiece(positions.position(i), positions.position(i + 1), if (wide) offset else offset / 2, wide, if (prm and 1 != 0) changes.getOrNull(prm shr 1) else null)
        }.filter { it.to > it.from && it.from >= 0 }.takeWhile { p ->
            left -= (p.to - p.from).toLong() * if (p.wide) 2 else 1
            left >= 0
        }
    }

    /** Il pezzo in cui sta un carattere. */
    fun piece(position: Int): DocPiece? {
        var low = 0
        var high = pieces.size - 1
        while (low <= high) {
            val middle = (low + high) ushr 1
            val p = pieces[middle]
            if (position < p.from) high = middle - 1 else if (position >= p.to) low = middle + 1 else return p
        }
        return null
    }

    companion object {
        private const val MAGIC = 0xA5EC
        private const val OLD_MAGIC = 0xA5DC
        private const val FIRST_97 = 0xC1
        private const val ENCRYPTED = 0x0100
        private const val SECOND_TABLE = 0x0200
        private const val CLX = 33
        private const val MAX_TEXT = 100_000_000

        fun damaged() = UnreadableException(tr(R.string.office_not_word))
    }
}

/** Una PLC: [count] intervalli, ognuno con [size] byte di dati. */
internal class DocPositions(val data: ByteArray, private val size: Int) {
    val count = ((data.size - 4) / (4 + size)).coerceAtLeast(0)

    fun position(i: Int): Int = data.i32(i * 4)

    /** Dove cominciano i dati dell'intervallo [i]. */
    fun at(i: Int): Int = (count + 1) * 4 + i * size

    /** L'ultimo intervallo che comincia prima di [position] o lì; -1 se non c'è. */
    fun find(position: Int): Int {
        var low = 0
        var high = count - 1
        while (low <= high) {
            val middle = (low + high) ushr 1
            if (position(middle) <= position) low = middle + 1 else high = middle - 1
        }
        return high
    }
}
