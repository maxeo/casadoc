package net.maxeo.casadoc.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.photo.Photos
import net.maxeo.casadoc.photo.decode.PhotoException
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

/** Dove sta una foto sul suo foglio A4, in settantaduesimi di pollice dall'angolo in basso a sinistra. */
class PhotoPlace(val pageWidth: Float, val pageHeight: Float, val x: Float, val y: Float, val width: Float, val height: Float) {
    companion object {
        private const val SHORT = 595.28f
        private const val LONG = 841.89f

        /** Il foglio prende il verso della foto, che sta al centro, intera; una foto piccola non si ingrandisce oltre un punto per pixel. */
        fun of(width: Int, height: Int): PhotoPlace {
            val (w, h) = if (width > height) LONG to SHORT else SHORT to LONG
            val scale = minOf(w / width, h / height, 1f)
            val shownWidth = width * scale
            val shownHeight = height * scale
            return PhotoPlace(w, h, (w - shownWidth) / 2, (h - shownHeight) / 2, shownWidth, shownHeight)
        }
    }
}

/** Un PDF fatto di foto, una per pagina. Tutto bloccante. */
object PhotoPdf {
    /** Il lato lungo di una foto nel PDF: su un A4 sono circa 170 punti per pollice. */
    const val SIDE = 2000
    private const val QUALITY = 85

    class Jpeg(val bytes: ByteArray, val width: Int, val height: Int)

    /** Scrive in [target] le foto nell'ordine in cui sono; [step] riceve quale si sta facendo e può fermare tutto. */
    fun write(photos: List<File>, target: File, temporaries: File, read: (File) -> Jpeg = ::jpeg, step: (Int) -> Unit = {}) {
        try {
            PDDocument(MemoryUsageSetting.setupTempFileOnly().setTempDir(temporaries)).use { pdf ->
                photos.forEachIndexed { i, photo ->
                    step(i)
                    val jpeg = try {
                        read(photo)
                    } catch (e: PhotoException) {
                        throw CasadocException(UiText(R.string.edit_photo_failed, i + 1))
                    }
                    val place = PhotoPlace.of(jpeg.width, jpeg.height)
                    val page = PDPage(PDRectangle(place.pageWidth, place.pageHeight))
                    pdf.addPage(page)
                    val image = PDImageXObject(pdf, jpeg.bytes.inputStream(), COSName.DCT_DECODE, jpeg.width, jpeg.height, 8, PDDeviceRGB.INSTANCE)
                    PDPageContentStream(pdf, page).use { it.drawImage(image, place.x, place.y, place.width, place.height) }
                }
                pdf.save(target)
            }
        } catch (e: IOException) {
            throw CasadocException(UiText(R.string.edit_pdf_failed))
        }
    }

    // già raddrizzata: Photos segue l'EXIF
    private fun jpeg(file: File): Jpeg = try {
        // dimezzando soltanto si potrebbe scendere molto sotto la misura: si legge più grande e poi si riduce
        val photo = Photos.small(file, SIDE * 2)
        val scale = minOf(1f, SIDE.toFloat() / maxOf(photo.width, photo.height))
        val width = (photo.width * scale).roundToInt().coerceAtLeast(1)
        val height = (photo.height * scale).roundToInt().coerceAtLeast(1)
        val soft = if (photo.config == Bitmap.Config.HARDWARE) photo.copy(Bitmap.Config.ARGB_8888, false).also { photo.recycle() } else photo
        // il JPEG non ha trasparenze: sotto ci va il bianco del foglio
        val sheet = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(sheet).apply {
            drawColor(Color.WHITE)
            drawBitmap(soft, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        soft.recycle()
        val out = ByteArrayOutputStream()
        sheet.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
        sheet.recycle()
        Jpeg(out.toByteArray(), width, height)
    } catch (e: OutOfMemoryError) {
        throw PhotoException(UiText(R.string.photo_too_large_memory))
    }
}
