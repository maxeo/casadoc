package net.maxeo.casadoc.convert

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.media.ExifInterface
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.heifwriter.AvifWriter
import net.maxeo.casadoc.R
import net.maxeo.casadoc.convert.data.Notes
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.pdf.PhotoPage
import net.maxeo.casadoc.pdf.PhotoPdf
import net.maxeo.casadoc.photo.Photos
import net.maxeo.casadoc.view.UnreadableException
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Foto in JPEG, PNG, WebP, AVIF e PDF: raddrizzate, coi colori sRGB che capiscono tutti, una alla volta in memoria. */
object PhotoConverter : Converter {
    private val SAME = mapOf("jpg" to Target.JPEG, "jpeg" to Target.JPEG, "jpe" to Target.JPEG, "jfif" to Target.JPEG, "png" to Target.PNG, "webp" to Target.WEBP, "avif" to Target.AVIF)

    override fun targets(context: Context, extension: String): List<Target> {
        if (FileTypes.of("a.$extension")?.kind != FileKind.PHOTO) return emptyList()
        // anche una foto già in JPEG si può volere più piccola o più leggera
        return listOfNotNull(Target.JPEG, Target.PNG.takeIf { SAME[extension] != it }, Target.WEBP, Target.AVIF.takeIf { avif }, Target.PDF)
    }

    /** Se questo telefono sa scrivere AVIF: serve un codificatore AV1, che c'è da Android 14 e non su tutti. */
    private val avif by lazy {
        Build.VERSION.SDK_INT >= 34 && MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { it.isEncoder && MediaFormat.MIMETYPE_VIDEO_AV1 in it.supportedTypes }
    }

    override fun convert(context: Context, source: File, target: Target, options: ConvertOptions, folder: File, progress: Progress): List<UiText> = reading {
        val notes = Notes()
        val points = points(context)
        val base = source.nameWithoutExtension
        progress.step(0, 0, source.name)
        val first = Photos.whole(source, 0, options.longest, points)
        if (first.moving) notes.add(UiText(R.string.convert_note_first_frame))
        if (first.note != null) notes.add(first.note)
        if (first.reduced) notes.add(UiText(R.string.convert_note_photo_reduced, first.bitmap.width, first.bitmap.height))
        if (target == Target.PDF) {
            first.bitmap.recycle()
            var page = 0
            PhotoPdf.write(List(first.pages) { PhotoPage(source) }, File(folder, "$base.pdf"), folder, { PhotoPdf.Sheet(jpeg(source, page++, if (options.longest > 0) options.longest else PhotoPdf.SIDE, options.quality, points)) }) {
                progress.step(it.toLong(), first.pages.toLong(), source.name)
            }
            return@reading notes.all
        }
        for (page in 0 until first.pages) {
            progress.step(page.toLong(), first.pages.toLong(), source.name)
            val bitmap = if (page == 0) first.bitmap else Photos.whole(source, page, options.longest, points).bitmap
            val file = File(folder, (if (first.pages == 1) base else "$base-${page + 1}") + "." + target.extension)
            try {
                write(bitmap, file, target, options.quality.coerceIn(1, 100), if (options.keepDetails) source else null, folder, notes) { progress.step(page.toLong(), first.pages.toLong(), source.name) }
            } finally {
                bitmap.recycle()
            }
        }
        notes.all
    }

    /** Quanti punti può avere una foto in memoria: ognuno occupa quattro byte, e la metà di quella libera resta al telefono. */
    internal fun points(context: Context): Long {
        val memory = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        return ((memory.availMem - memory.threshold) / 2 / 4).coerceIn(8_000_000, 220_000_000)
    }

    /** La pagina [page] di [file] pronta per un PDF, col lato più lungo di [side] punti al massimo. */
    internal fun jpeg(file: File, page: Int, side: Int, quality: Int, points: Long): PhotoPdf.Jpeg {
        val photo = opaque(Photos.whole(file, page, side, points).bitmap)
        val out = ByteArrayOutputStream()
        photo.compress(Bitmap.CompressFormat.JPEG, quality, out)
        return PhotoPdf.Jpeg(out.toByteArray(), photo.width, photo.height).also { photo.recycle() }
    }

    /** Col bianco del foglio al posto di quello che era trasparente. */
    private fun opaque(b: Bitmap): Bitmap {
        if (!b.hasAlpha()) return b
        val sheet = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
        Canvas(sheet).apply {
            drawColor(Color.WHITE)
            drawBitmap(b, 0f, 0f, null)
        }
        b.recycle()
        return sheet
    }

