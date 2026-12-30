package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.media.AudioFormat
import android.media.ExifInterface
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import net.maxeo.casadoc.photo.similar.PhotoPrint
import net.maxeo.casadoc.photo.similar.PhotoReader
import net.maxeo.casadoc.photo.similar.Sharpness
import net.maxeo.casadoc.video.VideoShape
import net.maxeo.casadoc.video.ready.Beats
import net.maxeo.casadoc.video.ready.ClipPick
import net.maxeo.casadoc.video.ready.Glance
import net.maxeo.casadoc.video.ready.Loudness
import net.maxeo.casadoc.video.ready.Material
import net.maxeo.casadoc.video.ready.Song
import java.io.File
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** Una foto o un video letti; [print] c'è per le foto abbastanza grandi da confrontare. */
class ReadyItem(val material: Material, val print: PhotoPrint?)

/** Legge dai file quello che serve a «Crea un video». Tutto bloccante; [stop] lancia se si è annullato. */
class ReadyReader(private val sources: Sources, private val stop: () -> Unit) {
    /** Null se il file non si apre. Le foto si leggono in piccolo. */
    fun read(file: File): ReadyItem? = try {
        if (!file.isFile) null else if (Sources.isPhoto(file)) photo(file) else video(file)
    } catch (e: java.util.concurrent.CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    } catch (e: OutOfMemoryError) {
        null
    }

    private fun photo(file: File): ReadyItem? {
        // un decodificatore che apre solo l'intestazione non basta: si prova a leggerla davvero
        val seen = Sources.frame(file, 0, 64, 64) ?: return null
        seen.recycle()
        val info = sources.info(file) ?: return null
        val (w, h) = info.shown
        if (w <= 0 || h <= 0) return null
        val print = PhotoReader.full(file)
        val taken = print?.taken?.takeIf { it != 0L } ?: exifTime(file) ?: file.lastModified()
        return ReadyItem(Material(file, true, w.toFloat() / h, taken), print)
    }

