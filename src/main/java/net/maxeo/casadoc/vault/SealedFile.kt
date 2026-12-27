package net.maxeo.casadoc.vault

import com.google.crypto.tink.subtle.AesGcmHkdfStreaming
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.channels.ClosedChannelException
import java.nio.channels.NonWritableChannelException
import java.nio.channels.SeekableByteChannel
import java.security.GeneralSecurityException

/** Un file cifrato a blocchi con lo schema di Tink: si legge da un punto qualsiasi aprendo solo i blocchi che servono. */
internal object SealedFile {
    const val SEGMENT = 256 * 1024
    private fun scheme(key: ByteArray) = AesGcmHkdfStreaming(key, "HmacSha256", Seals.KEY, SEGMENT, 0)
    private val measure = scheme(ByteArray(Seals.KEY))

    /** Quanto occupa sul disco un file di [plain] byte. */
    fun sizeOf(plain: Long): Long = measure.expectedCiphertextSize(plain)

    fun writer(out: OutputStream, key: ByteArray, about: ByteArray): OutputStream = scheme(key).newEncryptingStream(out, about)

    /**
     * Apre [file], che in chiaro è di [size] byte. Tink da solo non si accorge di un file tagliato finché non ne legge la fine, e ne dà una
     * misura sbagliata: qui la misura si confronta e l'ultimo blocco si prova subito.
     */
    fun open(file: File, key: ByteArray, about: ByteArray, size: Long): SeekableByteChannel {
        val input = FileInputStream(file)
        try {
            if (input.channel.size() != sizeOf(size)) throw VaultException(VaultProblem.DAMAGED)
            if (size == 0L) {
                if (scheme(key).newDecryptingStream(input, about).read() != -1) throw VaultException(VaultProblem.DAMAGED)
                input.channel.position(0)
            }
            val channel = scheme(key).newSeekableDecryptingChannel(input.channel, about)
            if (size > 0) {
                channel.position(size - 1)
                if (channel.read(ByteBuffer.allocate(1)) != 1) throw VaultException(VaultProblem.DAMAGED)
                channel.position(0)
            }
            return SealedChannel(channel, size)
        } catch (e: Throwable) {
            input.close()
            throw if (e is Exception) readable(e) else e
        }
    }

    /** Un blocco che non si apre è rovinato; un disco che non risponde no, e resta l'errore che è. */
    fun readable(e: Exception): Exception = if (e is GeneralSecurityException || e is IOException && e.cause is GeneralSecurityException) VaultException(VaultProblem.DAMAGED, e) else e
}

/** Una lettura del file in chiaro, che da un altro thread si può chiudere: chi stava leggendo riceve un errore, non dei byte sbagliati. */
private class SealedChannel(private val base: SeekableByteChannel, private val size: Long) : SeekableByteChannel {
    private var at = 0L
    @Volatile private var closed = false

    private fun check() {
        if (closed) throw ClosedChannelException()
    }

    @Synchronized override fun read(dst: ByteBuffer): Int {
        check()
        if (!dst.hasRemaining()) return 0
        if (at >= size) return -1
        try {
            base.position(at)
            val n = base.read(dst)
            // la misura è già stata controllata: prima della fine qualcosa c'è sempre
            if (n <= 0) throw VaultException(VaultProblem.DAMAGED)
            at += n
            return n
        } catch (e: Exception) {
            throw SealedFile.readable(e)
        }
    }

    @Synchronized override fun position(): Long {
        check()
        return at
    }

    @Synchronized override fun position(newPosition: Long): SeekableByteChannel {
        check()
        require(newPosition >= 0)
        at = newPosition
        return this
    }

    override fun size(): Long {
        check()
        return size
    }

    override fun write(src: ByteBuffer): Int = throw NonWritableChannelException()
    override fun truncate(size: Long): SeekableByteChannel = throw NonWritableChannelException()
    override fun isOpen() = !closed

    override fun close() {
        closed = true
        synchronized(this) { base.close() }
    }
}

/** Il canale come flusso, che chiudendosi chiude anche lui. */
internal class ChannelInput(private val channel: SeekableByteChannel) : InputStream() {
    override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xff }
    override fun read(b: ByteArray, off: Int, len: Int): Int = if (len == 0) 0 else channel.read(ByteBuffer.wrap(b, off, len))
    override fun skip(n: Long): Long {
        val from = channel.position()
        val to = minOf(channel.size(), from + maxOf(0, n))
        channel.position(to)
        return to - from
    }

    override fun available(): Int = minOf(channel.size() - channel.position(), Int.MAX_VALUE.toLong()).toInt()
    override fun close() = channel.close()
}
