package net.maxeo.casadoc.content

import java.io.Closeable
import java.io.FilterInputStream
import java.io.InputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile

/** Uno zip letto voce per voce: con ZipFile se è un file, se no dal canale con [ZipIndex]. Chi lo riceve lo deve chiudere. */
interface ZipSource : Closeable {
    val count: Int
    fun entries(): Sequence<ZipEntry>
    fun entry(name: String): ZipEntry?
    fun stream(entry: ZipEntry): InputStream?

    companion object {
        fun open(content: Content, charset: Charset = Charsets.UTF_8): ZipSource = content.file?.let { FileZip(ZipFile(it, charset)) } ?: ZipIndex.open(content, charset)
    }
}

/**
 * I byte di [entry] fermati se sono più di quanti ne dice l'indice, che i limiti di chi legge hanno già contato: ZipFile non lo fa. Un errore
 * piccolo si perdona. Con [wrapped] vale anche la misura dei file oltre i 4 GB che alcuni programmi scrivono tagliata a 32 bit.
 */
internal class Measured(source: InputStream, entry: ZipEntry, wrapped: Boolean = false) : FilterInputStream(source) {
    // deflate stringe al più mille volte: 4 GB veri ne occupano almeno 4 milioni
    private var left = if (entry.size < 0 || wrapped && entry.compressedSize >= 4_000_000) Long.MAX_VALUE else maxOf(entry.size, FORGIVEN)

    private fun count(n: Int): Int {
        left -= maxOf(0, n)
        if (left < 0) throw ZipException("voce più lunga di quanto dice")
        return n
    }

    override fun read(): Int = super.read().also { if (it >= 0) count(1) }
    override fun read(b: ByteArray, off: Int, len: Int): Int = count(super.read(b, off, len))
    override fun skip(n: Long): Long = super.skip(n).also { left -= it }
    override fun markSupported() = false

    private companion object {
        const val FORGIVEN = 1L shl 20
    }
}

private class FileZip(private val zip: ZipFile) : ZipSource {
    override val count get() = zip.size()
    override fun entries(): Sequence<ZipEntry> = zip.entries().asSequence()
    override fun entry(name: String): ZipEntry? = zip.getEntry(name)
    override fun stream(entry: ZipEntry): InputStream? = zip.getInputStream(entry)
    override fun close() = zip.close()
}
