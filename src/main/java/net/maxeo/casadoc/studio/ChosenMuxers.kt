@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.studio

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Metadata
import androidx.media3.common.MimeTypes
import androidx.media3.muxer.BufferInfo
import androidx.media3.muxer.Muxer
import androidx.media3.muxer.MuxerException
import androidx.media3.transformer.InAppMp4Muxer
import com.google.common.collect.ImmutableList
import net.maxeo.casadoc.convert.media.MatroskaWriter
import net.maxeo.casadoc.video.VideoCodec
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Scrive un MP4, o un WebM, e accetta solo i codec scelti: se il telefono non riesce a usarne uno, Transformer ne prenderebbe da sé un altro fra quelli che il
 * contenitore ammette, senza dirlo. Così invece l'esportazione si ferma.
 */
internal class ChosenMuxers(private val video: VideoCodec, private val webm: Boolean) : Muxer.Factory {
    private val real = InAppMp4Muxer.Factory()

    override fun create(path: String): Muxer = if (webm) WebmOutput(File(path)) else OnTime(real.create(path))

    override fun getSupportedSampleMimeTypes(trackType: Int): ImmutableList<String> = when (trackType) {
        C.TRACK_TYPE_VIDEO -> ImmutableList.of(video.mime)
        C.TRACK_TYPE_AUDIO -> ImmutableList.of(if (webm) MimeTypes.AUDIO_OPUS else MimeTypes.AUDIO_AAC)
        else -> ImmutableList.of()
    }

    override fun supportsWritingNegativeTimestampsInEditList() = !webm && real.supportsWritingNegativeTimestampsInEditList()
}

/** Quanto silenzio mette davvero all'inizio il codificatore AAC di Android, in campioni: Media3 ne dichiara 1600, ma misurando lampi e bip sono questi. */
internal const val AAC_SILENCE = 2048

/** Anticipa il suono del silenzio che Media3 non conta: gli altri codificatori non dichiarano niente, e restano come sono. */
private class OnTime(private val real: Muxer) : Muxer {
    private var sound = -1
    private var early = 0L

    override fun addTrack(format: Format) = real.addTrack(format).also {
        if (format.sampleMimeType == MimeTypes.AUDIO_AAC && format.encoderDelay > 0) {
            sound = it
            early = (AAC_SILENCE - format.encoderDelay) * 1_000_000L / format.sampleRate
        }
    }

    override fun writeSampleData(trackId: Int, byteBuffer: ByteBuffer, bufferInfo: BufferInfo) =
        real.writeSampleData(trackId, byteBuffer, if (trackId == sound) BufferInfo(bufferInfo.presentationTimeUs - early, bufferInfo.size, bufferInfo.flags) else bufferInfo)

    override fun addMetadataEntry(metadataEntry: Metadata.Entry) = real.addMetadataEntry(metadataEntry)

    override fun close() = real.close()
}

/** Un WebM con [MatroskaWriter]: le tracce si sanno tutte prima del primo campione. */
private class WebmOutput(private val file: File) : Muxer {
    private val formats = ArrayList<Format>()
    private var writer: MatroskaWriter? = null
    private var data = ByteArray(1 shl 16)
    private var last = 0L
    private var end = 0L

    override fun addTrack(format: Format) = formats.size.also { formats += format }

    override fun writeSampleData(trackId: Int, byteBuffer: ByteBuffer, bufferInfo: BufferInfo) = guarded {
        val to = writer ?: MatroskaWriter(file, true, formats.map(::track)).also { writer = it }
        val n = byteBuffer.remaining()
        if (n > data.size) data = ByteArray(n * 2)
        byteBuffer.get(data, 0, n)
        val time = bufferInfo.presentationTimeUs
        to.write(trackId, data, n, time, bufferInfo.flags and C.BUFFER_FLAG_KEY_FRAME != 0 || MimeTypes.isAudio(formats[trackId].sampleMimeType))
        // quanto dura l'ultimo fotogramma non lo dice nessuno: come quello prima
        if (MimeTypes.isVideo(formats[trackId].sampleMimeType)) {
            end = maxOf(end, time + (time - last).coerceIn(0, 1_000_000))
            last = time
        } else end = maxOf(end, time)
    }

    private fun track(f: Format): MatroskaWriter.Track = if (MimeTypes.isVideo(f.sampleMimeType)) MatroskaWriter.Track(if (f.sampleMimeType == VideoCodec.VP8.mime) "V_VP8" else "V_VP9", null, f.width, f.height)
    else opus(f).let { MatroskaWriter.Track("A_OPUS", it, rate = 48_000, channels = it[9].toInt(), delay = ((it[10].toInt() and 255) or (it[11].toInt() and 255 shl 8)) * 1_000_000_000L / 48_000) }

    /** La testata dell'Opus: certi telefoni la danno dentro un'altra; se non c'è se ne scrive una, con la rincorsa del codificatore di Android. */
    private fun opus(f: Format): ByteArray {
        val given = f.initializationData.firstOrNull() ?: ByteArray(0)
        val at = (0..given.size - 19).firstOrNull { String(given, it, 8, Charsets.ISO_8859_1) == "OpusHead" }
        if (at != null && given[at + 18].toInt() == 0) return given.copyOfRange(at, at + 19)
        return "OpusHead".toByteArray() + byteArrayOf(1, f.channelCount.toByte(), 0x38, 1, 0x80.toByte(), 0xBB.toByte(), 0, 0, 0, 0, 0)
    }

    // la rotazione non serve: i video in piedi si comprimono in piedi
    override fun addMetadataEntry(metadataEntry: Metadata.Entry) {}

    override fun close() = guarded {
        writer?.use { it.finish(end) }
        writer = null
    }

    private inline fun guarded(block: () -> Unit) = try {
        block()
    } catch (e: IOException) {
        throw MuxerException("webm", e)
    }
}
