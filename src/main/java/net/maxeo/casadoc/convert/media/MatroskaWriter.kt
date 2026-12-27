package net.maxeo.casadoc.convert.media

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile

/**
 * Scrive un Matroska, o un [webm] che ne è una parte, coi campioni già compressi: uno alla volta e nell'ordine di decodifica, mescolando le tracce per
 * tempo. Un gruppo di blocchi comincia di solito da un fotogramma intero, e l'indice in fondo dice dove: così si salta subito in ogni punto. Senza
 * [finish] il file resta a metà.
 */
internal class MatroskaWriter(file: File, private val webm: Boolean, private val tracks: List<Track>) : Closeable {
    /** Una traccia: è un video se ha [width]. [setup] è quello che serve al decodificatore, [delay] i nanosecondi iniziali da non far sentire. */
    class Track(val codec: String, val setup: ByteArray?, val width: Int = 0, val height: Int = 0, val rate: Int = 0, val channels: Int = 0, val delay: Long = 0) {
        val video get() = width > 0
    }

    private class Cue(val time: Long, val track: Int, val cluster: Long)

    private val out = RandomAccessFile(file, "rw").apply { setLength(0) }
    private val pictures = tracks.any { it.video }
    private val cues = ArrayList<Cue>()

    /** Dove cominciano i dati del segmento: le posizioni negli indici si contano da qui. */
    private val origin: Long
    private val infoAt: Long
    private val tracksAt: Long

    private val cluster = ByteArrayOutputStream()
    private var base = -1L
    private var cued = false

    init {
        out.write(Element().nested(0x1A45DFA3) {
            number(0x4286, 1)
            number(0x42F7, 1)
            number(0x42F2, 4)
            number(0x42F3, 8)
            text(0x4282, if (webm) "webm" else "matroska")
            number(0x4287, 4)
            number(0x4285, 2)
        }.bytes)
        out.write(id(SEGMENT) + size(0, 8))
        origin = out.filePointer
        out.write(seeks(0, 0, 0))
        infoAt = out.filePointer
        out.write(info(0.0))
        tracksAt = out.filePointer
        out.write(Element().nested(TRACKS) { tracks.forEachIndexed { i, t -> nested(0xAE) { track(i + 1, t) } } }.bytes)
    }

    private fun Element.track(number: Int, t: Track) {
        number(0xD7, number.toLong())
        number(0x73C5, number.toLong())
        number(0x83, if (t.video) 1 else 2)
        number(0x9C, 0)
        text(0x22B59C, "und")
        text(0x86, t.codec)
        t.setup?.let { bytes(0x63A2, it) }
        if (t.delay > 0) {
            number(0x56AA, t.delay)
            // Opus vuole 80 millesimi di rincorsa quando si salta
            number(0x56BB, 80_000_000)
        }
        if (t.video) nested(0xE0) {
            number(0xB0, t.width.toLong())
            number(0xBA, t.height.toLong())
        } else nested(0xE1) {
            real(0xB5, t.rate.toDouble())
            number(0x9F, t.channels.toLong())
        }
    }

    /** Un campione della traccia [track], che si vede o si sente a [time] microsecondi; [key] se si decodifica da solo. */
    fun write(track: Int, data: ByteArray, count: Int, time: Long, key: Boolean) {
        val ms = Math.round(time / 1000.0)
        val picture = tracks[track].video
        if (base < 0 || ms - base > LONGEST || cluster.size() > HEAVIEST || picture && key && ms - base >= SHORTEST) {
            flush()
            base = maxOf(0, ms)
            cued = false
        }
        if (!cued && key && picture == pictures) {
            cues += Cue(maxOf(0, ms), track + 1, out.filePointer - origin)
            cued = true
        }
        val from = (ms - base).toInt()
        require(from >= Short.MIN_VALUE)
        cluster.write(id(0xA3))
        cluster.write(size(count + 4L))
        cluster.write(0x80 or track + 1)
        cluster.write(from shr 8)
        cluster.write(from)
        cluster.write(if (key) 0x80 else 0)
        cluster.write(data, 0, count)
    }

