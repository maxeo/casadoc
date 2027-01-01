package net.maxeo.casadoc.soundedit

import android.media.MediaMetadataRetriever
import net.maxeo.casadoc.audio.ChapterWriter
import net.maxeo.casadoc.video.SaveFormat
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64

/** Il silenzio che un codificatore AAC mette prima del suono e dopo, in fotogrammi, intorno ai [frames] veri: i lettori lo tolgono, se il file lo dice. */
class SoundGap(private val before: Int, private val after: Int, private val frames: Long) {
    /** Come lo scrive iTunes, e come lo leggono tutti. */
    fun text() = " 00000000 %08X %08X %016X".format(java.util.Locale.ROOT, before, after, frames) + " 00000000".repeat(8)
}

/**
 * Titolo, autore, album, copertina e capitoli di un audio. Dal file di partenza si leggono con quello che sa leggere Android, e nel file nuovo si scrivono come
 * vuole il suo formato; un WAV non ha un posto dove li cerchino tutti, e resta senza.
 */
class SoundTags(val title: String? = null, val artist: String? = null, val album: String? = null, val cover: ByteArray? = null, val chapters: List<SoundChapter> = emptyList()) {
    val empty get() = title == null && artist == null && album == null && cover == null && chapters.isEmpty()

    private val mime get() = if (cover!!.size > 3 && cover[0] == 0x89.toByte()) "image/png" else "image/jpeg"

    /** Li mette nel file [file], appena scritto in [format], lungo [length] microsecondi; [gap] dice a un M4A dove comincia e dove finisce il suono. Bloccante. */
    fun put(file: File, format: SaveFormat, length: Long, gap: SoundGap? = null) {
        if (empty && gap == null) return
        when (format) {
            SaveFormat.M4A -> ChapterWriter.append(file, mp4(gap), move = true)
            SaveFormat.MP3 -> rewritten(file) { from, to ->
                to.write(id3(length))
                from.copyTo(to, 1 shl 16)
            }
            SaveFormat.FLAC -> rewritten(file, ::flac)
            SaveFormat.OPUS -> rewritten(file, ::opus)
            else -> {}
        }
    }

