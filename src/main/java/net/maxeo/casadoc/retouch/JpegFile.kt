package net.maxeo.casadoc.retouch

import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile

/** Quello che sta intorno ai punti di una foto: dati EXIF, com'è compressa, e se ha dentro altro oltre all'immagine. */
class PhotoData(
    val exif: ExifBlock?, val jpeg: Boolean,
    /** Compressa perdendo qualcosa: la copia può esserlo anche lei. */
    val lossy: Boolean,
    /** Ha le luci in più dell'Ultra HDR, che riscrivendola si perdono. */
    val bright: Boolean,
)

/** I pezzi di un JPEG prima dell'immagine, e degli altri formati quanto basta per i loro dati. */
object JpegFile {
    private class Segment(val marker: Int, val at: Long, val size: Int, val head: ByteArray)

    private val EXIF = "Exif".toByteArray() + byteArrayOf(0, 0)
    private val XMP = "http://ns.adobe.com/xap/1.0/".toByteArray()
    private val BRIGHT = listOf("hdr-gain-map", "hdrgainmap", "urn:iso:std:iso:ts:21496").map(String::toByteArray)

    fun read(file: File): PhotoData = RandomAccessFile(file, "r").use { f ->
        val head = ByteArray(minOf(f.length(), 64).toInt()).also(f::readFully)
        fun has(at: Int, text: String) = head.size >= at + text.length && text.indices.all { head[at + it] == text[it].code.toByte() }
        // le parole che dicono dell'Ultra HDR stanno fra i dati, prima dell'immagine
        val start = ByteArray(minOf(f.length(), 256 * 1024L).toInt())
        f.seek(0)
        f.readFully(start)
        val bright = BRIGHT.any { start.contains(it) }
        when {
            head.size > 3 && head[0] == 0xff.toByte() && head[1] == 0xd8.toByte() -> {
                val s = segments(f).firstOrNull { it.isExif }
                PhotoData(s?.let { ExifBlock.of(body(f, it)) }, jpeg = true, lossy = true, bright)
            }
            has(1, "PNG") -> PhotoData(chunk(f, 8, "eXIf", little = false), false, lossy = false, false)
            has(0, "RIFF") && has(8, "WEBP") -> {
                var lossy = has(12, "VP8 ")
                val exif = chunk(f, 12, "EXIF", little = true) { if (it == "VP8 ") lossy = true }
                PhotoData(exif, false, lossy, false)
            }
            // heic e avif: dove sono i dati lo sa Android
            has(4, "ftyp") -> PhotoData(null, false, lossy = true, bright)
            else -> PhotoData(null, false, lossy = false, false)
        }
    }

    private fun ByteArray.contains(word: ByteArray): Boolean = (0..size - word.size).any { i -> this[i] == word[0] && word.indices.all { this[i + it] == word[it] } }

    private val Segment.isExif get() = marker == 0xe1 && head.size > 6 && head.copyOf(6).contentEquals(EXIF)
    private val Segment.isXmp get() = marker == 0xe1 && head.contains(XMP)

    private fun body(f: RandomAccessFile, s: Segment) = ByteArray(s.size - 4).also {
        f.seek(s.at + 4)
        f.readFully(it)
    }

    /** I pezzi fino all'inizio dell'immagine, escluso. */
    private fun segments(f: RandomAccessFile): List<Segment> = buildList {
        var at = 2L
        while (at + 4 <= f.length()) {
            f.seek(at)
            if (f.read() != 0xff) throw IOException("jpeg")
            var marker = f.read()
            while (marker == 0xff) {
                marker = f.read()
                at++
            }
            if (marker == 0xda || marker == 0xd9) break
            val size = f.readUnsignedShort() + 2
            if (size < 4 || at + size > f.length()) throw IOException("jpeg")
            add(Segment(marker, at, size, ByteArray(minOf(size - 4, 40)).also(f::readFully)))
            at += size
        }
    }

    private fun chunk(f: RandomAccessFile, from: Long, wanted: String, little: Boolean, seen: (String) -> Unit = {}): ExifBlock? {
        var at = from
        while (at + 8 <= f.length()) {
            f.seek(at)
            val b = ByteArray(8).also(f::readFully)
            val n = if (little) 0 else 4
            val name = String(b, n, 4, Charsets.ISO_8859_1)
            val size = (0..3).fold(0L) { v, i -> v or ((b[(if (little) 4 + i else 3 - i)].toLong() and 255) shl 8 * i) }
            seen(name)
            if (name == wanted) return if (size > MAX_EXIF || at + 8 + size > f.length()) null else ExifBlock.of(ByteArray(size.toInt()).also(f::readFully))
            at += 8 + if (little) size + size % 2 else size + 4
        }
        return null
    }

    /** Scrive in [target] la stessa foto girata di [quarters] quarti: cambia solo l'orientamento, l'immagine resta quella byte per byte. */
    fun turned(source: File, target: File, quarters: Int, keepPlace: Boolean) = RandomAccessFile(source, "r").use { f ->
        val all = segments(f)
        val old = all.firstOrNull { it.isExif }
        val exif = old?.let { ExifBlock.of(body(f, it)) } ?: ExifBlock.empty()
        exif.orient(ExifBlock.turned(exif.orientation, quarters))
        if (!keepPlace) exif.dropPlace()
        BufferedOutputStream(target.outputStream(), 1 shl 16).use { out ->
            fun copy(from: Long, size: Long) {
                f.seek(from)
                val buffer = ByteArray(1 shl 16)
                var left = size
                while (left > 0) {
                    val n = f.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                    if (n < 0) throw IOException("jpeg")
                    out.write(buffer, 0, n)
                    left -= n
                }
            }
            out.write(byteArrayOf(0xff.toByte(), 0xd8.toByte()))
            // i dati nuovi per primi, com'è d'uso; gli altri pezzi nel loro ordine
            if (old == null) writeExif(out, exif)
            for (s in all) when {
                s === old -> writeExif(out, exif)
                // la posizione può essere scritta anche qui
                !keepPlace && s.isXmp && body(f, s).contains("GPS".toByteArray()) -> Unit
                else -> copy(s.at, s.size.toLong())
            }
            val image = all.lastOrNull()?.let { it.at + it.size } ?: 2L
            copy(image, f.length() - image)
        }
    }

    /** Il pezzo coi dati EXIF; falso, e non scrive niente, se sono più di quanti ne tiene un JPEG. */
    fun writeExif(out: OutputStream, exif: ExifBlock): Boolean {
        val size = exif.bytes.size + 8
        if (size > 0xffff) return false
        out.write(byteArrayOf(0xff.toByte(), 0xe1.toByte(), (size shr 8).toByte(), size.toByte()))
        out.write(EXIF)
        out.write(exif.bytes)
        return true
    }

    /** Il profilo colore dentro un JPEG tenuto in memoria. */
    fun profile(jpeg: ByteArray): ByteArray? {
        val out = ByteArrayOutputStream()
        var at = 2
        while (at + 4 < jpeg.size && jpeg[at] == 0xff.toByte() && jpeg[at + 1] != 0xda.toByte()) {
            val size = (jpeg[at + 2].toInt() and 255 shl 8) or (jpeg[at + 3].toInt() and 255)
            if (jpeg[at + 1] == 0xe2.toByte() && String(jpeg, at + 4, 11, Charsets.ISO_8859_1) == "ICC_PROFILE") out.write(jpeg, at + 18, size - 16)
            at += 2 + size
        }
        return out.toByteArray().takeIf { it.isNotEmpty() }
    }

    private const val MAX_EXIF = 4L shl 20
}
