package net.maxeo.casadoc.view.card

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.ContentInput
import net.maxeo.casadoc.content.input
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import java.io.Closeable

/** I byte di un file letti a pezzi, dove servono: un documento firmato può essere molto più grande della memoria. */
internal class SourceBytes private constructor(private val file: ContentInput?, private val memory: ByteArray) : Closeable {
    constructor(file: Content) : this(file.input(), ByteArray(0))

    /** Un pezzo già in memoria. */
    constructor(bytes: ByteArray) : this(null, bytes)

    private val window = if (file == null) memory else ByteArray(16 shl 10)
    private var windowAt = 0L
    private var windowSize = memory.size
    val size = file?.length() ?: memory.size.toLong()

    fun byte(at: Long): Int {
        if (at < 0 || at >= size) throw Asn1.broken()
        if (at < windowAt || at >= windowAt + windowSize) {
            windowAt = at
            file!!.seek(at)
            windowSize = file.read(window)
        }
        return window[(at - windowAt).toInt()].toInt() and 0xff
    }

    fun read(from: Long, to: Long, max: Int = 1 shl 20): ByteArray {
        if (to < from || to > size || to - from > max) throw Asn1.broken()
        if (file == null) return memory.copyOfRange(from.toInt(), to.toInt())
        return ByteArray((to - from).toInt()).also {
            file.seek(from)
            file.readFully(it)
        }
    }

    /** Passa i byte a [sink] un pezzo per volta. */
    fun copy(from: Long, to: Long, sink: (ByteArray, Int) -> Unit) {
        if (file == null) return read(from, to, Int.MAX_VALUE).let { sink(it, it.size) }
        val buffer = ByteArray(minOf(64L shl 10, maxOf(1, to - from)).toInt())
        var at = from
        file.seek(from)
        while (at < to) {
            val n = file.read(buffer, 0, minOf(buffer.size.toLong(), to - at).toInt())
            if (n <= 0) throw Asn1.broken()
            sink(buffer, n)
            at += n
        }
    }

    override fun close() {
        file?.close()
    }
}

/**
 * Un elemento ASN.1 (BER, quindi anche DER) dentro un file: qui stanno solo i suoi confini, il contenuto si legge quando serve.
 * [tag] è il primo byte com'è scritto: 0x30 una sequenza, 0x31 un insieme, 0xa0 il primo campo facoltativo…
 */
internal class Asn1 private constructor(private val bytes: SourceBytes, val tag: Int, val start: Long, val from: Long, val to: Long, val end: Long, private val depth: Int) {
    val constructed get() = tag and 0x20 != 0

    /** Scritto senza dirne la lunghezza: chi firma però firma la forma con la lunghezza. */
    val indefinite get() = to != end

    /** Gli elementi dentro. */
    val children: List<Asn1> by lazy {
        val out = ArrayList<Asn1>()
        var at = from
        while (constructed && at < to) {
            if (out.size >= MAX_CHILDREN) throw broken()
            out += read(bytes, at, to, depth + 1).also { at = it.end }
        }
        out
    }

    fun child(i: Int): Asn1 = children.getOrNull(i) ?: throw broken()

    fun tagged(tag: Int): Asn1? = children.firstOrNull { it.tag == tag }

    fun content(): ByteArray = bytes.read(from, to)

    /** L'elemento intero, intestazione compresa. */
    fun encoded(): ByteArray = bytes.read(start, end)

    /** Un identificatore come «1.2.840.113549.1.7.2». */
    fun oid(): String {
        if (tag != 6) throw broken()
        val out = StringBuilder()
        var n = 0L
        for (b in content().take(100)) {
            n = n shl 7 or (b.toLong() and 0x7f)
            if (b < 0) continue
            if (out.isEmpty()) {
                val first = minOf(2, n / 40)
                out.append(first).append('.').append(n - first * 40)
            } else out.append('.').append(n)
            n = 0
        }
        return out.toString()
    }

    fun text(): String {
        val b = content()
        return when (tag) {
            0x1e -> String(b, Charsets.UTF_16BE)
            0x14 -> String(b, Charsets.ISO_8859_1)
            else -> Cards.decode(b)
        }
    }

    /** I pezzi del contenuto di una stringa di byte, che in BER può essere spezzata in tante. */
    fun pieces(): List<LongRange> {
        val out = ArrayList<LongRange>()
        fun visit(x: Asn1) {
            // la stringa spezzata può averne centinaia di migliaia: si scorrono senza tenerle tutte
            if (!x.constructed) {
                if (x.to > x.from) out += x.from until x.to
                return
            }
            var at = x.from
            while (at < x.to) {
                if (out.size > MAX_PIECES) throw broken()
                val c = read(x.bytes, at, x.to, x.depth + 1)
                visit(c)
                at = c.end
            }
        }
        visit(this)
        return out
    }

    companion object {
        private const val MAX_CHILDREN = 20_000
        private const val MAX_PIECES = 500_000
        private const val MAX_DEPTH = 40

        fun broken() = UnreadableException(tr(R.string.card_signed_damaged))

        fun read(bytes: SourceBytes): Asn1 = read(bytes, 0, bytes.size, 0)

        private fun read(bytes: SourceBytes, at: Long, limit: Long, depth: Int): Asn1 {
            if (depth > MAX_DEPTH) throw broken()
            val tag = bytes.byte(at)
            var i = at + 1
            if (tag and 0x1f == 0x1f) while (bytes.byte(i++) and 0x80 != 0) if (i - at > 6) throw broken()
            val first = bytes.byte(i++)
            if (first == 0x80) {
                // lunghezza non detta: finisce con due byte a zero, che si trovano solo scorrendo quello che c'è dentro
                if (tag and 0x20 == 0) throw broken()
                val from = i
                while (bytes.byte(i) != 0 || bytes.byte(i + 1) != 0) i = read(bytes, i, limit, depth + 1).end
                if (i + 2 > limit) throw broken()
                return Asn1(bytes, tag, at, from, i, i + 2, depth)
            }
            var length = first.toLong()
            if (first > 0x80) {
                if (first > 0x86) throw broken()
                length = 0
                repeat(first and 0x7f) { length = length shl 8 or bytes.byte(i++).toLong() }
            }
            if (length > limit - i) throw broken()
            return Asn1(bytes, tag, at, i, i + length, i + length, depth)
        }
    }
}
