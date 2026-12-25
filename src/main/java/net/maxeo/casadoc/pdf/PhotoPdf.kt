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
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ocr.OcrLine
import net.maxeo.casadoc.photo.Photos
import net.maxeo.casadoc.photo.decode.PhotoException
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.abs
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

        /** Una scansione è già il foglio intero: se ha le proporzioni di un A4 o di un Letter lo riempie, altrimenti (uno scontrino) la pagina è grande quanto lei. */
        fun scan(width: Int, height: Int): PhotoPlace {
            val long = maxOf(width, height)
            val short = minOf(width, height)
            val (s, l) = listOf(SHORT to LONG, 612f to 792f).firstOrNull { (s, l) -> abs(long.toFloat() / short / (l / s) - 1) < 0.03f }
                ?: minOf(SHORT / short, LONG / long).let { short * it to long * it }
            return if (width > height) PhotoPlace(l, s, 0f, 0f, l, s) else PhotoPlace(s, l, 0f, 0f, s, l)
        }
    }
}

/** Una pagina da fare: una foto o una scansione, girata di [turn] gradi in senso orario. */
data class PhotoPage(val file: File, val turn: Int = 0)

/** Un PDF fatto di foto, una per pagina. Tutto bloccante. */
object PhotoPdf {
    /** Il lato lungo di una foto nel PDF: su un A4 sono circa 170 punti per pollice. */
    const val SIDE = 2000
    private const val QUALITY = 85

    /** Una scansione è fatta di lettere: un A4 a 200 punti per pollice, compresso di più (le misure in docs/scanner.md). */
    const val SCAN_SIDE = 2339
    const val SCAN_QUALITY = 75

    class Jpeg(val bytes: ByteArray, val width: Int, val height: Int)

    /** Una pagina pronta; [lines] è il testo da metterle sotto, nei punti di [jpeg]. */
    class Sheet(val jpeg: Jpeg, val lines: List<OcrLine> = emptyList())

    /** Scrive in [target] le pagine nell'ordine in cui sono, in fondo a quelle di [base], che si apre con [password], se c'è; [step] riceve quale si sta facendo e può fermare tutto. */
    fun write(pages: List<PhotoPage>, target: File, temporaries: File, read: (PhotoPage) -> Sheet = { Sheet(jpeg(it)) }, place: (Int, Int) -> PhotoPlace = PhotoPlace::of,
              base: File? = null, password: String = "", step: (Int) -> Unit = {}) {
        try {
            (if (base == null) PDDocument(MemoryUsageSetting.setupTempFileOnly().setTempDir(temporaries)) else PdfEditing.open(base, temporaries, password)).use { pdf ->
                val letters = Lettering(pdf, hidden = true)
                pages.forEachIndexed { i, photo ->
                    step(i)
                    val sheet = try {
                        read(photo)
                    } catch (e: PhotoException) {
                        throw CasadocException(UiText(R.string.edit_photo_failed, i + 1))
                    }
                    val jpeg = sheet.jpeg
                    val at = place(jpeg.width, jpeg.height)
                    val page = PDPage(PDRectangle(at.pageWidth, at.pageHeight))
                    pdf.addPage(page)
                    val image = PDImageXObject(pdf, jpeg.bytes.inputStream(), COSName.DCT_DECODE, jpeg.width, jpeg.height, 8, PDDeviceRGB.INSTANCE)
                    PDPageContentStream(pdf, page).use {
                        it.drawImage(image, at.x, at.y, at.width, at.height)
                        HiddenText.write(it, letters, sheet.lines, jpeg.width, jpeg.height, at)
                    }
                }
                letters.finish()
                step(pages.size)
                pdf.save(target)
            }
        } catch (e: InvalidPasswordException) {
            throw CasadocException(UiText(R.string.pdf_password_edit))
        } catch (e: IOException) {
            throw CasadocException(UiText(R.string.edit_pdf_failed))
        }
    }

    /** L'immagine di [page], girata, al più [side] punti di lato; [look] la vede prima che si comprima. Già raddrizzata: Photos segue l'EXIF. */
    fun jpeg(page: PhotoPage, side: Int = SIDE, quality: Int = QUALITY, look: (Bitmap) -> Unit = {}): Jpeg = try {
        // dimezzando soltanto si potrebbe scendere molto sotto la misura: si legge più grande e poi si riduce
        val photo = Photos.small(page.file, side * 2)
        val scale = minOf(1f, side.toFloat() / maxOf(photo.width, photo.height))
        val width = (photo.width * scale).roundToInt().coerceAtLeast(1)
        val height = (photo.height * scale).roundToInt().coerceAtLeast(1)
        val across = page.turn % 180 != 0
        val soft = if (photo.config == Bitmap.Config.HARDWARE) photo.copy(Bitmap.Config.ARGB_8888, false).also { photo.recycle() } else photo
        // il JPEG non ha trasparenze: sotto ci va il bianco del foglio
        val sheet = Bitmap.createBitmap(if (across) height else width, if (across) width else height, Bitmap.Config.ARGB_8888)
        Canvas(sheet).apply {
            drawColor(Color.WHITE)
            translate(sheet.width / 2f, sheet.height / 2f)
            rotate(page.turn.toFloat())
            drawBitmap(soft, null, RectF(-width / 2f, -height / 2f, width / 2f, height / 2f), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        soft.recycle()
        look(sheet)
        val out = ByteArrayOutputStream()
        sheet.compress(Bitmap.CompressFormat.JPEG, quality, out)
        Jpeg(out.toByteArray(), sheet.width, sheet.height).also { sheet.recycle() }
    } catch (e: OutOfMemoryError) {
        throw PhotoException(UiText(R.string.photo_too_large_memory))
    }
}
