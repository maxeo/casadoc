package net.maxeo.casadoc.format

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Riversa l'Opus di un WebM in un Ogg, a flusso e senza ricodificare: gli stessi pacchetti, un'altra busta. Capisce quello
 * che scrivono i browser (segmento e cluster di misura ignota, blocchi senza «lacing»); il resto è [Unsupported].
 */
object WebmOpus {
    class Unsupported(message: String) : IOException(message)

    fun toOgg(input: InputStream, output: OutputStream, check: () -> Unit = {}) = Reader(input, check).copy(output)

    private const val EBML = 0x1a45dfa3L
    private const val SEGMENT = 0x18538067L
    private const val CLUSTER = 0x1f43b675L
    private const val INFO = 0x1549a966L
    private const val TIMESTAMP_SCALE = 0x2ad7b1L
    private const val TRACKS = 0x1654ae6bL
    private const val TRACK = 0xaeL
    private const val TRACK_NUMBER = 0xd7L
    private const val CODEC = 0x86L
    private const val CODEC_PRIVATE = 0x63a2L
    private const val CLUSTER_TIME = 0xe7L
    private const val SIMPLE_BLOCK = 0xa3L
    private const val BLOCK_GROUP = 0xa0L
    private const val BLOCK = 0xa1L
    private const val UNKNOWN = -1L
    private const val MAX_BLOCK = 1 shl 20

    private class Reader(private val input: InputStream, private val check: () -> Unit) {
        private var scale = 1_000_000L   // nanosecondi per unità di tempo
        private var clusterTime = 0L
        private var track = -1L
        private var ogg: OggWriter? = null

        // la traccia che si sta leggendo
        private var number = -1L
        private var opus = false
        private var private: ByteArray? = null

        fun copy(output: OutputStream) {
            while (true) {
                val id = id() ?: break
                val size = size()
                when (id) {
                    // i contenitori si attraversano senza contarne la misura (nei file a flusso non c'è)
                    SEGMENT, TRACKS, BLOCK_GROUP, INFO -> Unit
                    CLUSTER -> check()
                    TRACK -> {
                        endTrack(output)
                        number = -1
                        opus = false
                        private = null
                    }
                    TIMESTAMP_SCALE -> scale = number(size)
                    TRACK_NUMBER -> number = number(size)
                    CODEC -> opus = String(bytes(size), Charsets.ISO_8859_1).trimEnd('\u0000') == "A_OPUS"
                    CODEC_PRIVATE -> private = bytes(size)
                    CLUSTER_TIME -> {
                        endTrack(output)
                        clusterTime = number(size)
                    }
                    SIMPLE_BLOCK, BLOCK -> {
                        endTrack(output)
                        if (!block(size)) break
                    }
                    else -> if (id == EBML || size != UNKNOWN) skip(size) else throw Unsupported("elemento di misura ignota")
                }
            }
            (ogg ?: throw Unsupported("nessuna traccia Opus")).finish()
        }

        private fun endTrack(output: OutputStream) {
            val head = private
            if (ogg != null || !opus || number < 0 || head == null) return
            if (head.size < 19 || String(head, 0, 8, Charsets.ISO_8859_1) != "OpusHead") throw Unsupported("testata Opus non valida")
            track = number
            ogg = OggWriter(output, head)
        }

        // false se il file finisce a metà del blocco: quello che c'era prima vale
        private fun block(size: Long): Boolean {
            val b = try {
                bytes(size)
            } catch (e: EOFException) {
                return false
            }
            if (b.size < 4) throw Unsupported("blocco troppo corto")
            var at = 1
            var n = (b[0].toInt() and 0xff).toLong()
            var length = 1
            while (length < 9 && n and (0x80L shr (length - 1)) == 0L) length++
            if (length > 4 || b.size < length + 3) throw Unsupported("blocco non valido")
            n = n and (0xffL shr length)
            while (at < length) n = (n shl 8) or (b[at++].toLong() and 0xff)
            if (n != track) return true
            if (b[at + 2].toInt() and 0x06 != 0) throw Unsupported("blocchi raggruppati")
            val relative = ((b[at].toInt() shl 8) or (b[at + 1].toInt() and 0xff)).toLong()
            ogg!!.packet(b, at + 3, (clusterTime + relative) * scale)
            return true
        }

        private fun id(): Long? {
            val first = input.read()
            if (first < 0) return null
            var length = 1
            while (length < 5 && first and (0x80 shr (length - 1)) == 0) length++
            if (length > 4) throw Unsupported("non è un WebM")
            var v = first.toLong()
            repeat(length - 1) { v = (v shl 8) or (input.read().takeIf { it >= 0 } ?: return null).toLong() }
            return v
        }

