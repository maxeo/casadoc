package net.maxeo.casadoc.trial

import android.content.Context
import android.graphics.Bitmap
import android.media.FaceDetector
import java.io.File

/** Il riconoscitore di volti che Android ha da sempre: nessuna libreria. Solo volti di fronte. */
class AndroidFaces(name: String) : FaceEngine {
    override fun open(context: Context, models: File) {}
    override fun find(photo: Bitmap): List<Face> {
        val b = photo.copy(Bitmap.Config.RGB_565, false).let { if (it.width % 2 == 0) it else Bitmap.createBitmap(it, 0, 0, it.width - 1, it.height) }
        val found = arrayOfNulls<FaceDetector.Face>(32)
        val n = FaceDetector(b.width, b.height, found.size).findFaces(b, found)
        val mid = android.graphics.PointF()
        return found.take(n).filterNotNull().map { f ->
            f.getMidPoint(mid)
            val d = f.eyesDistance()
            Face((mid.x - d * 1.1f) / b.width, (mid.y - d) / b.height, (mid.x + d * 1.1f) / b.width, (mid.y + d * 1.6f) / b.height, f.confidence())
        }
    }
}
