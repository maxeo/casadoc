package net.maxeo.casadoc.trial

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.os.Bundle
import android.os.Debug
import android.os.Process
import android.util.Log
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URL
import kotlin.concurrent.thread

/** Passa a un motore le foto di `files/trial/photos` e scrive in `files/trial/results/<motore>` le maschere o i volti, coi tempi e la
 *  memoria. Un motore per processo: così la prima volta è davvero la prima. La apre run.py. */
class TrialActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val text = TextView(this).also { setContentView(it) }
        val name = intent.getStringExtra("engine") ?: return
        val photos = intent.getStringExtra("only")?.split(",")
        text.text = name
        thread(name = "trial") {
            val outcome = try { run(name, photos); "FATTO $name" } catch (e: Throwable) { Log.e(TAG, name, e); "ERRORE $name ${e.javaClass.simpleName}: ${e.message}" }
            Log.i(TAG, outcome)
            runOnUiThread { text.text = outcome }
        }
    }

    private fun run(name: String, only: List<String>?) {
        val home = File(getExternalFilesDir(null), "trial")
        // prova del contatore di traffico: una richiesta voluta, che si deve vedere
        if (name == "prepare") { listOf("photos", "models", "results").forEach { File(home, it).mkdirs() }; return }
        if (name == "control") { URL("https://example.com/").openStream().use { it.readBytes() }; return }
        val taps = File(home, "photos/taps.json").takeIf { it.isFile }?.let { JSONObject(it.readText()) } ?: JSONObject()
        val out = File(home, "results/$name").also { it.deleteRecursively(); it.mkdirs() }
        val engine = create(name)
        val report = JSONObject().put("engine", name).put("memoryBefore", memory("VmRSS"))
        val opening = System.nanoTime()
        engine.open(this, File(home, "models"))
        report.put("openMs", since(opening)).put("memoryOpen", memory("VmRSS"))
        val rows = JSONArray()
        for (file in File(home, "photos").listFiles().orEmpty().sorted()) {
            if (file.extension.lowercase() !in setOf("jpg", "jpeg", "png", "webp", "heic") || only != null && file.name !in only) continue
            val row = JSONObject().put("photo", file.name)
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { d, info, _ ->
                val side = maxOf(info.size.width, info.size.height)
                if (side > SIDE) d.setTargetSize(info.size.width * SIDE / side, info.size.height * SIDE / side)
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            }
            row.put("width", bitmap.width).put("height", bitmap.height)
            when (engine) {
                is CutoutEngine -> {
                    val given = taps.optJSONObject(file.name)
                    val tap = given?.optJSONArray("tap")?.let(::dot) ?: Dot(.5f, .5f)
                    val fixes = given?.optJSONObject("fix")
                    val fix = fixes?.optJSONArray(name) ?: fixes?.optJSONArray(name.substringBefore('-'))
                    val start = System.nanoTime()
                    engine.photo(bitmap)
                    row.put("photoMs", since(start))
                    val cutting = System.nanoTime()
                    val mask = engine.cut(tap, emptyList())
                    row.put("cutMs", since(cutting)).put("subjects", mask.subjects)
                    save(mask, bitmap, File(out, file.nameWithoutExtension + ".png"))
                    if (fix != null) {
                        val strokes = (0 until fix.length()).map { i ->
                            fix.getJSONObject(i).let { s -> Stroke(s.getBoolean("keep"), s.getJSONArray("dots").let { a -> List(a.length()) { dot(a.getJSONArray(it)) } }, s.optDouble("width", .04).toFloat()) }
                        }
                        val ratio = bitmap.width.toFloat() / bitmap.height
                        val fixed = if (engine.corrects) engine.cut(tap, strokes) else Pixels.paint(mask, strokes, ratio)
                        save(fixed, bitmap, File(out, file.nameWithoutExtension + ".fix.png"))
                    }
                }
                is FaceEngine -> {
                    val start = System.nanoTime()
                    val faces = engine.find(bitmap)
                    row.put("cutMs", since(start))
                    row.put("faces", JSONArray(faces.map { f -> JSONArray(listOf(f.left, f.top, f.right, f.bottom, f.score).map { it.toDouble() }) }))
                }
            }
            rows.put(row)
            Log.i(TAG, row.toString())
        }
        engine.close()
        report.put("photos", rows).put("memoryPeak", memory("VmHWM")).put("nativeHeap", Debug.getNativeHeapSize() / 1024 / 1024).put("uid", Process.myUid())
        File(out, "report.json").writeText(report.toString(1))
    }

    /** `u2netp`, `magic`, …: la prima parte del nome sceglie la classe, che c'è solo se la sua libreria è nella build. */
    private fun create(name: String): Engine {
        val owner = when (name.substringBefore('-')) { "mlfaces" -> "MlFaces"; "mlsubject" -> "MlSubject"; "android" -> "AndroidFaces"; "yunet", "blaze" -> "LiteRtFaces"; else -> "LiteRt" }
        val type = Class.forName("net.maxeo.casadoc.trial.$owner")
        return type.getConstructor(String::class.java).newInstance(name) as Engine
    }

    private fun save(mask: Mask, photo: Bitmap, file: File) {
        file.outputStream().use { Pixels.bitmap(mask, photo.width, photo.height).compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun dot(a: JSONArray) = Dot(a.getDouble(0).toFloat(), a.getDouble(1).toFloat())
    private fun since(start: Long) = (System.nanoTime() - start) / 1_000_000
    private fun memory(key: String) = File("/proc/self/status").readLines().first { it.startsWith(key) }.filter { it.isDigit() }.toInt() / 1024

    companion object {
        const val TAG = "CutoutTrial"
        private const val SIDE = 2048
    }
}