    private fun exifTime(file: File): Long? = runCatching {
        val exif = ExifInterface(file.path)
        PhotoReader.time(exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL), null).takeIf { it != 0L }
    }.getOrNull()

    private fun video(file: File): ReadyItem? {
        val info = sources.info(file)?.takeIf { it.width > 0 } ?: return null
        val length = sources.length(file)
        if (length <= 0) return null
        val (w, h) = info.shown
        val glances = ArrayList<Glance>()
        var taken = 0L
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(file.path)
            taken = date(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE))
            val from = ClipPick.usable(length)
            val count = ((from.last - from.first) / 1_000_000 + 1).toInt().coerceIn(2, GLANCES)
            val even = List(count) { i -> from.first + (from.last - from.first) * (2 * i + 1) / (2 * count) }
            // un fotogramma intero si legge subito; per uno in mezzo il telefono rifà tutti quelli prima, anche mezzo secondo l'uno
            val whole = whole(file, even).filter { it in from }
            val (times, option) = if (whole.size >= minOf(count, FEW)) whole to MediaMetadataRetriever.OPTION_CLOSEST_SYNC
            else even.filterIndexed { i, _ -> i % ((count + FEW - 1) / FEW) == 0 } to MediaMetadataRetriever.OPTION_CLOSEST
            for (at in times) {
                stop()
                val frame = r.getScaledFrameAtTime(at, option, SIDE, SIDE) ?: continue
                glances += glance(at, frame)
                frame.recycle()
            }
        } finally {
            r.release()
        }
        // un video di cui non si vede neanche un fotogramma non si può montare
        if (glances.isEmpty()) return null
        return ReadyItem(Material(file, false, w.toFloat() / h.coerceAtLeast(1), taken.takeIf { it > 0 } ?: file.lastModified(), length, glances), null)
    }

    /** Gli istanti dei fotogrammi interi di [file] più vicini a [times]; vuoto se non si sanno. */
    private fun whole(file: File, times: List<Long>): List<Long> {
        val e = MediaExtractor()
        return try {
            e.setDataSource(file.path)
            val track = (0 until e.trackCount).firstOrNull { e.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true } ?: return emptyList()
            e.selectTrack(track)
            times.map { at ->
                e.seekTo(at, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                e.sampleTime
            }.filter { it >= 0 }.distinct().sorted()
        } catch (_: Exception) {
            emptyList()
        } finally {
            e.release()
        }
    }

    private fun glance(at: Long, b: Bitmap): Glance {
        val argb = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        var sum = 0.0
        val luma = FloatArray(argb.size) { i ->
            val c = argb[i]
            (0.299f * (c shr 16 and 255) + 0.587f * (c shr 8 and 255) + 0.114f * (c and 255)).also { sum += it }
        }
        return Glance(at, Sharpness.of(luma, b.width, b.height), (sum / argb.size / 255).toFloat())
    }

    private fun date(text: String?): Long = runCatching {
        SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(text!!)!!.time
    }.getOrDefault(0)

    /** La musica [file]; null se non ha un audio che si può usare. */
    fun song(file: File): Song? {
        if (!file.isFile || sources.info(file)?.audio != true) return null
        val length = sources.length(file)
        if (length <= 0) return null
        val levels = try {
            levels(file)
        } catch (e: java.util.concurrent.CancellationException) {
            throw e
        } catch (e: Exception) {
            // si sente lo stesso, solo senza tagli sul ritmo
            null
        }
        return Song(file, length, levels?.let(Beats::find))
    }

    /** Il volume del primo tratto dell'audio: oltre quello non si taglia mai, anche se la musica dura un'ora. */
    private fun levels(file: File): FloatArray? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(file.path)
            val track = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return null
            val format = extractor.getTrackFormat(track)
            extractor.selectTrack(track)
            val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!).also { codec = it }
            c.configure(format, null, null, 0)
            c.start()
            val info = MediaCodec.BufferInfo()
            var out = c.outputFormat
            var loudness: Loudness? = null
            var fed = false
            var quiet = 0
            var samples = FloatArray(0)
            while (true) {
                stop()
                if (!fed) {
                    val i = c.dequeueInputBuffer(2_000)
                    if (i >= 0) {
                        val n = extractor.readSampleData(c.getInputBuffer(i)!!, 0)
                        if (n < 0 || extractor.sampleTime > LISTENED) {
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
                // un decodificatore che non dà più niente non si aspetta per sempre
                if (o < 0) {
                    if (++quiet > PATIENCE) break
                    continue
                }
                quiet = 0
                if (info.size > 0) {
                    val b = c.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                    b.position(info.offset).limit(info.offset + info.size)
                    val channels = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    val floating = out.containsKey(MediaFormat.KEY_PCM_ENCODING) && out.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    val floats = if (floating) b.asFloatBuffer() else null
                    val shorts = if (floating) null else b.asShortBuffer()
                    val count = floats?.remaining() ?: shorts!!.remaining()
                    if (samples.size < count) samples = FloatArray(count)
                    if (floats != null) floats.get(samples, 0, count) else for (i in 0 until count) samples[i] = shorts!![i] / 32768f
                    val into = loudness ?: Loudness(out.getInteger(MediaFormat.KEY_SAMPLE_RATE), channels).also { loudness = it }
                    into.add(samples, count)
                }
                c.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            return loudness?.finish()
        } finally {
            runCatching { codec?.release() }
            extractor.release()
        }
    }

    companion object {
        private const val GLANCES = 20
        /** Quanti fotogrammi bastano a scegliere un tratto. */
        private const val FEW = 6
        private const val SIDE = 320
        private const val LISTENED = 150_000_000L
        /** Quante attese a vuoto di fila, da 2 ms l'una. */
        private const val PATIENCE = 2_000
        /** Il lato lungo di una foto messa sul suo sfondo. */
        private const val LONG = 1920

        /** La foto [file] intera al centro di un'immagine di forma [shape], con dietro sé stessa sfocata, scritta in [target] come JPEG. */
        fun backdrop(file: File, shape: VideoShape, target: File) {
            val short = 1080
            val (w, h) = if (shape.w >= shape.h) minOf(LONG, short * shape.w / shape.h) to short else short to minOf(LONG, short * shape.h / shape.w)
            // letta dritta e non molto più grande di come si vedrà
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxOf(w, h)) sample *= 2
            val read = checkNotNull(BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }))
            val turn = Sources.turn(file)
            val photo = if (turn == 0) read else Bitmap.createBitmap(read, 0, 0, read.width, read.height, Matrix().apply { postRotate(turn.toFloat()) }, true).also { read.recycle() }
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            canvas.drawColor(Color.BLACK)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            fun place(scale: Float, on: Canvas, width: Int, height: Int) {
                val dw = photo.width * scale
                val dh = photo.height * scale
                on.drawBitmap(photo, null, RectF((width - dw) / 2, (height - dh) / 2, (width + dw) / 2, (height + dh) / 2), paint)
            }
            val small = Bitmap.createBitmap(maxOf(2, w / 16), maxOf(2, h / 16), Bitmap.Config.ARGB_8888)
            place(maxOf(small.width.toFloat() / photo.width, small.height.toFloat() / photo.height), Canvas(small), small.width, small.height)
            blur(small)
            canvas.drawBitmap(small, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), paint)
            small.recycle()
            canvas.drawColor(0x50000000)
            place(minOf(w.toFloat() / photo.width, h.toFloat() / photo.height), canvas, w, h)
            photo.recycle()
            target.outputStream().use { check(out.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
            out.recycle()
        }

        /** Tre passate di media fra vicini: quasi come una sfocatura vera. */
        private fun blur(b: Bitmap) {
            val w = b.width
            val h = b.height
            var from = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
            var to = IntArray(w * h)
            val radius = maxOf(1, maxOf(w, h) / 40)
            repeat(3) {
                for (across in listOf(true, false)) {
                    for (y in 0 until h) for (x in 0 until w) {
                        var r = 0
                        var g = 0
                        var bl = 0
                        for (d in -radius..radius) {
                            val c = if (across) from[y * w + (x + d).coerceIn(0, w - 1)] else from[(y + d).coerceIn(0, h - 1) * w + x]
                            r += c shr 16 and 255
                            g += c shr 8 and 255
                            bl += c and 255
                        }
                        val n = 2 * radius + 1
                        to[y * w + x] = Color.rgb(r / n, g / n, bl / n)
                    }
                    from = to.also { to = from }
                }
            }
            b.setPixels(from, 0, w, 0, 0, w, h)
        }
    }
}
