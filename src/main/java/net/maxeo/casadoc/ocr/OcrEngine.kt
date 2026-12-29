package net.maxeo.casadoc.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Point
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.MlKit
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.pdf.PageText
import net.maxeo.casadoc.pdf.PdfPages
import net.maxeo.casadoc.pdf.Spot
import java.io.Closeable
import java.io.File
import java.util.concurrent.ExecutionException

/** I riconoscitori di ML Kit coi modelli dentro l'app: niente rete. Uno per scrittura, aperto alla prima immagine e tenuto finché non si
 *  chiude; con più d'uno ogni immagine si legge più volte, e resta la lettura più sicura. Tutto bloccante. */
class OcrEngine(context: Context, private val scripts: List<OcrScript> = (context.applicationContext as CasadocApp).settings.ocrScripts) : Closeable {
    private val clients = HashMap<OcrScript, TextRecognizer>()

    init {
        initialize(context.applicationContext)
    }

    private fun client(script: OcrScript) = clients.getOrPut(script) {
        TextRecognition.getClient(when (script) {
            OcrScript.LATIN -> TextRecognizerOptions.DEFAULT_OPTIONS
            OcrScript.CHINESE -> ChineseTextRecognizerOptions.Builder().build()
            OcrScript.JAPANESE -> JapaneseTextRecognizerOptions.Builder().build()
            OcrScript.KOREAN -> KoreanTextRecognizerOptions.Builder().build()
        })
    }

    private fun read(bitmap: Bitmap): List<OcrLine> {
        val image = InputImage.fromBitmap(bitmap, 0)
        return OcrScript.best(scripts.map { lines(Tasks.await(client(it).process(image))) })
    }

    /** Il testo della pagina [index]; null se non si riesce a leggere. */
    fun page(pages: PdfPages, index: Int): PageText? = attempt { pages.size(index)?.let { pages.render(index, OcrPlan.side(it.width, it.height)) } }

    /** Il testo di una foto; null se non si riesce a leggere. */
    fun photo(file: File): PageText? = attempt {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { d, info, _ ->
            val (w, h) = info.size.width to info.size.height
            require(w.toLong() * h <= 300_000_000)
            val scale = OcrPlan.scale(w, h)
            if (scale < 1f) d.setTargetSize(maxOf(1, (w * scale).toInt()), maxOf(1, (h * scale).toInt()))
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
        }
    }

    /** Le righe di un'immagine già aperta, che resta aperta; vuoto se non si riesce a leggere. */
    fun lines(bitmap: Bitmap): List<OcrLine> = try {
        if (minOf(bitmap.width, bitmap.height) < OcrPlan.MIN_SIDE) emptyList() else read(bitmap)
    } catch (e: ExecutionException) {
        emptyList()
    }

    /** Le righe di un'immagine già aperta lette da ogni modello, una lettura per ognuno; null se anche uno solo non ci è riuscito: non è come non trovare niente. */
    fun readings(bitmap: Bitmap): List<List<OcrLine>>? = try {
        val image = InputImage.fromBitmap(bitmap, 0)
        scripts.map { lines(Tasks.await(client(it).process(image))) }
    } catch (e: Exception) {
        null
    } catch (e: OutOfMemoryError) {
        null
    } catch (e: LinkageError) {
        null
    }

    private fun attempt(draw: () -> Bitmap?): PageText? {
        var bitmap: Bitmap? = null
        return try {
            bitmap = draw() ?: return null
            if (minOf(bitmap.width, bitmap.height) < OcrPlan.MIN_SIDE) PageText("", FloatArray(0))
            else OcrLayout.pageText(read(bitmap), bitmap.width, bitmap.height)
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        } finally {
            bitmap?.recycle()
        }
    }

    private fun lines(text: Text) = text.textBlocks.flatMap { it.lines }.mapNotNull { line ->
        line.elements.mapNotNull { e ->
            corners(e.cornerPoints)?.let { c -> OcrWord(e.text, c, e.symbols.mapNotNull { s -> corners(s.cornerPoints)?.let { OcrSymbol(s.text, it) } }) }
        }.takeIf { it.isNotEmpty() }?.let { OcrLine(it, line.confidence) }
    }

    private fun corners(points: Array<Point>?) = points?.takeIf { it.size == 4 }?.map { Spot(it.x.toFloat(), it.y.toFloat()) }

    override fun close() = clients.values.forEach { it.close() }

    companion object {
        private var initialized = false

        /** Dal manifesto è tolto quello che accende ML Kit insieme all'app: si accende qui, una volta sola (una seconda darebbe errore). */
        @Synchronized fun initialize(context: Context) {
            if (initialized) return
            MlKit.initialize(context)
            initialized = true
        }
    }
}