        private fun size(): Long {
            val first = read()
            var length = 1
            while (length < 9 && first and (0x80 shr (length - 1)) == 0) length++
            if (length > 8) throw Unsupported("misura non valida")
            var v = (first and (0xff shr length)).toLong()
            repeat(length - 1) { v = (v shl 8) or read().toLong() }
            return if (v == (1L shl (7 * length)) - 1) UNKNOWN else v
        }

        private fun read() = input.read().also { if (it < 0) throw EOFException() }

        private fun bytes(size: Long): ByteArray {
            if (size < 0 || size > MAX_BLOCK) throw Unsupported("elemento troppo grande")
            val b = ByteArray(size.toInt())
            var at = 0
            while (at < b.size) {
                val n = input.read(b, at, b.size - at)
                if (n < 0) throw EOFException()
                at += n
            }
            return b
        }

        private fun number(size: Long): Long = bytes(size.also { if (it > 8) throw Unsupported("numero troppo grande") })
            .fold(0L) { v, b -> (v shl 8) or (b.toLong() and 0xff) }

        private fun skip(size: Long) {
            var left = size
            while (left > 0) {
                val n = input.skip(left)
                if (n > 0) left -= n else if (input.read() >= 0) left-- else return
            }
        }
    }

    /** Pagine Ogg da circa un secondo, col tempo preso dai pacchetti e riallineato al WebM se manca un pezzo. */
    private class OggWriter(private val out: OutputStream, head: ByteArray) {
        private val body = ByteArrayOutputStream(64 * 1024)
        private val lacing = ByteArray(255)
        private var segments = 0
        private var sequence = 0
        private var granule = 0L
        private var pageStart = 0L
        private var origin = -1L

        init {
            page(head, 2)
            page("OpusTags".toByteArray() + byteArrayOf(7, 0, 0, 0) + "Casadoc".toByteArray() + ByteArray(4), 0)
        }

        private fun page(packet: ByteArray, flags: Int) {
            add(packet, 0)
            flush(flags)
        }

        fun packet(b: ByteArray, from: Int, time: Long) {
            val size = b.size - from
            val samples = samples(b, from)
            if (origin < 0) origin = time
            val expected = (time - origin) * 48 / 1_000_000
            // un buco nella registrazione (o nella rete): il tempo resta quello del WebM
            val jump = expected - granule > GAP
            if (segments > 0 && (jump || segments + size / 255 + 1 > 255 || granule - pageStart >= PAGE)) flush(0)
            if (jump) granule = expected
            if (segments == 0) pageStart = granule
            add(b, from)
            granule += samples
        }

        fun finish() {
            flush(4)
            out.flush()
        }

        private fun add(b: ByteArray, from: Int) {
            val size = b.size - from
            if (size / 255 + 1 > 255 - segments) throw Unsupported("pacchetto troppo grande")
            repeat(size / 255) { lacing[segments++] = -1 }
            lacing[segments++] = (size % 255).toByte()
            body.write(b, from, size)
        }

        private fun flush(flags: Int) {
            val h = ByteArray(27 + segments)
            "OggS".toByteArray().copyInto(h)
            h[5] = flags.toByte()
            for (i in 0 until 8) h[6 + i] = (granule ushr (8 * i)).toByte()
            for (i in 0 until 4) h[14 + i] = SERIAL[i]
            for (i in 0 until 4) h[18 + i] = (sequence ushr (8 * i)).toByte()
            h[26] = segments.toByte()
            lacing.copyInto(h, 27, 0, segments)
            val data = body.toByteArray()
            val crc = crc(crc(0, h), data)
            for (i in 0 until 4) h[22 + i] = (crc ushr (8 * i)).toByte()
            out.write(h)
            out.write(data)
            sequence++
            segments = 0
            body.reset()
        }

        // quanti campioni a 48 kHz ci sono in un pacchetto (RFC 6716 §3.1)
        private fun samples(b: ByteArray, from: Int): Int {
            if (b.size <= from) return 0
            val toc = b[from].toInt() and 0xff
            val config = toc shr 3
            val frame = when {
                config < 12 -> intArrayOf(480, 960, 1920, 2880)[config and 3]
                config < 16 -> if (config and 1 == 0) 480 else 960
                else -> 120 shl (config and 3)
            }
            return frame * when (toc and 3) {
                0 -> 1
                3 -> if (b.size > from + 1) b[from + 1].toInt() and 0x3f else 0
                else -> 2
            }
        }
    }

    private const val PAGE = 48_000L
    private const val GAP = 9_600L   // 0,2 s
    private val SERIAL = "Casa".toByteArray()

    private val CRC = IntArray(256) { i -> (0 until 8).fold(i shl 24) { r, _ -> if (r < 0) (r shl 1) xor 0x04c11db7 else r shl 1 } }

    private fun crc(start: Int, b: ByteArray): Int {
        var r = start
        for (x in b) r = (r shl 8) xor CRC[(r ushr 24) xor (x.toInt() and 0xff)]
        return r
    }
}
