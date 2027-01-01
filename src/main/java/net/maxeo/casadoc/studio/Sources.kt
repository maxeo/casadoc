@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.util.LruCache
import androidx.media3.common.MimeTypes
import net.maxeo.casadoc.retouch.VideoSource
import net.maxeo.casadoc.video.Pose
import net.maxeo.casadoc.video.SourceInfo
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** Quello che si sa dei file del montaggio, letto una volta sola. */
class Sources(private val context: Context) {
    private val known = ConcurrentHashMap<String, Result<SourceInfo>>()

    /** Null se il file non c'è o non si legge. Bloccante. */
    fun info(file: File): SourceInfo? {
        if (!file.isFile) return null
        return known.getOrPut(key(file)) { runCatching { read(file) } }.getOrNull()
    }

    fun forget() = known.clear()

    /** Legge tutto quello che serve di [files], qualcuno insieme: uno per volta, con tanti file diversi, l'anteprima si farebbe aspettare. Bloccante. */
    fun prepare(files: Collection<File>) {
        val pool = Executors.newFixedThreadPool(READERS)
        try {
            files.map { f -> pool.submit { if (info(f) != null && !isPhoto(f)) length(f) } }.forEach { it.get() }
        } finally {
            pool.shutdown()
        }
    }

    /** La forma del file come si vede, larghezza su altezza; null se non si legge. */
    fun aspect(file: File): Float? = info(file)?.shown?.let { (w, h) -> if (h > 0) w.toFloat() / h else null }

    fun audio(file: File) = info(file)?.audio == true