    private fun write(photo: Bitmap, file: File, target: Target, quality: Int, details: File?, folder: File, notes: Notes, step: () -> Unit) {
        val bitmap = if (target == Target.JPEG || target == Target.AVIF) opaque(photo) else photo
        if (target == Target.AVIF) {
            if (Build.VERSION.SDK_INT >= 34) try {
                avif(bitmap, file, quality, details?.let { exif(it, folder) })
            } catch (e: RuntimeException) {
                // la foto passa dalla scheda grafica, che ha un lato massimo suo
                throw if (maxOf(bitmap.width, bitmap.height) > SURE_AVIF) UnreadableException(tr(R.string.convert_avif_too_large), e) else IOException("avif", e)
            }
            return
        }
        @Suppress("DEPRECATION")
        val format = when (target) {
            Target.JPEG -> Bitmap.CompressFormat.JPEG
            Target.PNG -> Bitmap.CompressFormat.PNG
            else -> if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
        }
        if (target == Target.WEBP && maxOf(bitmap.width, bitmap.height) > MAX_WEBP) throw UnreadableException(tr(R.string.convert_webp_too_large, MAX_WEBP))
        if (!Stoppable(file, step).buffered(1 shl 18).use { bitmap.compress(format, quality, it) }) {
            step()
            throw IOException("compress")
        }
        if (details != null) try {
            val to = ExifInterface(file.path)
            if (copy(ExifInterface(details.path), to)) to.saveAttributes()
        } catch (_: IOException) {
            // PNG e WebP solo da Android 12; e di certi formati i dati non si leggono
            notes.add(UiText(R.string.convert_note_details_lost))
        } catch (_: UnsupportedOperationException) {
            notes.add(UiText(R.string.convert_note_details_lost))
        }
    }

    /** Una foto enorme ci mette mezzo minuto: annullando si smette di scrivere, e Android smette di comprimere. */
    private class Stoppable(file: File, private val step: () -> Unit) : FileOutputStream(file) {
        override fun write(b: ByteArray, off: Int, len: Int) {
            step()
            super.write(b, off, len)
        }
    }

    @RequiresApi(34)
    private fun avif(bitmap: Bitmap, file: File, quality: Int, exif: ByteArray?) {
        AvifWriter.Builder(file.path, bitmap.width, bitmap.height, AvifWriter.INPUT_MODE_BITMAP).setQuality(quality).build().use { w ->
            w.start()
            w.addBitmap(bitmap)
            if (exif != null) w.addExifData(0, exif, 0, exif.size)
            w.stop(60_000L + bitmap.width.toLong() * bitmap.height / 500)
        }
    }

    /** I dati di [source] come blocco a sé: li scrive Android in un JPEG da un punto, e da lì si prendono. */
    private fun exif(source: File, folder: File): ByteArray? {
        val temp = File(folder, "exif")
        try {
            temp.outputStream().use { Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 50, it) }
            val to = ExifInterface(temp.path)
            if (!copy(ExifInterface(source.path), to)) return null
            to.saveAttributes()
            val b = temp.readBytes()
            var at = 2
            while (at + 4 < b.size && b[at] == 0xff.toByte()) {
                val size = (b[at + 2].toInt() and 255 shl 8) + (b[at + 3].toInt() and 255)
                if (b[at + 1] == 0xe1.toByte()) return b.copyOfRange(at + 4, at + 2 + size)
                at += 2 + size
            }
            return null
        } catch (_: IOException) {
            return null
        } finally {
            temp.delete()
        }
    }

    /** Copia data, luogo e fotocamera; l'orientamento no, che ormai è già applicato. Falso se non c'è niente da copiare. */
    private fun copy(from: ExifInterface, to: ExifInterface): Boolean {
        val found = TAGS.mapNotNull { tag -> from.getAttribute(tag)?.let { tag to it } }
        found.forEach { (tag, value) -> to.setAttribute(tag, value) }
        to.setAttribute(ExifInterface.TAG_ORIENTATION, "1")
        return found.isNotEmpty()
    }

    /** Il lato più lungo che ammette il formato WebP. */
    private const val MAX_WEBP = 16_383

    /** Fin qui la scheda grafica di ogni telefono ci arriva. */
    private const val SURE_AVIF = 4096

    private val TAGS = listOf(
        ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED, "OffsetTime", "OffsetTimeOriginal", "OffsetTimeDigitized",
        ExifInterface.TAG_SUBSEC_TIME, ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF, ExifInterface.TAG_GPS_DATESTAMP, ExifInterface.TAG_GPS_TIMESTAMP,
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_TIME, "PhotographicSensitivity",
        ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE,
    )
}
