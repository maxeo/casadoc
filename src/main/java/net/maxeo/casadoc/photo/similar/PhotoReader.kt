package net.maxeo.casadoc.photo.similar

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.media.ExifInterface
import android.media.ThumbnailUtils
import android.util.Size
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.photo.decode.Pixels
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import kotlin.math.abs

/** Le impronte delle foto lette da Android, sempre in piccolo: di una foto intera in memoria ci sono al più mille punti di lato. */
object PhotoReader {
    /** Dalla miniatura EXIF; null se non c'è o se non ha la forma della foto (alcune hanno le bande nere). */
    fun quick(file: File): PhotoPrint? = guarded {
        val exif = exif(file) ?: return null
        val bytes = exif.thumbnailBytes ?: return null
        val size = size(file) ?: return null
        val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options()) ?: return null
        if (maxOf(b.width, b.height) < 120 || !alike(b, size)) return null
        print(file, b, size, exif, turn = true)
    }

    /** Dalla foto, letta a una misura fissa. */
    fun full(file: File): PhotoPrint? = guarded {
        val size = size(file) ?: return null
        if (minOf(size.width, size.height) < MIN_SIDE) return null
        val exif = exif(file)
        if (FileTypes.extensionOf(file.name) in HEVC) {
            // decodificarle intere costa molto, e quasi tutte hanno dentro una miniatura abbastanza grande
            val small = try {
                ThumbnailUtils.createImageThumbnail(file, Size(TARGET * 2, TARGET * 2), null)
            } catch (e: IOException) {
                null
            }?.takeIf { maxOf(it.width, it.height) >= TARGET && alike(it, size) }
            val b = small ?: ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                d.setTargetSampleSize(sample(info.size.width, info.size.height, TARGET))
            }
            return print(file, b, Size(b.width, b.height).let { if ((it.width > it.height) == (size.width > size.height)) size else Size(size.height, size.width) }, exif, turn = false)
        }
        val lossless = FileTypes.extensionOf(file.name) in LOSSLESS
        // i jpeg si riducono facendo la media, gli altri saltando punti: se ne tengono di più
        val b = BitmapFactory.decodeFile(file.path, options().apply { inSampleSize = sample(size.width, size.height, if (lossless) TARGET * 2 else TARGET) }) ?: return null
        print(file, b, size, exif, turn = true)
    }

    // una foto che non si legge si salta, qualunque cosa ne pensi il decodificatore del telefono
    private inline fun guarded(block: () -> PhotoPrint?): PhotoPrint? = try {
        block()
    } catch (e: IOException) {
        null
    } catch (e: RuntimeException) {
        null
    } catch (e: OutOfMemoryError) {
        null
    }

    private fun print(file: File, bitmap: Bitmap, size: Size, exif: ExifInterface?, turn: Boolean): PhotoPrint {
        val b = if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false).also { bitmap.recycle() } else bitmap
        val argb = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        val pixels = Pixels(b.width, b.height, argb, size.width, size.height)
        b.recycle()
        val upright = if (turn) pixels.oriented(exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) ?: 1) else pixels
        return PhotoPrint.of(upright, exif?.let(::taken) ?: 0, FileTypes.extensionOf(file.name) in LOSSLESS)
    }

    private fun exif(file: File) = try {
        ExifInterface(file)
    } catch (e: IOException) {
        null
    }

    private fun options() = BitmapFactory.Options().apply {
        inPreferredConfig = Bitmap.Config.ARGB_8888
        inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
    }

    private fun size(file: File): Size? = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(file.path, it) }
        .takeIf { it.outWidth > 0 && it.outHeight > 0 }?.let { Size(it.outWidth, it.outHeight) }

    private fun alike(b: Bitmap, size: Size) = abs(b.width.toFloat() / b.height / (size.width.toFloat() / size.height) - 1) < 0.02f

    private fun sample(w: Int, h: Int, side: Int): Int {
        var s = 1
        while (maxOf(w, h) / (s * 2) >= side) s *= 2
        return s
    }

    /** Quando è stata scattata; 0 se non viene da una fotocamera: anche le schermate scrivono una data. */
    private fun taken(exif: ExifInterface): Long {
        if (CAMERA.none { exif.getAttribute(it) != null }) return 0
        return time(exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL), exif.getAttribute(ExifInterface.TAG_SUBSEC_TIME_ORIGINAL))
    }

    /** I millisecondi di una data EXIF, senza fuso: servono solo le distanze fra una foto e l'altra. */
    fun time(date: String?, fraction: String?): Long = try {
        if (date == null) 0 else LocalDateTime.parse(date.trim(), EXIF_DATE).toInstant(ZoneOffset.UTC).toEpochMilli() + (fraction?.trim()?.take(3)?.padEnd(3, '0')?.toIntOrNull() ?: 0)
    } catch (e: DateTimeParseException) {
        0
    }

    private const val TARGET = PhotoPrint.SHARP_SIDE

    /** Sotto sono icone e adesivi. */
    private const val MIN_SIDE = 200
    private val HEVC = setOf("heic", "heif", "hif", "avif")
    private val LOSSLESS = setOf("png", "bmp")
    private val CAMERA = listOf(ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER)
    private val EXIF_DATE = DateTimeFormatter.ofPattern("uuuu:MM:dd HH:mm:ss")
}
