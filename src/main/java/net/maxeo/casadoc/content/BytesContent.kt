package net.maxeo.casadoc.content

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.ClosedChannelException
import java.nio.channels.NonWritableChannelException
import java.nio.channels.SeekableByteChannel

/** Un contenuto già tutto in memoria: quello tirato fuori da un altro che non si può scrivere sul disco. */
class BytesContent(override val name: String, private val bytes: ByteArray) : Content {
    override val size get() = bytes.size.toLong()

    override fun stream(): InputStream = ByteArrayInputStream(bytes)

    override fun channel() = object : SeekableByteChannel {
        private var open = true
        private var at = 0L

        override fun read(into: ByteBuffer): Int {
            if (!open) throw ClosedChannelException()
            if (at >= bytes.size) return -1
            val n = minOf(into.remaining().toLong(), bytes.size - at).toInt()
            into.put(bytes, at.toInt(), n)
            at += n
            return n
        }

        override fun position() = at
        override fun position(to: Long) = apply { if (to < 0) throw IOException("posizione negativa") else at = to }
        override fun size() = bytes.size.toLong()
        override fun isOpen() = open
        override fun close() {
            open = false
        }

        override fun write(from: ByteBuffer): Int = throw NonWritableChannelException()
        override fun truncate(size: Long): SeekableByteChannel = throw NonWritableChannelException()
    }
}
