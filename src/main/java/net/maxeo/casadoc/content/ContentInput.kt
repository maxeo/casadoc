package net.maxeo.casadoc.content

import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel

/** La lettura di RandomAccessFile, coi suoi stessi nomi, anche di un contenuto che non è un file. Si apre con [input]. */
abstract class ContentInput internal constructor() : Closeable {
    abstract val filePointer: Long

    abstract fun length(): Long
    abstract fun seek(at: Long)
    abstract fun read(): Int

    /** Dà meno byte di [count] solo in fondo; -1 se è già finito. */
    abstract fun read(into: ByteArray, from: Int, count: Int): Int

    fun read(into: ByteArray) = read(into, 0, into.size)

    fun readFully(into: ByteArray, from: Int = 0, count: Int = into.size - from) {
        var n = 0
        while (n < count) n += read(into, from + n, count - n).also { if (it < 0) throw EOFException() }
    }

    private val few = ByteArray(8)

    private fun number(bytes: Int): Long {
        readFully(few, 0, bytes)
        return (0 until bytes).fold(0L) { a, i -> a shl 8 or (few[i].toLong() and 0xff) }
    }

    fun readByte() = number(1).toByte()
    fun readUnsignedByte() = number(1).toInt()
    fun readUnsignedShort() = number(2).toInt()
    fun readInt() = number(4).toInt()
    fun readLong() = number(8)

    /** Quello che resta da qui in poi; non chiude niente. */
    fun rest(): InputStream = object : InputStream() {
        override fun read() = this@ContentInput.read()
        override fun read(b: ByteArray, off: Int, len: Int) = if (len == 0) 0 else this@ContentInput.read(b, off, len)
    }
}

internal class FileInput(file: File) : ContentInput() {
    private val f = RandomAccessFile(file, "r")
    override val filePointer get() = f.filePointer
    override fun length() = f.length()
    override fun seek(at: Long) = f.seek(at)
    override fun read() = f.read()
    override fun read(into: ByteArray, from: Int, count: Int) = f.read(into, from, count)
    override fun close() = f.close()
}

/** Su un canale che può dare i byte a pezzetti; quelli letti da poco si tengono, perché tanti lettori vanno di quattro in quattro. */
internal class ChannelInput(private val channel: SeekableByteChannel) : ContentInput() {
    private val size = try {
        channel.size()
    } catch (e: Throwable) {
        channel.close()
        throw e
    }
    private val window = ByteArray(8192)
    private var windowAt = 0L
    private var windowSize = 0
    private var at = 0L

    override val filePointer get() = at
    override fun length() = size

    override fun seek(at: Long) {
        if (at < 0) throw IOException("posizione negativa")
        this.at = at
    }

    override fun read(): Int {
        if (!inWindow() && !fill()) return -1
        return window[(at++ - windowAt).toInt()].toInt() and 0xff
    }

    override fun read(into: ByteArray, from: Int, count: Int): Int {
        if (count == 0) return 0
        var done = 0
        while (done < count) {
            if (!inWindow() && count - done >= window.size) {
                val n = take(at, into, from + done, count - done)
                at += n
                done += n
                break
            }
            if (!inWindow() && !fill()) break
            val n = minOf(count - done, (windowAt + windowSize - at).toInt())
            window.copyInto(into, from + done, (at - windowAt).toInt(), (at - windowAt).toInt() + n)
            at += n
            done += n
        }
        return if (done == 0) -1 else done
    }

    private fun inWindow(): Boolean {
        // da chiuso non si danno nemmeno i byte già in memoria
        if (!channel.isOpen) throw IOException("contenuto chiuso")
        return at >= windowAt && at < windowAt + windowSize
    }

    private fun fill(): Boolean {
        windowSize = 0
        windowSize = take(at, window, 0, window.size)
        windowAt = at
        return windowSize > 0
    }

    /** Tutti i byte chiesti, salvo in fondo. */
    private fun take(at: Long, into: ByteArray, from: Int, count: Int): Int {
        if (at >= size) return 0
        channel.position(at)
        val b = ByteBuffer.wrap(into, from, count)
        var still = 0
        while (b.hasRemaining()) {
            val n = channel.read(b)
            if (n < 0) break
            // un canale che non dà mai niente farebbe girare a vuoto per sempre
            if (n > 0) still = 0 else if (++still > 1000) throw IOException("il contenuto non risponde")
        }
        return count - b.remaining()
    }

    override fun close() = channel.close()
}
