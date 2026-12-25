package net.maxeo.casadoc.pdf.tools

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream

/** Chi legge e scrive i JPEG: Android, o Java nelle prove sul PC. */
interface ImageCodec {
    /** Rifà un JPEG con [width] × [height] punti; null se non lo sa leggere o non ci sta in memoria. */
    fun redo(jpeg: ByteArray, width: Int, height: Int, quality: Int): ByteArray?

    /** Un JPEG dai punti 0xRRGGBB. */
    fun encode(pixels: IntArray, width: Int, height: Int, quality: Int): ByteArray?
}

object AndroidImages : ImageCodec {
    /** Quanti punti si accettano in memoria: 4 byte l'uno. */
    private const val MAX_PIXELS = 24_000_000L

    override fun redo(jpeg: ByteArray, width: Int, height: Int, quality: Int): ByteArray? = try {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options)
        var sample = 1
        while (options.outWidth / (sample * 2) >= width && options.outHeight / (sample * 2) >= height) sample *= 2
        if (options.outWidth <= 0 || options.outWidth.toLong() * options.outHeight / sample / sample > MAX_PIXELS) null
        else BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = sample })?.let { read ->
            val small = if (read.width == width && read.height == height) read else Bitmap.createScaledBitmap(read, width, height, true).also { if (it !== read) read.recycle() }
            write(small, quality)
        }
    } catch (e: OutOfMemoryError) {
        null
    }

    override fun encode(pixels: IntArray, width: Int, height: Int, quality: Int): ByteArray? = try {
        for (i in pixels.indices) pixels[i] = pixels[i] or (0xff shl 24)
        write(Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888), quality)
    } catch (e: OutOfMemoryError) {
        null
    }

    private fun write(bitmap: Bitmap, quality: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val done = bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        bitmap.recycle()
        return if (done) out.toByteArray() else null
    }
}