    private fun read(file: File): SourceInfo {
        if (isPhoto(file)) {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, o)
            require(o.outWidth > 0)
            val turn = turn(file)
            return SourceInfo(o.outWidth, o.outHeight, turn, 8_000_000, false, false)
        }
        val formats = VideoSource.read(context, file) { x -> (0 until x.trackCount).map(x::getTrackFormat) }
        fun mime(f: MediaFormat) = f.getString(MediaFormat.KEY_MIME).orEmpty()
        val video = formats.firstOrNull { MimeTypes.isVideo(mime(it)) }
        val audio = formats.any { MimeTypes.isAudio(mime(it)) }
        if (video == null) {
            require(audio)
            return SourceInfo(0, 0, 0, 0, false, true)
        }
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(file.path)
            fun number(key: Int) = r.extractMetadata(key)?.toLongOrNull() ?: 0
            val length = number(MediaMetadataRetriever.METADATA_KEY_DURATION) * 1000
            // è lo stesso numero di [readLength]: il file non si riapre
            lengths[key(file)] = length
            // la misura dal formato della traccia; il lettore dei metadati a volte dà 0
            fun key(name: String) = if (video.containsKey(name)) video.getInteger(name) else 0
            val w = key(MediaFormat.KEY_WIDTH).takeIf { it > 0 } ?: number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt()
            val h = key(MediaFormat.KEY_HEIGHT).takeIf { it > 0 } ?: number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
            val rotation = if (video.containsKey(MediaFormat.KEY_ROTATION)) key(MediaFormat.KEY_ROTATION) else number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION).toInt()
            require(w > 0 && h > 0)
            val transfer = if (video.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) video.getInteger(MediaFormat.KEY_COLOR_TRANSFER) else 0
            val bits = if (length > 0) file.length() * 8_000_000 / length else 8_000_000
            return SourceInfo(w, h, rotation, (bits - if (audio) 128_000 else 0).coerceIn(300_000, 200_000_000), transfer == MediaFormat.COLOR_TRANSFER_HLG || transfer == MediaFormat.COLOR_TRANSFER_ST2084, audio, mime(video))
        } finally {
            r.release()
        }
    }

    private val lengths = ConcurrentHashMap<String, Long>()

    private fun key(file: File) = "${file.path}:${file.length()}:${file.lastModified()}"

    /** Quanto dura il file, in microsecondi; 0 se non si sa. Bloccante, la prima volta. */
    fun length(file: File): Long = lengths.getOrPut(key(file)) { readLength(file) }

    /** Quanto dura il file, se si è già letto. */
    fun known(file: File): Long? = lengths[key(file)]

    private val firsts = ConcurrentHashMap<Pair<String, Long>, Long>()

    /** L'istante del fotogramma di [file] che si vede ad [at]: il suo, o l'ultimo prima; [at] se non si sa. Bloccante. */
    fun frameAt(file: File, at: Long): Long = firsts.getOrPut(key(file) to at) { runCatching { readFrame(file, at) }.getOrNull() ?: at }

    private fun readFrame(file: File, at: Long): Long? = VideoSource.read(context, file) { x ->
        x.selectTrack((0 until x.trackCount).first { MimeTypes.isVideo(x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)) })
        x.seekTo(at, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        var best: Long? = null
        // nel file stanno nell'ordine in cui si decodificano: uno di prima può venire dopo
        while (x.sampleTime in 0..at + 1_000_000) {
            if (x.sampleTime <= at && x.sampleTime > (best ?: -1)) best = x.sampleTime
            if (!x.advance()) break
        }
        best
    }

    private fun readLength(file: File): Long = runCatching {
        MediaMetadataRetriever().run {
            try {
                setDataSource(file.path)
                (extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0) * 1000
            } finally {
                release()
            }
        }
    }.getOrDefault(0)

    companion object {
        /** Quanti file si leggono insieme. */
        private const val READERS = 4

        private val PHOTO = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "avif", "gif", "bmp")

        fun isPhoto(file: File) = file.extension.lowercase() in PHOTO

        /** La rotazione scritta nell'EXIF di una foto. */
        fun turn(file: File): Int = runCatching {
            when (android.media.ExifInterface(file.path).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) {
                6, 5 -> 90
                3, 4 -> 180
                8, 7 -> 270
                else -> 0
            }
        }.getOrDefault(0)

        /** Il fotogramma di [file] all'istante [at] (una foto: lei), messo dritto con [pose], dentro un riquadro [w]×[h] con le bande nere. Null se non si legge. */
        fun frame(file: File, at: Long, w: Int, h: Int, pose: Pose = Pose()): Bitmap? {
            // con un quarto di giro si legge coricato nel riquadro coricato
            val bw = if (pose.sideways) h else w
            val bh = if (pose.sideways) w else h
            val picture = runCatching {
                if (isPhoto(file)) {
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(file.path, o)
                    o.inSampleSize = generateSequence(1) { it * 2 }.first { o.outWidth / (it * 2) < bw && o.outHeight / (it * 2) < bh }
                    o.inJustDecodeBounds = false
                    val b = BitmapFactory.decodeFile(file.path, o)
                    val turn = turn(file)
                    if (turn == 0 || b == null) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(turn.toFloat()) }, true)
                } else MediaMetadataRetriever().run {
                    try {
                        setDataSource(file.path)
                        getScaledFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST, bw, bh)
                    } finally {
                        release()
                    }
                }
            }.getOrNull() ?: return null
            return letterbox(posed(picture, pose), w, h)
        }

        private val nears = LruCache<String, LongRange>(256)

        /**
         * Gli istanti dei due fotogrammi di [file] intorno ad [at]: quello prima, o proprio lì, e quello dopo. In fondo, e all'inizio, uno solo. Se non si sanno è
         * un errore: serve a chi deve coprire qualcosa, e non può tirare a indovinare. Bloccante.
         */
        fun near(file: File, at: Long): LongRange = "${file.path}:${file.length()}:${file.lastModified()}:$at".let { key -> nears.get(key) ?: readNear(file, at).also { nears.put(key, it) } }

        private fun readNear(file: File, at: Long): LongRange = frames(file, at, at).let { all ->
            val before = all.lastOrNull { it <= at }
            val after = all.firstOrNull { it > at }
            (before ?: checkNotNull(after) { "no frames" })..(after ?: checkNotNull(before))
        }

        /** Gli istanti dei fotogrammi di [file] da [from] a [to], in ordine, più quello prima e quello dopo. Bloccante. */
        fun frames(file: File, from: Long, to: Long): List<Long> = MediaExtractor().run {
            try {
                setDataSource(file.path)
                selectTrack((0 until trackCount).first { MimeTypes.isVideo(getTrackFormat(it).getString(MediaFormat.KEY_MIME)) })
                seekTo(from, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                val all = ArrayList<Long>()
                // nel file stanno nell'ordine in cui si decodificano: uno di prima può venire dopo
                while (sampleTime >= 0) {
                    all += sampleTime
                    if (sampleTime > to + LATE) break
                    if (!advance()) break
                }
                all.sort()
                all.subList(maxOf(0, all.indexOfLast { it <= from }), all.indexOfFirst { it > to }.let { if (it < 0) all.size else it + 1 }).toList()
            } finally {
                release()
            }
        }

        /** Quanto dopo può stare, nel file, un fotogramma che si vede prima. */
        private const val LATE = 1_000_000L

        /** [b] girata e specchiata come dice [pose]. */
        fun posed(b: Bitmap, pose: Pose): Bitmap = if (!pose.changes) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply {
            postRotate(pose.turn.toFloat())
            if (pose.mirror) postScale(-1f, 1f)
        }, true)

        fun letterbox(b: Bitmap, w: Int, h: Int): Bitmap {
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            c.drawColor(Color.BLACK)
            val scale = minOf(w.toFloat() / b.width, h.toFloat() / b.height)
            val m = Matrix().apply {
                postScale(scale, scale)
                postTranslate((w - b.width * scale) / 2, (h - b.height * scale) / 2)
            }
            c.drawBitmap(b, m, Paint(Paint.FILTER_BITMAP_FLAG))
            return out
        }
    }
}
