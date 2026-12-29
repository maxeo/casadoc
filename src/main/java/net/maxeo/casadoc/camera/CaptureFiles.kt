package net.maxeo.casadoc.camera

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.media.ExifInterface
import android.os.Build
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.video.Grade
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

/** La foto pronta accanto allo scatto [file], che resta com'è finché non è tutto al suo posto; con [plain] quella senza filtro. */
internal fun developedFile(file: File, plain: Boolean = false) = File(file.parentFile, "${file.nameWithoutExtension}-${if (plain) "plain" else "ready"}.jpg")

/** Una foto da mettere al suo posto: [file] può essere lo scatto stesso, se non c'era niente da cambiare. [filtered]: ha il filtro. */
internal class Developed(val file: File, val filtered: Boolean)

/**
 * Prepara la foto di [shot] in [to]. Se il filtro non si riesce a mettere la foto esce lo stesso, senza; se non si riesce nemmeno a tagliarla, è lo
 * scatto intero. Senza filtro un errore resta un errore.
 */
internal fun develop(shot: File, to: File, format: PhotoFormat?, filter: CameraFilter?, free: Long, mirror: Boolean = false): Developed {
    val look = filter?.takeIf { it.visible }
    val shape = format?.takeIf { it != PhotoFormat.CLASSIC }
    fun made(with: CameraFilter?): Developed = try {
        finishPhoto(shot, format, with, free, mirror, to)
        Developed(to, with != null)
    } catch (e: Throwable) {
        to.delete()
        throw e
    }
    fun plain() = if (shape == null && !mirror) Developed(shot, false) else made(null)
    if (look == null) return plain()
    return try {
        made(look)
    } catch (e: Exception) {
        AppLog.warning("Camera2", LogEvent.FILE_IO, e)
        null
    } catch (e: OutOfMemoryError) {
        AppLog.warning("Camera2", LogEvent.FILE_IO, e)
        null
    } ?: runCatching(::plain).getOrElse { Developed(shot, false) }
}

/** Con [format] nullo la foto resta intera; [mirror] la gira come allo specchio. Se non sta nella memoria [free] esce più piccola. */
internal fun finishPhoto(file: File, format: PhotoFormat?, filter: CameraFilter?, free: Long, mirror: Boolean = false, to: File = captureAside(file)) {
    require(filter == null || filter.onPhotos)
    val picture = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.isMutableRequired = filter != null || mirror
        // i conti dei colori sono in sRGB, come nell'editor di foto: certi telefoni scattano in Display P3
        if (filter != null) decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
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
        // la mappa delle luci di una foto Ultra HDR è fatta per i colori di prima
        if (filter != null && Build.VERSION.SDK_INT >= 34) picture.gainmap = null
        filter?.let { color(picture, it) }
        if (mirror) mirror(picture)
        to.outputStream().use { check(picture.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
        val exif = ExifInterface(file)
        val date = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
        if (date != null) ExifInterface(to).apply {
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
private fun color(picture: Bitmap, filter: CameraFilter) {
    val width = picture.width
    if (filter.mood != null) {
        val table = ColorTable(Grade.cube(filter.grade), Grade.side(filter.grade))
        val pixels = IntArray(width * minOf(64, picture.height))
        for (y in 0 until picture.height step 64) {
            val rows = minOf(64, picture.height - y)
            picture.getPixels(pixels, 0, width, 0, y, width, rows)
            table.apply(pixels, width * rows)
            picture.setPixels(pixels, 0, width, 0, y, width, rows)
        }
        return
    }
    val strip = Bitmap.createBitmap(width, minOf(64, picture.height), Bitmap.Config.ARGB_8888)
    val pixels = IntArray(strip.width * strip.height)
    val canvas = Canvas(picture)
    val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(filter.matrix()) }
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
