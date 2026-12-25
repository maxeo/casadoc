package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.cfb.i32
import net.maxeo.casadoc.view.cfb.u16
import net.maxeo.casadoc.view.cfb.u8
import java.io.Closeable
import java.io.InputStream
import java.nio.charset.Charset

/** I record di un flusso BIFF, uno dopo l'altro: tipo, lunghezza, contenuto. */
internal class XlsRecords(private val input: InputStream, start: Long, var cipher: XlsCipher? = null) : Closeable {
    var id = 0
        private set
    var data = ByteArray(0)
        private set

    private var position = 0L
    private val header = ByteArray(4)
    private var following = -1
    private var followingSize = 0

    init {
        while (position < start) {
            val n = input.skip(start - position)
            if (n <= 0) throw damaged()
            position += n
        }
        readHeader()
    }

    /** Passa al prossimo record; falso alla fine del flusso. */
    fun next(): Boolean {
        if (following < 0) return false
        id = following
        val from = position
        data = ByteArray(followingSize)
        val n = fill(data)
        if (n < data.size) data = data.copyOf(n)
        // il nome dei fogli è cifrato, ma non il punto dove cominciano
        if (id !in PLAIN) cipher?.let { c -> (if (id == BOUNDSHEET) 4 else 0).let { c.decrypt(data, it, from + it) } }
        readHeader()
        return true
    }

    /** Il seguito del record appena letto, se non ci stava tutto; null se è finito. */
    fun more(): ByteArray? = if (following == CONTINUE && next()) data else null

    override fun close() = input.close()

    private fun readHeader() {
        following = if (fill(header) == 4) header.u16(0) else -1
        followingSize = header.u16(2)
    }

    private fun fill(into: ByteArray): Int {
        var n = 0
        while (n < into.size) {
            val r = input.read(into, n, into.size - n)
            if (r < 0) break
            n += r
        }
        position += n
        return n
    }

    companion object {
        const val FORMULA = 0x06
        const val EOF = 0x0A
        const val NOTE = 0x1C
        const val DATEMODE = 0x22
        const val FILEPASS = 0x2F
        const val FONT = 0x31
        const val CONTINUE = 0x3C
        const val CODEPAGE = 0x42
        const val DEFCOLWIDTH = 0x55
        const val OBJ = 0x5D
        const val COLINFO = 0x7D
        const val BOUNDSHEET = 0x85
        const val PALETTE = 0x92
        const val STANDARDWIDTH = 0x99
        const val MULRK = 0xBD
        const val MULBLANK = 0xBE
        const val RSTRING = 0xD6
        const val XF = 0xE0
        const val MERGEDCELLS = 0xE5
        const val SST = 0xFC
        const val LABELSST = 0xFD
        const val TXO = 0x1B6
        const val HLINK = 0x1B8
        const val BLANK = 0x201
        const val NUMBER = 0x203
        const val LABEL = 0x204
        const val BOOLERR = 0x205
        const val STRING = 0x207
        const val ROW = 0x208
        const val DEFAULTROWHEIGHT = 0x225
        const val RK = 0x27E
        const val FORMAT = 0x41E
        const val BOF = 0x809
        const val XFEXT = 0x87D

        /** I record che restano in chiaro anche in un file cifrato. */
        private val PLAIN = setOf(BOF, FILEPASS, 0xE1, 0x138, 0x194, 0x195, 0x196)

        fun damaged() = UnreadableException(tr(R.string.common_file_damaged))
    }
}

/** Legge i testi di un record, che possono continuare in quelli dopo. */
internal class XlsText(private val records: XlsRecords, private val biff8: Boolean, private val charset: Charset, private var at: Int) {
    private var data = records.data

    /** Se il record e i suoi seguiti sono finiti. */
    private fun exhausted(): Boolean {
        while (at >= data.size) {
            data = records.more() ?: return true
            at = 0
        }
        return false
    }

    fun byte(): Int = if (exhausted()) throw XlsRecords.damaged() else data.u8(at++)

    fun u16(): Int = byte() or (byte() shl 8)

    private fun skip(count: Long) {
        var left = count
        while (left > 0 && !exhausted()) {
            val n = minOf(left, (data.size - at).toLong()).toInt()
            at += n
            left -= n
        }
    }

    /** Un testo intero, con davanti la lunghezza e, da Excel 97, come è scritto. */
    fun text(shortLength: Boolean = false): String {
        val length = if (shortLength) byte() else u16()
        if (!biff8) return String(ByteArray(length) { byte().toByte() }, charset)
        val flags = byte()
        val runs = if (flags and 8 != 0) u16() else 0
        val extra = if (flags and 4 != 0) u16().toLong() or (u16().toLong() shl 16) else 0
        val text = characters(length, flags and 1 != 0)
        // caratteri diversi dentro la cella, e pronuncia dei testi giapponesi
        skip(runs * 4L + extra)
        return text
    }

    /** I caratteri dopo la lunghezza; dove il record continua si ridice se sono a uno o a due byte. */
    fun characters(length: Int, startsWide: Boolean): String {
        val out = StringBuilder(length)
        var wide = startsWide
        while (out.length < length) {
            if (at >= data.size) {
                if (exhausted()) break
                wide = data.u8(at++) and 1 != 0
                continue
            }
            if (!wide) out.append(data.u8(at++).toChar())
            else if (at + 1 < data.size) {
                out.append(data.u16(at).toChar())
                at += 2
            } else at++
        }
        return out.toString()
    }
}

/** L'indirizzo di un record HLINK; null se non è un indirizzo di rete. */
internal fun linkAddress(b: ByteArray): String? {
    val flags = b.i32(28)
    var at = 32
    fun skipText() {
        at += 4 + b.i32(at).coerceIn(0, b.size) * 2
    }
    if (flags and 0x10 != 0) skipText()
    if (flags and 0x80 != 0) skipText()
    if (flags and 1 == 0 || flags and 0x100 != 0 || b.i32(at) != URL_MONIKER) return null
    val size = b.i32(at + 16)
    if (size !in 2..b.size - at - 20) return null
    return String(b, at + 20, size, Charsets.UTF_16LE).substringBefore('\u0000')
}

private const val URL_MONIKER = 0x79EAC9E0
