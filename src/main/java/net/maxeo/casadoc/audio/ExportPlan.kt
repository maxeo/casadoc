package net.maxeo.casadoc.audio

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

// Salvare la lettura come audio, per la parte che non ha bisogno di Android: che cosa si dice, i pezzi WAV della voce, i capitoli.

/** Che cosa si salva di un testo. */
enum class ExportRange { ALL, FROM_HERE, PAGE }

/** Le sezioni e i pezzi da dire, uno per paragrafo, partendo dal punto [place] della sezione [section] quando [range] non è tutto. */
class ExportPlan(private val range: ExportRange, private val section: Int, private val place: Place, sections: Int) {
    val sections: IntRange = when (range) {
        ExportRange.ALL -> 0 until sections
        ExportRange.FROM_HERE -> section until sections
        ExportRange.PAGE -> section..section
    }

    /** Quello che la voce dice della sezione [at], che ha questi [paragraphs]. */
    fun pieces(at: Int, paragraphs: List<Paragraph>): List<String> = paragraphs.mapIndexedNotNull { i, p ->
        val from = if (range == ExportRange.FROM_HERE && at == section && i == place.paragraph) place.offset.coerceIn(0, p.text.length) else 0
        when {
            p.silent -> null
            range == ExportRange.PAGE && p.page != paragraphs.getOrNull(place.paragraph)?.page -> null
            range == ExportRange.FROM_HERE && at == section && i < place.paragraph -> null
            else -> SpokenText.say(p.text, from).text.takeIf { it.any(Char::isLetterOrDigit) }
        }
    }
}

/** Dove sono i campioni di un WAV a 16 bit, il formato in cui la voce del telefono scrive. */
class Wave(val rate: Int, val channels: Int, val from: Long, val size: Long) {
    companion object {
        /** I campioni di [file] a 16 bit su un canale solo, e quanti al secondo. */
        fun mono(file: File): Pair<Int, ByteArray> {
            val wave = read(file)
            val all = ByteArray(wave.size.toInt())
            RandomAccessFile(file, "r").use {
                it.seek(wave.from)
                it.readFully(all)
            }
            if (wave.channels == 1) return wave.rate to all
            fun sample(at: Int) = (all[at].toInt() and 0xff or (all[at + 1].toInt() shl 8)).toShort().toInt()
            val out = ByteArray(all.size / 4 * 2)
            for (i in 0 until all.size / 4) {
                val x = (sample(i * 4) + sample(i * 4 + 2)) / 2
                out[i * 2] = x.toByte()
                out[i * 2 + 1] = (x shr 8).toByte()
            }
            return wave.rate to out
        }

        /** Legge l'intestazione di [file]; un formato diverso, o un file tagliato, è un errore. */
        fun read(file: File): Wave = RandomAccessFile(file, "r").use { f ->
            fun text() = String(ByteArray(4).also(f::readFully), Charsets.ISO_8859_1)
            fun u16() = f.readUnsignedByte() or (f.readUnsignedByte() shl 8)
            fun u32() = u16().toLong() or (u16().toLong() shl 16)
            if (text() != "RIFF") throw IOException("Non è un WAV")
            f.seek(8)
            if (text() != "WAVE") throw IOException("Non è un WAV")
            var rate = 0
            var channels = 0
            while (f.filePointer + 8 <= f.length()) {
                val type = text()
                val size = u32()
                val from = f.filePointer
                if (type == "fmt ") {
                    val format = u16()
                    channels = u16()
                    rate = u32().toInt()
                    f.skipBytes(6)
                    if (u16() != 16 || format != 1 && format != 0xfffe || channels !in 1..2 || rate !in 4000..192_000) throw IOException("Formato audio sconosciuto")
                } else if (type == "data") {
                    if (rate == 0) break
                    // qualche voce non torna a scrivere quanto è lungo
                    val there = f.length() - from
                    val length = if (size == 0L || size > there) there else size
                    return Wave(rate, channels, from, length - length % (2 * channels))
                }
                f.seek(from + size + size % 2)
            }
            throw IOException("WAV senza audio")
        }
    }
}

/** Scrive i capitoli in un m4a già finito, come fa Nero: una scatola in fondo all'indice del file. */
object ChapterWriter {
    private const val MAX = 255

    /** [chapters]: secondo di inizio e titolo. Se il file non ha l'indice in fondo resta com'è. */
    fun write(file: File, chapters: List<Pair<Double, String>>) {
        if (chapters.size < 2) return
        append(file, chapters(chapters).let { box -> java.nio.ByteBuffer.allocate(8 + box.size).putInt(8 + box.size).put("udta".toByteArray()).put(box).array() })
    }

    /**
     * Mette [box] in fondo all'indice di [file], se l'indice è in fondo al file. Android quello di un file corto lo scrive in testa: con [move] se ne fa una copia in
     * fondo, e quello di prima diventa spazio vuoto; i posti che dice sono contati dall'inizio del file, e restano giusti.
     */
    internal fun append(file: File, box: ByteArray, move: Boolean = false) {
        RandomAccessFile(file, "rw").use { f ->
            var at = 0L
            while (at + 8 <= f.length()) {
                f.seek(at)
                val size = f.readInt().toLong() and 0xffffffffL
                val type = String(ByteArray(4).also(f::readFully), Charsets.ISO_8859_1)
                val whole = if (size == 1L) f.readLong() else size
                if (whole < 8) return
                if (type == "moov" && size != 1L && move && at + size < f.length()) {
                    val old = ByteArray((size - 8).toInt()).also(f::readFully)
                    f.seek(f.length())
                    f.writeInt((size + box.size).toInt())
                    f.writeBytes("moov")
                    f.write(old)
                    f.write(box)
                    f.seek(at + 4)
                    f.writeBytes("free")
                    return
                }
                if (type == "moov" && size != 1L && at + size == f.length()) {
                    f.seek(f.length())
                    f.write(box)
                    f.seek(at)
                    f.writeInt((size + box.size).toInt())
                    return
                }
                at += whole
            }
        }
    }

    /** La scatola coi capitoli, al più [MAX], da mettere in una «udta». */
    internal fun chapters(all: List<Pair<Double, String>>): ByteArray {
        val chapters = all.take(MAX)
        val out = java.io.ByteArrayOutputStream()
        val data = java.io.DataOutputStream(out)
        for ((start, title) in chapters) {
            // al più 255 byte, senza tagliare una lettera a metà
            var short = title.take(200)
            while (short.toByteArray().size > 255) short = short.dropLast(1)
            val name = short.toByteArray()
            data.writeLong((start * 1e7).toLong())
            data.writeByte(name.size)
            data.write(name)
        }
        val entries = out.toByteArray()
        val size = 8 + 9 + entries.size
        out.reset()
        data.writeInt(size)
        data.writeBytes("chpl")
        data.writeInt(1 shl 24)
        data.writeInt(0)
        data.writeByte(chapters.size)
        data.write(entries)
        return out.toByteArray()
    }
}
