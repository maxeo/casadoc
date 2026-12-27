package net.maxeo.casadoc.convert.media

import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import net.maxeo.casadoc.R
import net.maxeo.casadoc.convert.media.SoundReader.Companion.int
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import java.io.File
import java.util.concurrent.CancellationException

/**
 * I fotogrammi di un MP4 piccolo, uno dopo l'altro. MediaMetadataRetriever riparte ogni volta dal fotogramma intero più vicino: è lentissimo, e
 * con gli MKV dà sempre lo stesso.
 */
internal class FrameReader(private val file: File) {
    private var pixels = IntArray(0)
    private var turned = IntArray(0)

    /** Dà a [frame] [perSecond] fotogrammi al secondo fino a [limit] microsecondi, in 0xRRGGBB: l'array è sempre lo stesso. */
    fun read(perSecond: Int, limit: Long, step: (Long) -> Unit, frame: (IntArray, width: Int, height: Int) -> Unit) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(file.path)
            val track = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/") } ?: throw unsupported()
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val rotation = format.int(MediaFormat.KEY_ROTATION)
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            // di lato lo si gira qui
            format.setInteger(MediaFormat.KEY_ROTATION, 0)
            val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = c
            c.configure(format, null, null, 0)
            c.start()
            val info = MediaCodec.BufferInfo()
            var fed = false
            var made = 0L
            var width = 0
            var height = 0
            // il fotogramma che si vede fino all'arrivo del prossimo
            fun show(until: Long) {
                while (width > 0 && made * 1_000_000 / perSecond < until) {
                    frame(if (rotation == 0) pixels else turned, if (rotation % 180 == 0) width else height, if (rotation % 180 == 0) height else width)
                    made++
                }
            }
            while (true) {
                val queued = if (fed) null else c.dequeueInputBuffer(0).takeIf { it >= 0 }?.also { i ->
                    val n = extractor.readSampleData(c.getInputBuffer(i)!!, 0)
                    fed = n < 0
                    c.queueInputBuffer(i, 0, n.coerceAtLeast(0), extractor.sampleTime.coerceAtLeast(0), if (fed) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                    extractor.advance()
                }
                val i = c.dequeueOutputBuffer(info, if (queued != null) 0 else 5_000)
                if (i < 0) continue
                if (info.size > 0 && info.presentationTimeUs < limit) {
                    step(info.presentationTimeUs)
                    show(info.presentationTimeUs)
                    c.getOutputImage(i)?.use {
                        width = it.cropRect.width()
                        height = it.cropRect.height()
                        colors(it, c.getOutputFormat(i))
                        turn(width, height, rotation)
                    }
                }
                c.releaseOutputBuffer(i, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 || info.presentationTimeUs >= limit) break
            }
            show(limit)
            if (made == 0L) throw unsupported()
        } catch (e: CancellationException) {
            // è una IllegalStateException anche lei, ma il video si leggeva: si è annullato
            throw e
        } catch (e: IllegalStateException) {
            throw UnreadableException(tr(R.string.convert_video_unsupported), e)
        } finally {
            codec?.let { runCatching { it.stop() }; it.release() }
            extractor.release()
        }
    }

    private fun unsupported() = UnreadableException(tr(R.string.convert_video_unsupported))

    private fun colors(image: Image, format: MediaFormat) {
        val crop = image.cropRect
        val w = crop.width()
        val h = crop.height()
        if (pixels.size != w * h) pixels = IntArray(w * h)
        val full = format.int(MediaFormat.KEY_COLOR_RANGE) == MediaFormat.COLOR_RANGE_FULL
        val hd = format.int(MediaFormat.KEY_COLOR_STANDARD) == MediaFormat.COLOR_STANDARD_BT709
        // da YUV a RGB in millesimi, come vogliono BT.709 e BT.601
        val black = if (full) 0 else 16
        val scale = if (full) 1000 else 1164
        val chroma = if (full) 1000 else 1138
        val rv = (if (hd) 1575 else 1402) * chroma / 1000
        val gu = (if (hd) 187 else 344) * chroma / 1000
        val gv = (if (hd) 468 else 714) * chroma / 1000
        val bu = (if (hd) 1856 else 1772) * chroma / 1000
        val (y, u, v) = image.planes
        val rows = Array(3) { ByteArray(0) }
        fun row(p: Image.Plane, n: Int, r: Int): ByteArray {
            val b = p.buffer.duplicate()
            b.position(r * p.rowStride)
            val size = minOf(p.rowStride, b.remaining())
            if (rows[n].size < p.rowStride) rows[n] = ByteArray(p.rowStride)
            b.get(rows[n], 0, size)
            return rows[n]
        }
        for (r in 0 until h) {
            val ys = row(y, 0, r + crop.top)
            val us = row(u, 1, (r + crop.top) / 2)
            val vs = row(v, 2, (r + crop.top) / 2)
            for (x in 0 until w) {
                val at = x + crop.left
                val l = ((ys[at * y.pixelStride].toInt() and 255) - black) * scale
                val cb = (us[at / 2 * u.pixelStride].toInt() and 255) - 128
                val cr = (vs[at / 2 * v.pixelStride].toInt() and 255) - 128
                val red = ((l + rv * cr) / 1000).coerceIn(0, 255)
                val green = ((l - gu * cb - gv * cr) / 1000).coerceIn(0, 255)
                val blue = ((l + bu * cb) / 1000).coerceIn(0, 255)
                pixels[r * w + x] = red shl 16 or (green shl 8) or blue
            }
        }
    }

    private fun turn(w: Int, h: Int, rotation: Int) {
        if (rotation == 0) return
        if (turned.size != w * h) turned = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) turned[when (rotation) {
            90 -> x * h + h - 1 - y
            180 -> (h - 1 - y) * w + w - 1 - x
            else -> (w - 1 - x) * h + y
        }] = pixels[y * w + x]
    }
}
