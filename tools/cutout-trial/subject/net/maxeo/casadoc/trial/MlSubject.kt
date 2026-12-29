package net.maxeo.casadoc.trial

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentationResult
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenter
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import net.maxeo.casadoc.ocr.OcrEngine
import java.io.File
import java.util.concurrent.TimeUnit

/** I soggetti di Google: qui c'è solo chi li chiede, il modello lo scarica e lo usa Google Play Services. */
class MlSubject(name: String) : CutoutEngine {
    private lateinit var client: SubjectSegmenter
    private lateinit var result: SubjectSegmentationResult
    private var width = 0
    private var height = 0

    override fun open(context: Context, models: File) {
        OcrEngine.initialize(context.applicationContext)
        val each = SubjectSegmenterOptions.SubjectResultOptions.Builder().enableConfidenceMask().build()
        client = SubjectSegmentation.getClient(SubjectSegmenterOptions.Builder().enableForegroundConfidenceMask().enableMultipleSubjects(each).build())
        val modules = ModuleInstall.getClient(context)
        val there = Tasks.await(modules.areModulesAvailable(client), 30, TimeUnit.SECONDS).areModulesAvailable()
        Log.i(TrialActivity.TAG, "modulo dei soggetti gia' presente: $there")
        if (there) return
        val start = System.nanoTime()
        Tasks.await(modules.installModules(ModuleInstallRequest.newBuilder().addApi(client).build()), 30, TimeUnit.SECONDS)
        while (!Tasks.await(modules.areModulesAvailable(client), 30, TimeUnit.SECONDS).areModulesAvailable()) {
            check(System.nanoTime() - start < 240_000_000_000) { "il modulo non e' arrivato in 4 minuti" }
            Thread.sleep(1000)
        }
        Log.i(TrialActivity.TAG, "modulo scaricato in ${(System.nanoTime() - start) / 1_000_000} ms")
    }

    override fun photo(photo: Bitmap) {
        width = photo.width
        height = photo.height
        result = Tasks.await(client.process(InputImage.fromBitmap(photo, 0)))
    }

    override fun cut(tap: Dot, strokes: List<Stroke>): Mask {
        val (x, y) = (tap.x * width).toInt() to (tap.y * height).toInt()
        val all = result.subjects
        // quello toccato: fra i riquadri che contengono il punto, il più sicuro lì
        val chosen = all.filter { x in it.startX until it.startX + it.width && y in it.startY until it.startY + it.height }
            .maxByOrNull { it.confidenceMask!!.get((y - it.startY) * it.width + x - it.startX) } ?: all.maxByOrNull { it.width * it.height }
        val out = FloatArray(width * height)
        chosen?.let { s ->
            val m = s.confidenceMask!!
            for (j in 0 until s.height) for (i in 0 until s.width) out[(j + s.startY) * width + i + s.startX] = m.get(j * s.width + i)
        }
        return Mask(width, height, out, all.size)
    }

    override fun close() = client.close()
}
