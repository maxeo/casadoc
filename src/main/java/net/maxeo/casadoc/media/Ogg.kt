package net.maxeo.casadoc.media

import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.ContentInput
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.input
import java.io.File

/** Le tracce di un file Ogg. Un `.ogv` ha un video Theora, che Android non legge: la sua traccia audio si tira fuori e si ascolta. */
object Ogg {
    class Track(val serial: Int, val codec: String)

    /** Le tracce scritte all'inizio del file, nell'ordine in cui compaiono. */
    fun tracks(file: File): List<Track> = tracks(file.content())

    fun tracks(file: Content): List<Track> {
        val out = ArrayList<Track>()
        pages(file) { f, header, start, _ ->
            // le prime pagine di ogni traccia stanno tutte in testa
            if (header[5].toInt() and 2 == 0) return@pages false
            f.seek(start + 27 + (header[26].toInt() and 0xff))
            val b = ByteArray(8)
            f.readFully(b)
            val mark = String(b, Charsets.ISO_8859_1)
            out += Track(serial(header), when {
                mark.startsWith("OpusHead") -> "Opus"
                mark.startsWith("\u0001vorbis") -> "Vorbis"
                mark.startsWith("\u007fFLAC") -> "FLAC"
                mark.startsWith("\u0080theora") -> "Theora"
                mark.startsWith("Speex") -> "Speex"
                mark.startsWith("fishead") -> "Skeleton"
                mark.startsWith("BBCD") -> "Dirac"
                else -> ""
            })
            out.size < 20
        }
        return out
    }

    /** Copia in [target] le sole pagine della traccia [serial]: un Ogg con quella e basta. */
    fun extract(file: File, serial: Int, target: File, check: () -> Unit) = target.outputStream().buffered(256 * 1024).use { out ->
        val buffer = ByteArray(27 + 255 + 255 * 255)
        pages(file.content()) { f, header, start, end ->
            check()
            if (serial(header) == serial) {
                f.seek(start)
                f.readFully(buffer, 0, (end - start).toInt())
                out.write(buffer, 0, (end - start).toInt())
            }
            true
        }
    }

    private fun serial(h: ByteArray) = (14..17).fold(0) { a, i -> a or ((h[i].toInt() and 0xff) shl (8 * (i - 14))) }

    // [each] riceve la testata e dove comincia e finisce la pagina; falso per fermarsi
    private fun pages(file: Content, each: (ContentInput, ByteArray, Long, Long) -> Boolean) = file.input().use { f ->
        val length = f.length()
        val header = ByteArray(27)
        var at = 0L
        while (at + 27 <= length) {
            f.seek(at)
            f.readFully(header)
            if (String(header, 0, 4, Charsets.ISO_8859_1) != "OggS") break
            val segments = ByteArray(header[26].toInt() and 0xff)
            if (at + 27 + segments.size > length) break
            f.readFully(segments)
            val end = at + 27 + segments.size + segments.sumOf { it.toInt() and 0xff }
            if (end > length || !each(f, header, at, end)) break
            at = end
        }
    }
}