    private fun flush() {
        if (cluster.size() == 0) return
        val time = Element().apply { number(0xE7, base) }.bytes
        out.write(id(CLUSTER) + size(time.size + cluster.size().toLong()) + time)
        out.write(cluster.toByteArray())
        cluster.reset()
    }

    /** Scrive l'indice e la durata, in microsecondi, che all'inizio non si sapevano. */
    fun finish(length: Long) {
        flush()
        val cuesAt = out.filePointer
        out.write(Element().nested(CUES) {
            for (c in cues) nested(0xBB) {
                number(0xB3, c.time)
                nested(0xB7) {
                    number(0xF7, c.track.toLong())
                    number(0xF1, c.cluster)
                }
            }
        }.bytes)
        val end = out.filePointer
        out.seek(origin - 8)
        out.write(size(end - origin, 8))
        out.write(seeks(infoAt - origin, tracksAt - origin, cuesAt - origin))
        out.write(info(length / 1000.0))
    }

    override fun close() = out.close()

    // questi due pesano sempre uguale, e alla fine si riscrivono al loro posto
    private fun seeks(vararg at: Long) = Element().nested(0x114D9B74) {
        listOf(INFO, TRACKS, CUES).forEachIndexed { i, element ->
            nested(0x4DBB) {
                bytes(0x53AB, id(element))
                bytes(0x53AC, ByteArray(8) { (at[i] ushr 56 - it * 8).toByte() })
            }
        }
    }.bytes

    private fun info(ms: Double) = Element().nested(INFO) {
        number(0x2AD7B1, 1_000_000)
        real(0x4489, ms)
        text(0x4D80, "CasaDoc")
        text(0x5741, "CasaDoc")
    }.bytes

    /** Gli elementi EBML uno dopo l'altro: un codice, quanto è lungo, e i dati. */
    private class Element {
        private val out = ByteArrayOutputStream()
        val bytes: ByteArray get() = out.toByteArray()

        fun bytes(id: Int, data: ByteArray) {
            out.write(id(id))
            out.write(size(data.size.toLong()))
            out.write(data)
        }

        fun nested(id: Int, fill: Element.() -> Unit) = apply { bytes(id, Element().apply(fill).bytes) }
        fun text(id: Int, value: String) = bytes(id, value.toByteArray())
        fun number(id: Int, value: Long) = bytes(id, ((1..7).firstOrNull { value ushr it * 8 == 0L } ?: 8).let { n -> ByteArray(n) { (value ushr (n - 1 - it) * 8).toByte() } })
        fun real(id: Int, value: Double) = bytes(id, value.toRawBits().let { b -> ByteArray(8) { (b ushr 56 - it * 8).toByte() } })
    }

    private companion object {
        const val SEGMENT = 0x18538067
        const val INFO = 0x1549A966
        const val TRACKS = 0x1654AE6B
        const val CLUSTER = 0x1F43B675
        const val CUES = 0x1C53BB6B

        /** Un gruppo dura fra questi millisecondi, e non occupa molto più di [HEAVIEST] in memoria. */
        const val SHORTEST = 500
        const val LONGEST = 5_000
        const val HEAVIEST = 4 shl 20

        fun id(id: Int): ByteArray = (3 downTo 0).map { (id ushr it * 8).toByte() }.dropWhile { it == 0.toByte() }.toByteArray()

        /** La misura: i primi zeri dicono su quanti byte è scritta; tutti uno vorrebbe dire «non si sa». */
        fun size(n: Long, wide: Int = (1..8).first { n < (1L shl 7 * it) - 1 }) = ByteArray(wide) { (n ushr (wide - 1 - it) * 8).toInt().let { b -> if (it == 0) b or (0x80 shr wide - 1) else b }.toByte() }
    }
}
