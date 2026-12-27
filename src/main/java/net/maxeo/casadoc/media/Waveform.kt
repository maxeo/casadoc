package net.maxeo.casadoc.media

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.setContent
import java.io.Closeable
import java.io.File
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

/** La forma del suono da disegnare sotto la posizione. Va decodificato tutto l'audio: si fa solo se è corto e il telefono è svelto. */
object Waveform {
    private const val LONGEST = 15 * 60 * 1_000_000L
    private const val PATIENCE = 6_000L

    /** [bars] altezze da 0 a 1, o null se ci vorrebbe troppo o Android non sa leggere il file. */
    suspend fun of(file: File, bars: Int): FloatArray? = of(file.content(), bars)

    suspend fun of(file: Content, bars: Int): FloatArray? = withContext(Dispatchers.IO) {
        val job = currentCoroutineContext()
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var source: Closeable? = null
        try {
            source = extractor.setContent(file)
            val index = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return@withContext null
            val format = extractor.getTrackFormat(index)
            val length = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0
            if (length !in 1..LONGEST) return@withContext null
            extractor.selectTrack(index)
            val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!).also { codec = it }
            c.configure(format, null, null, 0)
            c.start()
            val peaks = FloatArray(bars)
            val info = MediaCodec.BufferInfo()
            val limit = SystemClock.elapsedRealtime() + PATIENCE
            var fed = false
            var out = c.outputFormat
            while (true) {
                job.ensureActive()
                if (SystemClock.elapsedRealtime() > limit) return@withContext null
                if (!fed) {
                    val i = c.dequeueInputBuffer(2_000)
                    if (i >= 0) {
                        val n = extractor.readSampleData(c.getInputBuffer(i)!!, 0)
                        if (n < 0) {
                            c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            fed = true
                        } else {
                            c.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val o = c.dequeueOutputBuffer(info, 2_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) out = c.outputFormat
                if (o < 0) continue
                if (info.size > 0) collect(c.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder()), info, out, length, peaks)
                c.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            val top = peaks.max().takeIf { it > 0 } ?: return@withContext null
            // la radice tiene visibili anche le parti piano, come la voce
            FloatArray(bars) { sqrt(peaks[it] / top) }
        } catch (e: java.io.IOException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        } catch (e: IllegalStateException) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            null
        } finally {
            runCatching { codec?.release() }
            extractor.release()
            source?.close()
        }
    }

    private fun collect(b: java.nio.ByteBuffer, info: MediaCodec.BufferInfo, format: MediaFormat, length: Long, peaks: FloatArray) {
        b.position(info.offset).limit(info.offset + info.size)
        val pcm = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) format.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
        val per = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) * format.getInteger(MediaFormat.KEY_SAMPLE_RATE) / 1e6
        val floats = if (pcm == AudioFormat.ENCODING_PCM_FLOAT) b.asFloatBuffer() else null
        val shorts = if (pcm == AudioFormat.ENCODING_PCM_16BIT) b.asShortBuffer() else null
        val count = floats?.remaining() ?: shorts?.remaining() ?: return
        // un campione ogni sette basta per il disegno (dispari: tocca tutti i canali)
        for (i in 0 until count step 7) {
            val bar = ((info.presentationTimeUs + i / per) * peaks.size / length).toInt()
            if (bar !in peaks.indices) continue
            val x = abs(if (floats != null) floats[i] else shorts!![i] / 32768f)
            if (x > peaks[bar]) peaks[bar] = x
        }
    }
}
