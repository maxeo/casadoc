package net.maxeo.casadoc.trial

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import java.io.File
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt

/** I volti coi modelli LiteRT: `yunet` e `blaze`. In coda `-tiles` guarda anche la foto a pezzi, `-gpu` usa la scheda grafica. */
class LiteRtFaces(name: String) : FaceEngine {
    private val kind = name.substringBefore('-')
    private val gpu = "-gpu" in name
    private val tiles = "-tiles" in name
    private lateinit var first: Net

    override fun open(context: Context, models: File) { first = Net(File(models, if (kind == "blaze") "blaze_full.tflite" else "$kind.tflite"), gpu) }

    override fun close() = first.close()

    override fun find(photo: Bitmap): List<Face> {
        val (w, h) = photo.width to photo.height
        val all = ArrayList(look(photo, 0, 0, w, h))
        if (tiles) {
            // tre pezzi sul lato lungo e due sul corto, sovrapposti di un quinto: i volti piccoli diventano abbastanza grandi
            val (nx, ny) = if (w >= h) 3 to 2 else 2 to 3
            val (tw, th) = (w / (nx - (nx - 1) * .2f)).toInt() to (h / (ny - (ny - 1) * .2f)).toInt()
            for (j in 0 until ny) for (i in 0 until nx) {
                val (x, y) = (i * (w - tw) / (nx - 1)) to (j * (h - th) / (ny - 1))
                // un volto tagliato dal bordo del pezzo si vede intero in un altro, o nella foto intera
                all += look(photo, x, y, tw, th).filter { f ->
                    val m = .005f
                    (f.left * w > x + m * w || x == 0) && (f.top * h > y + m * h || y == 0) && (f.right * w < x + tw - m * w || x + tw >= w - 1) && (f.bottom * h < y + th - m * h || y + th >= h - 1)
                }
            }
        }
        return Pixels.single(all)
    }

    private fun look(photo: Bitmap, x0: Int, y0: Int, w: Int, h: Int): List<Face> {
        val n = if (kind == "yunet") 640 else 192
        val scale = n.toFloat() / max(w, h)
        val (sw, sh) = max(1, (w * scale).roundToInt()) to max(1, (h * scale).roundToInt())
        // yunet vuole la foto in alto a sinistra, blaze al centro
        val (px, py) = if (kind == "yunet") 0 to 0 else (n - sw) / 2 to (n - sh) / 2
        val box = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val piece = if (w == photo.width && h == photo.height) photo else Bitmap.createBitmap(photo, x0, y0, w, h)
        Canvas(box).apply { drawColor(0xff000000.toInt()); drawBitmap(Pixels.resize(piece, sw, sh), px.toFloat(), py.toFloat(), null) }
        fun face(cx: Float, cy: Float, bw: Float, bh: Float, score: Float) = Face(
            ((cx - bw / 2 - px) / scale + x0) / photo.width, ((cy - bh / 2 - py) / scale + y0) / photo.height,
            ((cx + bw / 2 - px) / scale + x0) / photo.width, ((cy + bh / 2 - py) / scale + y0) / photo.height, score)
        val out = ArrayList<Face>()
        if (kind == "yunet") {
            val o = first.run(Pixels.tensor(box, true, 1f, ZERO, ONE, bgr = true)).map { it.readFloat() }
            for ((l, s) in listOf(8, 16, 32).withIndex()) for (i in o[l].indices) {
                val score = o[l][i] * o[3 + l][i]
                if (score < YUNET) continue
                val row = n / s
                val b = o[6 + l]
                out += face((b[i * 4] + i % row) * s, (b[i * 4 + 1] + i / row) * s, exp(b[i * 4 + 2]) * s, exp(b[i * 4 + 3]) * s, score)
            }
        } else {
            val o = first.run(Pixels.tensor(box, false, 127.5f, ONE, ONE)).map { it.readFloat() }.sortedByDescending { it.size }
            // un punto ogni quattro, 48 per lato
            for (i in o[1].indices) {
                val score = 1 / (1 + exp(-o[1][i].coerceIn(-100f, 100f)))
                if (score < BLAZE) continue
                out += face(o[0][i * 16] + (i % 48 + .5f) * 4, o[0][i * 16 + 1] + (i / 48 + .5f) * 4, o[0][i * 16 + 2], o[0][i * 16 + 3], score)
            }
        }
        return out
    }

    private companion object {
        const val YUNET = .6f
        const val BLAZE = .6f
    }
}
