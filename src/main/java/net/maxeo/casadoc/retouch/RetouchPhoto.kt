package net.maxeo.casadoc.retouch

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.photo.PhotoRegion
import net.maxeo.casadoc.photo.Photos
import net.maxeo.casadoc.photo.decode.RawPreview
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.IntBuffer
import kotlin.math.ceil
import kotlin.math.floor

/** I punti di una foto già cambiata, al posto di quelli del suo file. */
fun interface PhotoPoints {
    fun read(area: Rect): Bitmap
}

/**
 * Una foto aperta per ritoccarla: [width] × [height] sono i punti veri, già raddrizzati, [preview] la stessa più piccola, nei colori in cui si
 * scriverà la copia ([space]).
 */
class RetouchPhoto private constructor(
    val file: File, val width: Int, val height: Int, val preview: Bitmap, val space: ColorSpace, val data: PhotoData,
    /** Dentro ha anche un video, che nella copia non ci sarà. */
    val moving: Boolean,
    // l'immagine intera, se il suo formato si sa leggere solo così
    private val whole: Bitmap?, private val regional: Boolean,
) {
    private val alpha = preview.hasAlpha()

    /** La copia è un JPEG solo se non ci si perde niente che la foto non avesse già perso. */
    val jpeg = data.lossy && !alpha
    val extension get() = if (jpeg) "jpg" else "png"
    val mime get() = if (jpeg) "image/jpeg" else "image/png"

    fun lossless(r: Retouch, keepPlace: Boolean) = data.jpeg && (keepPlace || !moving) && Geometry(width, height, r).onlyTurned

    /** Quanto può pesare al massimo la copia. */
    fun weight(r: Retouch) = Geometry(width, height, r).let { g -> if (g.onlyTurned && data.jpeg) file.length() + 70_000 else g.outWidth.toLong() * g.outHeight * (if (jpeg) 1 else 3) + 200_000 }

    /** Scrive la copia in [target], a piena risoluzione e una striscia per volta. */
    fun write(context: Context, r: Retouch, target: File, keepPlace: Boolean, progress: Progress, points: PhotoPoints? = null) {
        val g = Geometry(width, height, r)
        if (lossless(r, keepPlace)) return JpegFile.turned(file, target, r.quarters, keepPlace)
        val exif = data.exif?.let { ExifBlock.of(it.bytes) }?.apply {
            orient(1)
            resize(g.outWidth, g.outHeight)
            dropThumbnail()
            if (!keepPlace) dropPlace()
        }
        try {
            source(context, space, points).use { source ->
                target.outputStream().buffered(1 shl 16).use { out ->
                    val writer = if (jpeg) JpegWriter(out, g.outWidth, g.outHeight, exif, profile(space)) else PngWriter(out, g.outWidth, g.outHeight, alpha, exif, profile(space))
                    strips(g, source, LookTable(r.look), writer, progress)
                }
            }
        } catch (e: OutOfMemoryError) {
            throw FileProblem(TOO_LARGE)
        }
    }

    private fun strips(g: Geometry, source: Source, look: LookTable, writer: StripWriter, progress: Progress, space: ColorSpace = this.space) {
        val w = g.outWidth
        val high = (STRIP / w / 8 * 8).coerceIn(8, 1024).coerceAtMost((g.outHeight + 7) / 8 * 8)
        val pixels = IntArray(w * high)
        val strip = Bitmap.createBitmap(w, high, Bitmap.Config.ARGB_8888, true, space)
        val canvas = Canvas(strip)
        // dritta non si ricalcola nessun punto: si spostano e basta
        val paint = Paint().apply { isFilterBitmap = !g.straight }
        val back = g.output.inverse()
        for (y in 0 until g.outHeight step high) {
            progress.step(y.toLong(), g.outHeight.toLong(), file.name)
            val count = minOf(high, g.outHeight - y)
            strip.eraseColor(0)
            fun part(left: Int, right: Int) {
                val b = back.around(Box(left.toDouble(), y.toDouble(), right.toDouble(), (y + count).toDouble()))
                val area = Rect(floor(b.left + 1e-6).toInt() - 1, floor(b.top + 1e-6).toInt() - 1, ceil(b.right - 1e-6).toInt() + 1, ceil(b.bottom - 1e-6).toInt() + 1)
                if (!area.intersect(0, 0, width, height)) return
                if (area.width().toLong() * area.height() > PIECE && right - left > 64) {
                    val middle = (left + right) / 2
                    part(left, middle)
                    part(middle, right)
                    return
                }
                progress.step(y.toLong(), g.outHeight.toLong(), file.name)
                val from = source.whole
                val piece = from ?: source.read(area)
                val m = (if (from != null) g.output else Affine.move(area.left.toDouble(), area.top.toDouble()).then(g.output)).then(Affine.move(0.0, -y.toDouble()))
                canvas.save()
                canvas.clipRect(left, 0, right, count)
                canvas.drawBitmap(piece, m.matrix(), paint)
                canvas.restore()
                if (from == null) piece.recycle()
            }
            part(0, w)
            strip.copyPixelsToBuffer(IntBuffer.wrap(pixels))
            if (alpha) divide(pixels, w * count)
            look.apply(pixels, end = w * count)
            writer.rows(pixels, count)
        }
        strip.recycle()
        writer.finish()
        progress.step(g.outHeight.toLong(), g.outHeight.toLong(), file.name)
    }

    /** Da dove si leggono i punti: tutta la foto se in memoria ci sta comoda, se no una zona per volta. */
    /** I colori che non sono sRGB, ma più vivi. */
    val wide get() = !space.isSrgb

    /** Tutta la foto dritta e senza modifiche, coi colori di [to]. */
    fun pixels(context: Context, to: ColorSpace, writer: StripWriter, progress: Progress, points: PhotoPoints? = null) = try {
        source(context, to, points).use { strips(Geometry(width, height, Retouch()), it, LookTable(Look()), writer, progress, to) }
    } catch (e: OutOfMemoryError) {
        throw FileProblem(TOO_LARGE)
    }

    private class Source(val whole: Bitmap?, private val region: PhotoRegion?, private val space: ColorSpace, private val own: Boolean, private val points: PhotoPoints? = null) : Closeable {
        fun read(area: Rect): Bitmap = points?.read(area) ?: region!!.read(area, 1, space) ?: throw FileProblem(UNREADABLE)
        override fun close() {
            region?.close()
            if (own) whole?.recycle()
        }
    }

    private fun source(context: Context, space: ColorSpace, points: PhotoPoints?): Source {
        if (points != null) return Source(null, null, space, own = false, points)
        if (whole != null) return if (whole.colorSpace == space) Source(whole, null, space, own = false) else Source(drawn(whole, width, height, space), null, space, own = true)
        val room = fits(context, width, height)
        if (!regional && !room) throw FileProblem(TOO_LARGE)
        if (room) try {
            val b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { d, _, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                d.setTargetColorSpace(space)
            }
            if (b.width == width && b.height == height && b.config == Bitmap.Config.ARGB_8888) return Source(b, null, space, own = true)
            b.recycle()
        } catch (e: OutOfMemoryError) {
            if (!regional) throw e
        }
        return Source(null, region(file, width, height) ?: throw FileProblem(TOO_LARGE), space, own = true)
    }

    companion object {
        private const val PREVIEW = 1600
        private const val STRIP = 4_000_000
        private const val PIECE = 6_000_000L
        val TOO_LARGE = UiText(R.string.retouch_no_memory)
        internal val UNREADABLE = UiText(R.string.photo_damaged)

        /** Apre [file], o dice perché non si può ritoccare. */
        fun open(context: Context, file: File): RetouchPhoto {
            if (file.extension.lowercase() in RawPreview.EXTENSIONS) throw FileProblem(UiText(R.string.retouch_raw))
            Photos.open(file).use { photo ->
                if (photo.drawable != null) throw FileProblem(UiText(R.string.retouch_animated))
                if (photo.pages > 1) throw FileProblem(UiText(R.string.retouch_many_pages))
                var data = JpegFile.read(file)
                val own = photo.bitmap.colorSpace ?: ColorSpace.get(ColorSpace.Named.SRGB)
                val space = kept(own)
                // i colori HDR a 10 bit nella copia diventano normali
                if (space !== own && !own.isSrgb || photo.bright) data = PhotoData(data.exif, data.jpeg, data.lossy, bright = true)
                if (data.exif == null) hiddenExif(file)?.let { data = PhotoData(it, data.jpeg, data.lossy, data.bright) }
                val regional = PhotoRegion.reads(file.content()) && region(file, photo.width, photo.height)?.also { it.close() } != null
                val full = photo.bitmap.width == photo.width && photo.bitmap.height == photo.height
                val soft = if (photo.bitmap.config == Bitmap.Config.HARDWARE) photo.bitmap.copy(Bitmap.Config.ARGB_8888, false) else photo.bitmap
                if (!regional && !full && !(byAndroid(file) && fits(context, photo.width, photo.height))) throw FileProblem(TOO_LARGE)
                val scale = minOf(1f, PREVIEW.toFloat() / maxOf(photo.width, photo.height))
                val preview = drawn(soft, (photo.width * scale).toInt().coerceAtLeast(1), (photo.height * scale).toInt().coerceAtLeast(1), space)
                val whole = if (regional || !full) null else if (soft.config == Bitmap.Config.ARGB_8888 && soft.colorSpace == space) soft else drawn(soft, photo.width, photo.height, space)
                return RetouchPhoto(file, photo.width, photo.height, preview, space, data, photo.motion != null, whole, regional)
            }
        }

        internal fun drawn(b: Bitmap, width: Int, height: Int, space: ColorSpace): Bitmap {
            // a metà per volta: in un colpo solo i particolari fini farebbero le scalette
            var from = b
            while (from.width >= width * 2 && from.height >= height * 2) from = Bitmap.createScaledBitmap(from, from.width / 2, from.height / 2, true)
            return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888, b.hasAlpha(), space).also { Canvas(it).drawBitmap(from, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG)) }
        }

        private fun byAndroid(file: File) = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(file.path, it) }.outWidth > 0

        private fun region(file: File, width: Int, height: Int): PhotoRegion? {
            val orientation = runCatching { ExifInterface(file).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1)
            return PhotoRegion.open(file.content(), null, orientation, width, height)
        }

        /** Lo spazio colore della copia: quello della foto (Display P3, Adobe RGB…), tranne quelli HDR che a 8 bit non si possono tenere. */
        internal fun kept(own: ColorSpace): ColorSpace = when {
            own.isSrgb -> ColorSpace.get(ColorSpace.Named.SRGB)
            own is ColorSpace.Rgb && own.transferParameters.let { it != null && it.g > 1 } && (0..2).all { own.getMinValue(it) == 0f && own.getMaxValue(it) == 1f } -> own
            else -> ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
        }

        /** Il profilo da scrivere nella copia: lo prepara Android, dentro un JPEG di pochi punti. Senza, i colori sono sRGB. */
        fun profile(space: ColorSpace): ByteArray? {
            if (space.isSrgb) return null
            val out = ByteArrayOutputStream()
            Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888, false, space).compress(Bitmap.CompressFormat.JPEG, 90, out)
            return JpegFile.profile(out.toByteArray())
        }

        /** I dati EXIF di heic e avif: dove sono lo dice Android. */
        private fun hiddenExif(file: File): ExifBlock? = runCatching {
            if (file.inputStream().use { s -> ByteArray(8).also(s::read) }.copyOfRange(4, 8).toString(Charsets.ISO_8859_1) != "ftyp") return null
            val (at, size) = MediaMetadataRetriever().run {
                setDataSource(file.path)
                (extractMetadata(MediaMetadataRetriever.METADATA_KEY_EXIF_OFFSET)?.toLong() to extractMetadata(MediaMetadataRetriever.METADATA_KEY_EXIF_LENGTH)?.toInt()).also { release() }
            }
            if (at == null || size == null || size !in 14..(4 shl 20)) return null
            RandomAccessFile(file, "r").use { f ->
                f.seek(at)
                ExifBlock.of(ByteArray(size).also(f::readFully))
            }
        }.getOrNull()

        /** In memoria ci sta tutta, e ne resta altrettanta. */
        internal fun fits(context: Context, width: Int, height: Int): Boolean {
            val memory = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
            return !memory.lowMemory && width.toLong() * height * 4 < (memory.availMem - memory.threshold) / 2
        }

        /** Toglie dai colori la trasparenza con cui la bitmap li tiene moltiplicati. */
        fun divide(pixels: IntArray, count: Int = pixels.size) {
            for (i in 0 until count) {
                val p = pixels[i]
                val a = p ushr 24
                if (a == 0 || a == 255) continue
                val half = a / 2
                pixels[i] = minOf(255, ((p and 255) * 255 + half) / a) or (minOf(255, ((p shr 8 and 255) * 255 + half) / a) shl 8) or (minOf(255, ((p shr 16 and 255) * 255 + half) / a) shl 16) or (a shl 24)
            }
        }

        /** Il contrario di [divide]. */
        fun multiply(pixels: IntArray) {
            for (i in pixels.indices) {
                val p = pixels[i]
                val a = p ushr 24
                if (a == 255) continue
                pixels[i] = (((p and 255) * a + 127) / 255) or (((p shr 8 and 255) * a + 127) / 255 shl 8) or (((p shr 16 and 255) * a + 127) / 255 shl 16) or (a shl 24)
            }
        }
    }
}

fun Affine.matrix() = Matrix().also { it.setValues(floatArrayOf(a.toFloat(), b.toFloat(), c.toFloat(), d.toFloat(), e.toFloat(), f.toFloat(), 0f, 0f, 1f)) }

/** L'anteprima coi colori cambiati. */
class LookPreview(private val source: Bitmap) {
    private val pixels = IntArray(source.width * source.height).also {
        source.copyPixelsToBuffer(IntBuffer.wrap(it))
        if (source.hasAlpha()) RetouchPhoto.divide(it)
    }

    fun make(look: Look): Bitmap {
        if (look.neutral) return source
        val changed = IntArray(pixels.size)
        LookTable(look).apply(pixels, changed)
        if (source.hasAlpha()) RetouchPhoto.multiply(changed)
        return Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888, source.hasAlpha(), source.colorSpace!!).also { it.copyPixelsFromBuffer(IntBuffer.wrap(changed)) }
    }
}
