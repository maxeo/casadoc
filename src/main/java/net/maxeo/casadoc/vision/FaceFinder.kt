package net.maxeo.casadoc.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import com.google.ai.edge.litert.LiteRtException
import java.io.Closeable
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Trova i volti in un'immagine col modello YuNet, che è dentro l'app: niente rete, niente file, niente nei registri. Il modello si apre alla
 * prima immagine e resta aperto finché non si chiude. Bloccante: mai dal thread dello schermo.
 *
 * Non li trova sempre tutti: gli sfuggono quelli molto coperti o tagliati dal bordo, e a volte ne vede uno in un disegno.
 */
class FaceFinder(context: Context) : Closeable {
    private val assets = context.applicationContext.assets
    private var model: LiteModel? = null

    /** I volti di [image], già dritta, che resta aperta e com'è. Vuoto se non ce ne sono; null se non si è potuto guardare: non è lo stesso. */
    @Synchronized fun find(image: Bitmap): List<FaceBox>? {
        val made = ArrayList<Bitmap>()
        return try {
            val net = model ?: LiteModel(assets, MODEL).also { model = it }
            search(net, image, made)
        } catch (e: LiteRtException) {
            null
        } catch (e: OutOfMemoryError) {
            null
        } catch (e: LinkageError) {
            // la libreria che non si carica: la seconda volta è NoClassDefFoundError
            null
        } finally {
            made.forEach { it.recycle() }
        }
    }

    private fun search(net: LiteModel, image: Bitmap, made: MutableList<Bitmap>): List<FaceBox> {
        // un'immagine che sta nella scheda grafica non si può disegnare: se ne fa una copia
        var photo = if (image.config == Bitmap.Config.HARDWARE) (image.copy(Bitmap.Config.ARGB_8888, false) ?: throw OutOfMemoryError()).also { made += it } else image
        // più grande di così non serve nemmeno ai pezzi, che sono poco più di un terzo del lato
        while (max(photo.width, photo.height) >= LARGE * 2) photo = half(photo, made)
        val (w, h) = photo.width to photo.height
        val box = Bitmap.createBitmap(FaceMath.SIDE, FaceMath.SIDE, Bitmap.Config.ARGB_8888).also { made += it }
        val all = FaceMath.SIDES.flatMap { look(net, photo, Piece(0, 0, w, h), box, it) } +
            FaceMath.pieces(w, h).flatMap { p -> look(net, photo, p, box, FaceMath.SIDE).filter { FaceMath.whole(it, p, w, h) } }
        val (sx, sy) = image.width.toFloat() / w to image.height.toFloat() / h
        return FaceMath.single(all).map {
            FaceBox((it.left * sx).coerceIn(0f, image.width.toFloat()), (it.top * sy).coerceIn(0f, image.height.toFloat()),
                (it.right * sx).coerceIn(0f, image.width.toFloat()), (it.bottom * sy).coerceIn(0f, image.height.toFloat()), it.score)
        }
    }

    /** I volti di un pezzo ridotto a [side] punti, in punti dell'immagine. Il modello lo vuole in alto a sinistra di un quadrato nero. */
    private fun look(net: LiteModel, photo: Bitmap, p: Piece, box: Bitmap, side: Int): List<FaceBox> {
        val scale = side.toFloat() / max(p.width, p.height)
        val (w, h) = max(1, (p.width * scale).roundToInt()) to max(1, (p.height * scale).roundToInt())
        val made = ArrayList<Bitmap>()
        try {
            var small = photo
            fun step(next: Bitmap) { if (next !== small) { small = next; made += next } }
            if (p.width != photo.width || p.height != photo.height) step(Bitmap.createBitmap(photo, p.x, p.y, p.width, p.height))
            while (small.width >= w * 2 && small.height >= h * 2) small = half(small, made)
            step(Bitmap.createScaledBitmap(small, w, h, true))
            Canvas(box).apply { drawColor(Color.BLACK); drawBitmap(small, 0f, 0f, null) }
        } finally {
            made.forEach { it.recycle() }
        }
        return FaceMath.decode(net.run(colors(box))).map {
            FaceBox(it.left / scale + p.x, it.top / scale + p.y, it.right / scale + p.x, it.bottom / scale + p.y, it.score)
        }
    }

    /** A metà per volta: rimpicciolendo molto in una volta sola si perdono dei punti. */
    private fun half(b: Bitmap, made: MutableList<Bitmap>) = Bitmap.createScaledBitmap(b, max(1, b.width / 2), max(1, b.height / 2), true).also { made += it }

    /** Tutto il blu, poi il verde, poi il rosso, da 0 a 255. */
    private fun colors(b: Bitmap): FloatArray {
        val n = b.width * b.height
        val px = IntArray(n).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        return FloatArray(n * 3) { (px[it % n] shr it / n * 8 and 255).toFloat() }
    }

    @Synchronized override fun close() {
        model?.close()
        model = null
    }

    private companion object {
        const val MODEL = "vision/yunet.tflite"
        const val LARGE = 1700
    }
}
