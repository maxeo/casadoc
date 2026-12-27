package net.maxeo.casadoc.content

import java.io.Closeable
import java.io.InputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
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

private class FileZip(private val zip: ZipFile) : ZipSource {
    override val count get() = zip.size()
    override fun entries(): Sequence<ZipEntry> = zip.entries().asSequence()
    override fun entry(name: String): ZipEntry? = zip.getEntry(name)
    override fun stream(entry: ZipEntry): InputStream? = zip.getInputStream(entry)
    override fun close() = zip.close()
}
