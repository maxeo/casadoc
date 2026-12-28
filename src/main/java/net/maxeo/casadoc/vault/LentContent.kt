package net.maxeo.casadoc.vault

import java.io.File
import java.io.InputStream
import java.nio.channels.SeekableByteChannel
import net.maxeo.casadoc.content.Content

/**
 * Un file della cassaforte dato a un'altra app. Ha una copia della sola chiave di quel file ([secret], o il contenuto stesso se è piccolo): così
 * la cassaforte si chiude quando deve, e chi sta leggendo finisce. Chiudendolo si azzera, e chi legge ancora riceve un errore.
 */
class LentContent internal constructor(override val name: String, override val size: Long, private val from: File?, private val bound: ByteArray, private val secret: ByteArray) : Content, AutoCloseable {
    private val channels = HashSet<SeekableByteChannel>()
    private var closed = false

    override fun stream(): InputStream = ChannelInput(channel())

    @Synchronized override fun channel(): SeekableByteChannel {
        if (closed) throw VaultException(VaultProblem.CLOSED)
        return (if (from == null) MemoryChannel(secret.copyOf()) else SealedFile.open(from, secret, bound, size)).also { channels += it }
    }

    override fun close() {
        val open = synchronized(this) {
            closed = true
            secret.fill(0)
            channels.toList().also { channels.clear() }
        }
        open.forEach { runCatching { it.close() } }
    }
}