    private fun rewritten(file: File, work: (InputStream, OutputStream) -> Unit) {
        val temp = File(file.parentFile, "${file.name}.tags")
        try {
            file.inputStream().buffered(1 shl 16).use { from -> temp.outputStream().buffered(1 shl 16).use { work(from, it) } }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    // ---------------------------------------------------------------- M4A

    private fun mp4(gap: SoundGap?): ByteArray {
        fun box(type: String, inside: ByteArray) = bytes { writeInt(8 + inside.size); writeBytes(type); write(inside) }
        fun data(kind: Int, v: ByteArray) = box("data", bytes { writeInt(kind); writeInt(0); write(v) })
        fun words(type: String, v: String?) = if (v == null) ByteArray(0) else bytes { data(1, v.toByteArray()).let { writeInt(8 + it.size); write(type.toByteArray(Charsets.ISO_8859_1)); write(it) } }
        val list = words("\u00a9nam", title) + words("\u00a9ART", artist) + words("\u00a9alb", album) + (cover?.let { box("covr", data(if (mime == "image/png") 14 else 13, it)) } ?: ByteArray(0)) +
            (gap?.let { box("----", box("mean", ByteArray(4) + "com.apple.iTunes".toByteArray()) + box("name", ByteArray(4) + "iTunSMPB".toByteArray()) + data(1, it.text().toByteArray())) } ?: ByteArray(0))
        val handler = box("hdlr", bytes { writeInt(0); writeInt(0); writeBytes("mdirappl"); writeLong(0); writeByte(0) })
        val meta = if (list.isEmpty()) ByteArray(0) else box("meta", ByteArray(4) + handler + box("ilst", list))
        val marks = if (chapters.size < 2) ByteArray(0) else ChapterWriter.chapters(chapters.map { it.at / 1e6 to it.title })
        return if (meta.isEmpty() && marks.isEmpty()) ByteArray(0) else box("udta", meta + marks)
    }

    // ---------------------------------------------------------------- MP3

    /** Un ID3 2.3, coi capitoli. */
    private fun id3(length: Long): ByteArray {
        fun frame(id: String, v: ByteArray) = bytes { writeBytes(id); writeInt(v.size); writeShort(0); write(v) }
        fun words(id: String, v: String?) = if (v == null) ByteArray(0) else frame(id, byteArrayOf(1, 0xFF.toByte(), 0xFE.toByte()) + v.toByteArray(Charsets.UTF_16LE))
        val marks = chapters.take(255).takeIf { it.size > 1 }.orEmpty()
        val all = bytes {
            write(words("TIT2", title) + words("TPE1", artist) + words("TALB", album))
            if (cover != null) write(frame("APIC", byteArrayOf(0) + mime.toByteArray() + byteArrayOf(0, 3, 0) + cover))
            if (marks.isNotEmpty()) write(frame("CTOC", bytes {
                writeBytes("toc\u0000")
                writeByte(3)
                writeByte(marks.size)
                marks.indices.forEach { writeBytes("c$it\u0000") }
            }))
            marks.forEachIndexed { i, c ->
                write(frame("CHAP", bytes {
                    writeBytes("c$i\u0000")
                    writeInt((c.at / 1000).toInt())
                    writeInt(((marks.getOrNull(i + 1)?.at ?: length) / 1000).toInt())
                    writeLong(-1)
                    write(words("TIT2", c.title))
                }))
            }
        }
        val n = all.size
        return bytes {
            writeBytes("ID3")
            write(byteArrayOf(3, 0, 0, (n shr 21 and 127).toByte(), (n shr 14 and 127).toByte(), (n shr 7 and 127).toByte(), (n and 127).toByte()))
            write(all)
        }
    }

    // ---------------------------------------------------------------- FLAC e OPUS

    /** I commenti di Vorbis: gli usano tutti e due. */
    private fun comments(picture: Boolean): ByteArray {
        fun le(n: Int) = byteArrayOf(n.toByte(), (n shr 8).toByte(), (n shr 16).toByte(), (n shr 24).toByte())
        val all = listOfNotNull(title?.let { "TITLE=$it" }, artist?.let { "ARTIST=$it" }, album?.let { "ALBUM=$it" }, if (picture && cover != null) "METADATA_BLOCK_PICTURE=" + Base64.getEncoder().encodeToString(picture()) else null) +
            chapters.take(999).takeIf { it.size > 1 }.orEmpty().flatMapIndexed { i, c ->
                val s = c.at / 1000
                val name = "CHAPTER%03d".format(java.util.Locale.ROOT, i + 1)
                listOf("$name=%02d:%02d:%02d.%03d".format(java.util.Locale.ROOT, s / 3_600_000, s / 60_000 % 60, s / 1000 % 60, s % 1000), "${name}NAME=${c.title}")
            }
        return bytes {
            write(le(7) + "CasaDoc".toByteArray() + le(all.size))
            for (x in all) x.toByteArray().let { write(le(it.size) + it) }
        }
    }

    private fun picture(): ByteArray = bytes {
        writeInt(3)
        writeInt(mime.length)
        writeBytes(mime)
        // descrizione, misure e colori: non si dicono
        repeat(5) { writeInt(0) }
        writeInt(cover!!.size)
        write(cover)
    }

    private fun flac(from: InputStream, to: OutputStream) {
        // «fLaC», l'intestazione del blocco e le misure: la scrive [net.maxeo.casadoc.convert.media.SoundSink], sempre uguale
        val head = ByteArray(42).also { from.exactly(it) }
        fun block(kind: Int, v: ByteArray, last: Boolean) = bytes { writeInt((kind or if (last) 128 else 0) shl 24 or v.size); write(v) }
        val fits = cover != null && cover.size < (1 shl 24) - 1000
        head[4] = 0
        to.write(head)
        to.write(block(4, comments(false), !fits))
        if (fits) to.write(block(6, picture(), true))
        from.copyTo(to, 1 shl 16)
    }

    /** I commenti di un Ogg Opus stanno nel secondo pacchetto: si cambia quello, e le pagine dopo prendono il loro numero nuovo. */
    private fun opus(from: InputStream, to: OutputStream) {
        var number = 0
        fun put(page: ByteArray) {
            for (i in 0 until 4) page[18 + i] = (number shr 8 * i).toByte()
            for (i in 22 until 26) page[i] = 0
            val crc = oggCrc(page)
            for (i in 0 until 4) page[22 + i] = (crc shr 8 * i).toByte()
            to.write(page)
            number++
        }
        val first = page(from) ?: throw IOException("ogg")
        put(first)
        // il pacchetto vecchio finisce dove finisce la sua ultima pagina
        do {
            val p = page(from) ?: throw IOException("ogg")
            val sizes = p.copyOfRange(27, 27 + (p[26].toInt() and 255))
        } while (sizes.all { it == (-1).toByte() })
        val packet = "OpusTags".toByteArray() + comments(true)
        val lacing = ByteArray(packet.size / 255 + 1) { i -> if (i < packet.size / 255) -1 else (packet.size % 255).toByte() }
        var at = 0
        for (start in lacing.indices step 255) {
            val sizes = lacing.copyOfRange(start, minOf(start + 255, lacing.size))
            val size = sizes.sumOf { it.toInt() and 255 }
            val head = ByteArray(27)
            "OggS".toByteArray().copyInto(head)
            head[5] = if (start == 0) 0 else 1
            // una pagina dove non finisce nessun pacchetto non ha un tempo
            if (start + 255 < lacing.size) for (i in 6 until 14) head[i] = -1
            first.copyInto(head, 14, 14, 18)
            head[26] = sizes.size.toByte()
            put(head + sizes + packet.copyOfRange(at, at + size))
            at += size
        }
        while (true) put(page(from) ?: break)
    }

    private fun page(from: InputStream): ByteArray? {
        val head = ByteArray(27)
        val n = from.read(head)
        if (n <= 0) return null
        from.exactly(head, n)
        if (String(head, 0, 4, Charsets.ISO_8859_1) != "OggS") throw IOException("ogg")
        val sizes = ByteArray(head[26].toInt() and 255).also { from.exactly(it) }
        return head + sizes + ByteArray(sizes.sumOf { it.toInt() and 255 }).also { from.exactly(it) }
    }

    companion object {
        /** Quello che [file] dice di sé; senza i capitoli. Bloccante. */
        fun of(file: File): SoundTags {
            val r = MediaMetadataRetriever()
            return try {
                r.setDataSource(file.path)
                fun word(key: Int) = r.extractMetadata(key)?.trim()?.takeIf { it.isNotEmpty() }
                SoundTags(word(MediaMetadataRetriever.METADATA_KEY_TITLE), word(MediaMetadataRetriever.METADATA_KEY_ARTIST), word(MediaMetadataRetriever.METADATA_KEY_ALBUM), r.embeddedPicture)
            } catch (e: RuntimeException) {
                SoundTags()
            } finally {
                r.release()
            }
        }

        private fun bytes(write: DataOutputStream.() -> Unit) = ByteArrayOutputStream().also { DataOutputStream(it).write() }.toByteArray()

        private fun InputStream.exactly(b: ByteArray, from: Int = 0) {
            var n = from
            while (n < b.size) n += read(b, n, b.size - n).also { if (it < 0) throw IOException("fine") }
        }

        private val TABLE = IntArray(256) { i -> (0 until 8).fold(i shl 24) { c, _ -> if (c < 0) c shl 1 xor 0x04c11db7 else c shl 1 } }
        internal fun oggCrc(b: ByteArray) = b.fold(0) { c, x -> c shl 8 xor TABLE[c ushr 24 xor (x.toInt() and 255)] }
    }
}
