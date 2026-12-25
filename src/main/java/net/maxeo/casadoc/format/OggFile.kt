package net.maxeo.casadoc.format

import java.io.File
import java.io.RandomAccessFile

/**
 * Un file Ogg Opus visto dalle sue pagine: quanto dura davvero e dove finisce l'ultima pagina intera. Serve per le
 * registrazioni: se l'app muore a metà, il file si taglia lì e resta valido.
 */
object OggFile {
    class Info(val seconds: Double, val validBytes: Long)

    /** null se non è un Ogg Opus con almeno un po' di audio. */
    fun inspect(file: File): Info? = RandomAccessFile(file, "r").use(::inspect)

    private fun inspect(f: RandomAccessFile): Info? {
        val length = f.length()
        val header = ByteArray(27)
        var at = 0L
        var granule = 0L
        var preSkip = -1
        while (at + header.size <= length) {
            f.seek(at)
            f.readFully(header)
            if (String(header, 0, 4, Charsets.ISO_8859_1) != "OggS") break
            val segments = ByteArray(header[26].toInt() and 0xff)
            if (at + header.size + segments.size > length) break
            f.readFully(segments)
            val body = segments.sumOf { it.toInt() and 0xff }
            val end = at + header.size + segments.size + body
            if (end > length) break
            if (preSkip < 0) {
                val head = ByteArray(minOf(body, 19))
                f.readFully(head)
                if (head.size < 12 || String(head, 0, 8, Charsets.ISO_8859_1) != "OpusHead") return null
                preSkip = (head[10].toInt() and 0xff) or ((head[11].toInt() and 0xff) shl 8)
            }
            var g = 0L
            for (i in 13 downTo 6) g = (g shl 8) or (header[i].toLong() and 0xff)
            if (g > granule) granule = g
            at = end
        }
        return if (preSkip < 0 || granule <= preSkip) null else Info((granule - preSkip) / 48000.0, at)
    }

    /** Taglia una pagina lasciata a metà; dà la durata in secondi, o null se non c'è audio da tenere. */
    fun repair(file: File): Double? {
        val info = inspect(file) ?: return null
        if (info.validBytes < file.length()) RandomAccessFile(file, "rw").use {
            it.setLength(info.validBytes)
            it.fd.sync()
        }
        return info.seconds
    }
}
