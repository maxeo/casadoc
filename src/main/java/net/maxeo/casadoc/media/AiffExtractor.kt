@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.media

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.ParserException
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.TrackOutput
import kotlin.math.pow

/** Legge gli AIFF non compressi (i WAV di Apple), che né Android né Media3 conoscono. */
class AiffExtractor : Extractor {
    private lateinit var output: ExtractorOutput
    private lateinit var track: TrackOutput
    private var shape: Shape? = null
    private var dataStart = -1L
    private var dataEnd = -1L
    private var pending = 0
    private var frames = 0L   // già consegnati

    /** Le misure scritte nel file. */
    class Shape(val channels: Int, val rate: Int, val bits: Int, val encoding: Int) {
        val frame = channels * ((bits + 7) / 8)
    }

    override fun sniff(input: ExtractorInput): Boolean {
        val b = ByteArray(12)
        return input.peekFully(b, 0, 12, true) && String(b, 0, 4, Charsets.ISO_8859_1) == "FORM" && String(b, 8, 4, Charsets.ISO_8859_1) in setOf("AIFF", "AIFC")
    }

    override fun init(output: ExtractorOutput) {
        this.output = output
        track = output.track(0, C.TRACK_TYPE_AUDIO)
        output.endTracks()
    }

    override fun seek(position: Long, timeUs: Long) {
        pending = 0
        val s = shape
        frames = if (s == null || dataStart < 0 || position < dataStart) 0 else (position - dataStart) / s.frame
    }

    override fun release() = Unit

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        if (dataStart < 0) readHeader(input)
        val s = shape!!
        if (input.position < dataStart) input.skipFully((dataStart - input.position).toInt())
        val left = dataEnd - input.position
        if (left > 0) {
            val n = track.sampleData(input, minOf(left, 32 * 1024L - pending).toInt(), true)
            if (n == C.RESULT_END_OF_INPUT) dataEnd = input.position else pending += n
        }
        val whole = pending / s.frame
        if (whole > 0) {
            val size = whole * s.frame
            pending -= size
            track.sampleMetadata(frames * C.MICROS_PER_SECOND / s.rate, C.BUFFER_FLAG_KEY_FRAME, size, pending, null)
            frames += whole
        }
        return if (input.position >= dataEnd) Extractor.RESULT_END_OF_INPUT else Extractor.RESULT_CONTINUE
    }

    private fun readHeader(input: ExtractorInput) {
        input.skipFully(12)
        val head = ParsableByteArray(8)
        while (true) {
            input.readFully(head.data, 0, 8)
            head.position = 0
            val type = head.readString(4)
            val size = head.readUnsignedInt()
            if (type == "SSND") {
                val s = shape ?: throw ParserException.createForMalformedContainer("AIFF senza misure", null)
                val skip = ParsableByteArray(8)
                input.readFully(skip.data, 0, 8)
                input.skipFully(skip.readUnsignedInt().coerceAtMost(1 shl 20).toInt())
                dataStart = input.position
                val length = input.length
                dataEnd = (dataStart + size - 8).let { if (length != C.LENGTH_UNSET.toLong()) minOf(it, length) else it }
                dataEnd -= (dataEnd - dataStart) % s.frame
                output.seekMap(Seek(s, dataStart, dataEnd))
                return
            }
            if (size > 1 shl 24) throw ParserException.createForMalformedContainer("AIFF rovinato", null)
            val body = ByteArray(size.toInt())
            input.readFully(body, 0, body.size)
            if (size % 2 == 1L) input.skipFully(1)
            if (type == "COMM") {
                val s = shapeOf(body) ?: throw ParserException.createForUnsupportedContainerFeature("AIFF compresso")
                shape = s
                track.format(Format.Builder().setContainerMimeType("audio/x-aiff").setSampleMimeType(MimeTypes.AUDIO_RAW).setPcmEncoding(s.encoding)
                    .setChannelCount(s.channels).setSampleRate(s.rate).setMaxInputSize(32 * 1024).build())
            }
        }
    }

    private class Seek(val s: Shape, val start: Long, val end: Long) : SeekMap {
        override fun isSeekable() = true
        override fun getDurationUs() = (end - start) / s.frame * C.MICROS_PER_SECOND / s.rate
        override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
            val frame = (timeUs * s.rate / C.MICROS_PER_SECOND).coerceIn(0, maxOf(0, (end - start) / s.frame - 1))
            return SeekMap.SeekPoints(SeekPoint(frame * C.MICROS_PER_SECOND / s.rate, start + frame * s.frame))
        }
    }

    companion object {
        /** Il pezzo COMM: canali, fotogrammi, bit e frequenza (un numero a 80 bit); null se il suono è compresso. */
        fun shapeOf(b: ByteArray): Shape? {
            if (b.size < 18) return null
            val p = java.nio.ByteBuffer.wrap(b)
            val channels = p.getShort(0).toInt()
            val bits = p.getShort(6).toInt()
            val rate = (p.getLong(10).toULong().toDouble() * 2.0.pow((p.getShort(8).toInt() and 0x7fff) - 16383 - 63)).toInt()
            val kind = if (b.size >= 22) String(b, 18, 4, Charsets.ISO_8859_1) else "NONE"
            val encoding = when (kind) {
                "NONE", "twos", "in16", "in24", "in32" -> when ((bits + 7) / 8) { 2 -> C.ENCODING_PCM_16BIT_BIG_ENDIAN; 3 -> C.ENCODING_PCM_24BIT_BIG_ENDIAN; 4 -> C.ENCODING_PCM_32BIT_BIG_ENDIAN; else -> 0 }
                "sowt" -> if (bits == 16) C.ENCODING_PCM_16BIT else 0
                else -> 0
            }
            return if (encoding == 0 || channels !in 1..8 || rate !in 1000..384_000) null else Shape(channels, rate, bits, encoding)
        }
    }
}
