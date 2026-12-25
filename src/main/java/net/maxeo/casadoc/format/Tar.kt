package net.maxeo.casadoc.format

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Una voce dell'archivio: nome (byte come caratteri), tipo ('0' file, '5' cartella…), misura in byte. */
class TarEntry(val name: String, val type: Char, val size: Long)

private const val BLOCK = 512
private const val BROKEN = "intestazione TAR rovinata"
private const val TRUNCATED = "TAR troncato"
private const val NUL = "\u0000"

/** Lettore TAR ustar a flusso: [next] passa alla voce dopo, [read] legge il contenuto di quella corrente. */
class TarReader(private val input: InputStream) {
    private val header = ByteArray(BLOCK)
    private var remaining = 0L
    private var padding = 0

    /** La voce dopo, o null al blocco vuoto che chiude l'archivio. */
    fun next(): TarEntry? {
        skip(remaining + padding)
        var at = 0
        while (at < BLOCK) {
            val n = input.read(header, at, BLOCK - at)
            if (n < 0) throw IOException(TRUNCATED)
            at += n
        }
        if (header.all { it.toInt() == 0 }) return null
        if (number(148, 8) != checksum(header)) throw IOException(BROKEN)
        val size = number(124, 12)
        val prefix = if (text(257, 5) == "ustar") text(345, 155) else ""
        val name = text(0, 100)
        val type = (header[156].toInt() and 0xff).toChar()
        remaining = size
        padding = ((BLOCK - size % BLOCK) % BLOCK).toInt()
        return TarEntry(if (prefix.isEmpty()) name else "$prefix/$name", if (type.code == 0) '0' else type, size)
    }

    /** Come InputStream.read, ma si ferma alla fine della voce. */
    fun read(buffer: ByteArray): Int {
        if (remaining == 0L) return -1
        val n = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
        if (n < 0) throw IOException(TRUNCATED)
        remaining -= n
        return n
    }

    private fun skip(bytes: Long) {
        var left = bytes
        val buffer = ByteArray(minOf(left, 64 * 1024L).toInt())
        while (left > 0) {
            val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (n < 0) throw IOException(TRUNCATED)
            left -= n
        }
        remaining = 0
        padding = 0
    }

    private fun text(at: Int, length: Int): String {
        var end = at
        while (end < at + length && header[end].toInt() != 0) end++
        return String(header, at, end - at, Charsets.ISO_8859_1)
    }

    // ottale, o la forma binaria (bit alto del primo byte) per le misure oltre 8 GiB
    private fun number(at: Int, length: Int): Long {
        if (header[at].toInt() and 0x80 != 0) {
            if (length < 9) throw IOException(BROKEN)
            var n = 0L
            for (i in at + length - 8 until at + length) n = (n shl 8) or (header[i].toLong() and 0xff)
            if (n < 0 || n > Long.MAX_VALUE / 2) throw IOException(BROKEN)
            return n
        }
        val t = text(at, length).trim()
        if (t.any { it !in '0'..'7' }) throw IOException(BROKEN)
        return if (t.isEmpty()) 0 else t.toLong(8)
    }
}

/** Scrive un archivio TAR ustar a flusso. */
class TarWriter(private val out: OutputStream) {
    fun directory(name: String) = header(name.trimEnd('/') + "/", '5', 0)

    /** Una voce file: [data] deve dare esattamente [size] byte. */
    fun file(name: String, size: Long, data: InputStream) {
        header(name, '0', size)
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = data.read(buffer)
            if (n < 0) break
            total += n
            if (total > size) break
            out.write(buffer, 0, n)
        }
        if (total != size) throw IOException("«$name» è cambiato mentre si scriveva")
        out.write(ByteArray(((BLOCK - size % BLOCK) % BLOCK).toInt()))
    }

    /** I due blocchi vuoti che chiudono l'archivio. */
    fun finish() = out.write(ByteArray(BLOCK * 2))

    private fun header(path: String, type: Char, size: Long) {
        val h = ByteArray(BLOCK)
        fun put(s: String, at: Int) = s.toByteArray(Charsets.US_ASCII).copyInto(h, at)
        val (name, prefix) = split(path)
        put(name, 0)
        put(if (type == '5') "0000755" else "0000644", 100)
        put("0000000", 108)
        put("0000000", 116)
        val octal = size.toString(8)
        if (octal.length < 12) put(octal.padStart(11, '0'), 124)
        else {
            for (i in 0 until 8) h[124 + 11 - i] = (size ushr (8 * i)).toByte()
            h[124] = 0x80.toByte()
        }
        put(MODIFIED.toString(8).padStart(11, '0'), 136)
        h[156] = type.code.toByte()
        put("ustar" + NUL + "00", 257)
        put(prefix, 345)
        put(checksum(h).toString(8).padStart(6, '0') + NUL + " ", 148)
        out.write(h)
    }

    // nomi oltre 100 caratteri: il campo prefix di ustar (fino a 155), spezzato su una barra
    private fun split(path: String): Pair<String, String> {
        if (path.length <= 100) return path to ""
        var i = path.indexOf('/')
        while (i >= 0) {
            if (i <= 155 && path.length - i - 1 in 1..100) return path.substring(i + 1) to path.substring(0, i)
            i = path.indexOf('/', i + 1)
        }
        throw IOException("nome troppo lungo per l'archivio")
    }

    private companion object {
        /** 1 gennaio 2000: lo stesso contenuto dà lo stesso file. */
        const val MODIFIED = 946684800L
    }
}

private fun checksum(h: ByteArray): Long {
    var n = 0L
    for (i in h.indices) n += if (i in 148..155) 32 else h[i].toInt() and 0xff
    return n
}
