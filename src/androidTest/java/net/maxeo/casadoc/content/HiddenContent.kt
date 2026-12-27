package net.maxeo.casadoc.content

import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.ClosedChannelException
import java.nio.channels.NonWritableChannelException
import java.nio.channels.SeekableByteChannel
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/** Un contenuto che un file non è: sta in un array e dà i byte a pezzetti, anche uno solo. Conta quello che resta aperto; con [lock] si chiude tutto. */
class HiddenContent(override val name: String, private val bytes: ByteArray?, seed: Int = 1, override val copies: CopyRule = CopyRule.NEVER) : Content {
    constructor(file: File) : this(file.name, if (file.isFile) file.readBytes() else null)

    private val random = Random(seed)
    @Volatile private var locked = false
    val open = AtomicInteger()

    override val size get() = bytes?.size?.toLong() ?: 0

    fun lock() {
        locked = true
    }

    private fun some(wanted: Int) = synchronized(random) { if (random.nextInt(8) == 0) 1 else random.nextInt(wanted) + 1 }

    override fun channel(): SeekableByteChannel {
        val all = bytes ?: throw FileNotFoundException(name)
        if (locked) throw IOException("chiuso")
        open.incrementAndGet()
        return object : SeekableByteChannel {
            private var closed = false
            private var at = 0L

            override fun read(into: ByteBuffer): Int {
                if (closed || locked) throw ClosedChannelException()
                if (!into.hasRemaining()) return 0
                if (at >= all.size) return -1
                val n = some(minOf(into.remaining().toLong(), all.size - at).toInt())
                into.put(all, at.toInt(), n)
                at += n
                return n
            }

            override fun position() = at
            override fun position(to: Long) = apply { at = to }
            override fun size() = all.size.toLong()
            override fun isOpen() = !closed && !locked
            override fun close() {
                if (!closed) open.decrementAndGet()
                closed = true
            }

            override fun write(from: ByteBuffer): Int = throw NonWritableChannelException()
            override fun truncate(size: Long): SeekableByteChannel = throw NonWritableChannelException()
        }
    }

    override fun stream(): InputStream = channel().let { c ->
        object : InputStream() {
            override fun read() = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xff }
            override fun read(b: ByteArray, off: Int, len: Int) = c.read(ByteBuffer.wrap(b, off, len))
            override fun close() = c.close()
        }
    }
}
