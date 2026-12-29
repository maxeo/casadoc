package net.maxeo.casadoc.trial

import android.content.Context
import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import net.maxeo.casadoc.ocr.OcrEngine
import java.io.File

/** I volti di ML Kit col modello dentro l'app. */
class MlFaces(name: String) : FaceEngine {
    private lateinit var client: FaceDetector
    override fun open(context: Context, models: File) {
        OcrEngine.initialize(context.applicationContext)
        client = FaceDetection.getClient(FaceDetectorOptions.Builder().setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE).setMinFaceSize(.02f).build())
    }
    override fun find(photo: Bitmap) = Tasks.await(client.process(InputImage.fromBitmap(photo, 0))).map { f ->
        val (w, h) = photo.width.toFloat() to photo.height.toFloat()
        f.boundingBox.let { Face(it.left / w, it.top / h, it.right / w, it.bottom / h, 1f) }
    }
    override fun close() = client.close()
}
