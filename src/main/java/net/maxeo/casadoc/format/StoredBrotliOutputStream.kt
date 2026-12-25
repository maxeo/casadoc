package net.maxeo.casadoc.format

import java.io.OutputStream

/**
 * Uno stream Brotli valido (RFC 7932) senza compressione: meta-block «non compressi» da al più 64 KiB, ognuno con tre byte
 * di intestazione, scritti a flusso. Evita una libreria nativa: audio e foto sono già compressi.
 *
 * I bit si contano dal meno significativo. In testa allo stream un bit 0 (finestra di 64 KiB); poi per ogni pezzo ISLAST=0,
 * MNIBBLES=00 (lunghezza in quattro gruppi di 4 bit), MLEN-1 in 16 bit, ISUNCOMPRESSED=1, zeri fino al byte intero, e i
 * dati così come sono. In fondo ISLAST=1 e ISLASTEMPTY=1.
 */
class StoredBrotliOutputStream(private val out: OutputStream) : OutputStream() {
    private val buffer = ByteArray(MAX_BLOCK)
    private var used = 0
    private var started = false
    private var finished = false

    override fun write(b: Int) {
        if (used == buffer.size) emit()
        buffer[used++] = b.toByte()
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        var at = off
        while (at < off + len) {
            if (used == buffer.size) emit()
            val n = minOf(buffer.size - used, off + len - at)
            b.copyInto(buffer, used, at, at + n)
            used += n
            at += n
        }
    }

    private fun emit() {
        if (used == 0) return
        // ISLAST (1 bit) e MNIBBLES (2 bit) a zero, poi MLEN-1 (16 bit) e ISUNCOMPRESSED (1 bit)
        var bits = ((used - 1) shl 3) or (1 shl 19)
        if (!started) bits = bits shl 1   // il bit della finestra davanti a tutto
        started = true
        repeat(3) { out.write(bits ushr (8 * it) and 0xff) }
        out.write(buffer, 0, used)
        used = 0
    }

    /** Chiude lo stream Brotli senza chiudere quello sotto. */
    fun finish() {
        if (finished) return
        finished = true
        emit()
        out.write(if (started) 0b11 else 0b110)
        out.flush()
    }

    override fun flush() = Unit

    override fun close() {
        finish()
        out.close()
    }

    private companion object {
        const val MAX_BLOCK = 1 shl 16
    }
}
