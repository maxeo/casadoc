package net.maxeo.casadoc.photo.decode

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.ContentInput
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.input

/** Il file chiede troppo lavoro per quello che serve. Non è una [IOException]: chi legge non deve prenderla per un pezzo rovinato e andare avanti. */
class TooSlowException : RuntimeException()

/** Un file (o un pezzo già in memoria) da leggere in qualunque punto: del file si tengono solo gli ultimi blocchi toccati. */
class Input private constructor(private val file: ContentInput?, whole: ByteArray?) : Closeable {
    constructor(content: Content) : this(content.input(), null)
    constructor(file: File) : this(file.content())
    constructor(bytes: ByteArray) : this(null, bytes)

    val size: Long = whole?.size?.toLong() ?: file!!.length()

    /** L'ordine dei byte di [u16], [u32] e parenti; lo decide chi legge il formato. */
    var little = false

    /** Entro quando si deve finire, in `System.nanoTime`; null senza fretta. Passato, ogni lettura lancia [TooSlowException]. */
    var deadline: Long? = null
    private var reads = 0

    /** Concede [seconds] da adesso: per le miniature, che nessuno aspetta guardando. */
    fun within(seconds: Int) = apply { deadline = System.nanoTime() + seconds * 1_000_000_000L }

    fun checkTime() {
        val d = deadline ?: return
        if (System.nanoTime() - d > 0) throw TooSlowException()
    }

    private var block: ByteArray = whole ?: ByteArray(0)
    private var from = 0L
    private var until = whole?.size?.toLong() ?: 0L
    private val recent = object : LinkedHashMap<Long, ByteArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>) = size > BLOCKS
    }

    fun u8(at: Long): Int {
        if (++reads and 0xfff == 0) checkTime()
        if (at < from || at >= until) load(at)
        return block[(at - from).toInt()].toInt() and 0xff
    }

    fun u8(at: Int) = u8(at.toLong())

    private fun load(at: Long) {
        if (at < 0 || at >= size) throw EOFException("fine del file")
        val start = at / BLOCK * BLOCK
        block = recent.getOrPut(start) {
            ByteArray(minOf(BLOCK.toLong(), size - start).toInt()).also {
                file!!.seek(start)
                file.readFully(it)
            }
        }
        from = start
        until = start + block.size
    }

    fun u16(at: Long): Int = if (little) u8(at) or (u8(at + 1) shl 8) else (u8(at) shl 8) or u8(at + 1)
    fun s16(at: Long): Int = u16(at).toShort().toInt()
    fun s32(at: Long): Int = if (little) u16(at) or (u16(at + 2) shl 16) else (u16(at) shl 16) or u16(at + 2)
    fun u32(at: Long): Long = s32(at).toLong() and 0xffffffffL
    fun s64(at: Long): Long = if (little) u32(at) or (u32(at + 4) shl 32) else (u32(at) shl 32) or u32(at + 4)
    fun f32(at: Long): Float = Float.fromBits(s32(at))

    fun text(at: Long, length: Int): String = String(CharArray(length) { u8(at + it).toChar() })

    fun has(at: Long, text: String) = at >= 0 && at + text.length <= size && text.indices.all { u8(at + it) == text[it].code }

    fun has(at: Long, vararg bytes: Int) = at >= 0 && at + bytes.size <= size && bytes.indices.all { u8(at + it) == bytes[it] }

    /** [length] byte da [at]; se il file finisce prima, quelli che ci sono e zeri. */
    fun read(at: Long, into: ByteArray, length: Int = into.size): Int {
        checkTime()
        val n = minOf(length.toLong(), size - at).coerceAtLeast(0).toInt()
        if (file == null) System.arraycopy(block, minOf(at, size).toInt(), into, 0, n) else if (n > 0) {
            file.seek(at)
            file.readFully(into, 0, n)
        }
        java.util.Arrays.fill(into, n, length, 0)
        return n
    }

    /** Un pezzo intero in memoria, al più [MAX_PIECE]: la lunghezza la dice il file e può essere finta. */
    fun bytes(at: Long, length: Long): ByteArray {
        if (at < 0 || length < 0 || at > size) throw EOFException("fine del file")
        val n = minOf(length, size - at)
        if (n > MAX_PIECE) throw IOException("pezzo troppo grande")
        return ByteArray(n.toInt()).also { read(at, it) }
    }

    fun stream(at: Long, length: Long = size - at): InputStream = object : InputStream() {
        private var next = at
        private val end = minOf(size, at + length)
        override fun read(): Int = if (next >= end) -1 else u8(next++)
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (next >= end) return -1
            u8(next)
            val n = minOf(len.toLong(), until - next, end - next).toInt()
            System.arraycopy(block, (next - from).toInt(), b, off, n)
            next += n
            return n
        }
    }

    override fun close() {
        file?.close()
    }

    companion object {
        private const val BLOCK = 1 shl 16
        private const val BLOCKS = 24
        const val MAX_PIECE = 96L shl 20
    }
}

/** Legge fino a riempire [into] o alla fine; dà quanti byte sono arrivati e azzera il resto. */
fun InputStream.fill(into: ByteArray, length: Int = into.size): Int {
    var n = 0
    try {
        while (n < length) n += read(into, n, length - n).also { if (it <= 0) return n }
    } catch (e: IOException) {
        // un flusso compresso rovinato: si tiene quello che è uscito fin lì
        return n
    } finally {
        java.util.Arrays.fill(into, n, length, 0)
    }
    return n
}

/** [bytes] decompressi con zlib, al più [limit] byte: quello che si riesce, se il flusso è rovinato. */
fun inflate(bytes: ByteArray, limit: Int, raw: Boolean = false): ByteArray {
    val inflater = Inflater(raw)
    try {
        val out = ByteArrayOutputStream(minOf(limit, bytes.size * 3 + 64))
        val stream = InflaterInputStream(bytes.inputStream(), inflater)
        val chunk = ByteArray(1 shl 14)
        try {
            while (out.size() < limit) {
                val n = stream.read(chunk, 0, minOf(chunk.size, limit - out.size()))
                if (n < 0) break
                out.write(chunk, 0, n)
            }
        } catch (e: IOException) {
            if (out.size() == 0) throw e
        }
        return out.toByteArray()
    } finally {
        inflater.end()
    }
}
