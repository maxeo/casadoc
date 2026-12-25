package net.maxeo.casadoc.backup

import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

private const val TAG = 16

/** Chiude e apre un blocco: AES-256-GCM, o senza password il contenuto in chiaro seguito da un'impronta, che riconosce i guasti ma non chi li fa apposta. */
private class Sealer(private val header: BackupHeader, key: ByteArray?) {
    private val key = key?.let { SecretKeySpec(it, "AES") }
    private val cipher = if (key == null) null else Cipher.getInstance("AES/GCM/NoPadding")

    private fun digest(index: Int, last: Boolean, b: ByteArray, size: Int) = MessageDigest.getInstance("SHA-256").run {
        update(header.bytes)
        update(header.nonce(index, last))
        update(b, 0, size)
        digest().copyOf(TAG)
    }

    fun seal(index: Int, last: Boolean, b: ByteArray, size: Int, out: ByteArray): Int {
        if (cipher == null) {
            b.copyInto(out, 0, 0, size)
            digest(index, last, b, size).copyInto(out, size)
            return size + TAG
        }
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG * 8, header.nonce(index, last)))
        cipher.updateAAD(header.bytes)
        return cipher.doFinal(b, 0, size, out, 0)
    }

    /** I byte in chiaro messi in [out], o -1 se il blocco non è quello scritto. */
    fun open(index: Int, last: Boolean, b: ByteArray, size: Int, out: ByteArray): Int {
        if (size < TAG) return -1
        val plain = size - TAG
        if (cipher == null) {
            if (!MessageDigest.isEqual(digest(index, last, b, plain), b.copyOfRange(plain, size))) return -1
            b.copyInto(out, 0, 0, plain)
            return plain
        }
        return try {
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG * 8, header.nonce(index, last)))
            cipher.updateAAD(header.bytes)
            cipher.doFinal(b, 0, size, out, 0)
        } catch (e: GeneralSecurityException) {
            -1
        }
    }
}

/** Scrive a blocchi in [out], intestazione compresa. Senza [finish] la copia resta tagliata, e chi la legge se ne accorge. */
internal class ChunkOutput(private val out: OutputStream, private val header: BackupHeader, key: ByteArray?) : OutputStream() {
    private val sealer = Sealer(header, key)
    private val plain = ByteArray(header.chunk)
    private val closed = ByteArray(header.chunk + TAG)
    private var size = 0
    private var index = 0

    init {
        out.write(header.bytes)
    }

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    override fun write(b: ByteArray, off: Int, len: Int) {
        var from = off
        var left = len
        while (left > 0) {
            // un blocco pieno si scrive solo quando arriva altro: potrebbe essere l'ultimo
            if (size == plain.size) emit(false)
            val n = minOf(left, plain.size - size)
            b.copyInto(plain, size, from, from + n)
            size += n
            from += n
            left -= n
        }
    }

    private fun emit(last: Boolean) {
        out.write(closed, 0, sealer.seal(index, last, plain, size, closed))
        // il conto dei blocchi sta in quattro byte: oltre si riuserebbe un nonce
        check(index != -1) { "troppi blocchi" }
        index++
        size = 0
    }

    fun finish() {
        emit(true)
        out.flush()
    }
}

/** Legge una copia a blocchi: dà solo byte già controllati. */
internal class ChunkInput(private val input: InputStream, private val header: BackupHeader, key: ByteArray?) : InputStream() {
    private val sealer = Sealer(header, key)
    private val plain = ByteArray(header.chunk)
    private var now = ByteArray(header.chunk + TAG)
    private var next = ByteArray(header.chunk + TAG)
    private var ahead = input.fill(next)
    private var index = 0
    private var last = false
    private var at = 0
    private var size = 0

    override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xff }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        while (at == size) {
            if (last) return -1
            advance()
        }
        val n = minOf(len, size - at)
        plain.copyInto(b, off, at, at + n)
        at += n
        return n
    }

    private fun advance() {
        val got = ahead
        if (got == 0) throw BackupException(BackupProblem.CUT)
        now = next.also { next = now }
        ahead = if (got == now.size) input.fill(next) else 0
        last = ahead == 0
        size = sealer.open(index, last, now, got, plain)
        at = 0
        if (size < 0) {
            size = 0
            // il blocco è buono ma non è l'ultimo: il resto manca
            throw BackupException(if (last && sealer.open(index, false, now, got, plain) >= 0) BackupProblem.CUT else BackupProblem.DAMAGED)
        }
        index++
    }
}
