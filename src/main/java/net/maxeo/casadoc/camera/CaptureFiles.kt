package net.maxeo.casadoc.camera

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.media.ExifInterface
import net.maxeo.casadoc.video.EffectColors
import net.maxeo.casadoc.video.EffectKind
import java.io.File
import java.util.Locale
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.roundToInt

internal fun captureAside(file: File) = File(file.parentFile, "${file.name}.capture")

/** I filmati della seconda fotocamera accanto a quello della prima, uno per accensione. */
internal fun secondRecording(file: File, number: Int = 1) =
    File(file.parentFile, "${file.nameWithoutExtension}-second${if (number == 1) "" else "-$number"}.mp4")

/** Tutto quello che una ripresa può aver lasciato: i suoi filmati, finiti o a metà. */
internal fun recordingFiles(file: File): List<File> {
    val name = Regex("${Regex.escape(file.nameWithoutExtension)}(-second(-\\d+)?)?\\.mp4(\\.capture)?")
    return file.parentFile?.listFiles { found -> name.matches(found.name) }.orEmpty().toList()
}

/** Le foto di una raffica accanto a dove andrebbe quella sola. */
internal fun burstFile(file: File, number: Int) = File(file.parentFile, "${file.nameWithoutExtension}-burst-${"%03d".format(Locale.ROOT, number)}.jpg")

internal fun burstFiles(file: File): List<File> {
    val name = Regex("${Regex.escape(file.nameWithoutExtension)}-burst-\\d+\\.jpg")
    return file.parentFile?.listFiles { found -> name.matches(found.name) }.orEmpty().sortedBy { it.name }
}

internal fun Context.freeMemory(): Long =
    ActivityManager.MemoryInfo().also { getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.let { it.availMem - it.threshold }

internal fun publishCapture(file: File) {
    Files.move(captureAside(file).toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
}

/** Con [format] nullo la foto resta intera; [mirror] la gira come allo specchio. Se non sta nella memoria [free] esce più piccola. */
internal fun finishPhoto(file: File, format: PhotoFormat?, effect: EffectKind?, free: Long, mirror: Boolean = false) {
    val picture = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.isMutableRequired = effect != null || mirror
        val step = decodeStep(info.size.width.toLong() * info.size.height, free)
        val (w, h) = info.size.let { it.width / step to it.height / step }
        if (step > 1) decoder.setTargetSize(w, h)
        if (format == null) return@decodeBitmap
        val ratio = format.ratio(w >= h)
        val width = minOf(w, (h * ratio).roundToInt())
        val height = minOf(h, (w / ratio).roundToInt())
        val x = (w - width) / 2
        val y = (h - height) / 2
        decoder.setCrop(Rect(x, y, x + width, y + height))
    }
    try {
        effect?.let { color(picture, it) }
        if (mirror) mirror(picture)
        val aside = captureAside(file)
        aside.outputStream().use { check(picture.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
        val exif = ExifInterface(file)
        val date = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
        if (date != null) ExifInterface(aside).apply {
            setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, date)
            setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL))
            saveAttributes()
        }
    } finally {
        picture.recycle()
    }
}

private fun mirror(picture: Bitmap) {
    val width = picture.width
    val pixels = IntArray(width * minOf(64, picture.height))
    for (y in 0 until picture.height step 64) {
        val rows = minOf(64, picture.height - y)
        picture.getPixels(pixels, 0, width, 0, y, width, rows)
        for (row in 0 until rows) pixels.reverse(row * width, (row + 1) * width)
        picture.setPixels(pixels, 0, width, 0, y, width, rows)
    }
}

/** Applica i colori senza tenere in memoria due foto intere. */
private fun color(picture: Bitmap, effect: EffectKind) {
    val width = picture.width
    val strip = Bitmap.createBitmap(width, minOf(64, picture.height), Bitmap.Config.ARGB_8888)
    val pixels = IntArray(strip.width * strip.height)
    val canvas = Canvas(picture)
    val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(EffectColors.matrix(effect)) }
    try {
        for (y in 0 until picture.height step strip.height) {
            val rows = minOf(strip.height, picture.height - y)
            picture.getPixels(pixels, 0, width, 0, y, width, rows)
            strip.setPixels(pixels, 0, width, 0, 0, width, rows)
            canvas.drawBitmap(strip, Rect(0, 0, width, rows), Rect(0, y, width, y + rows), paint)
        }
    } finally {
        strip.recycle()
    }
}
