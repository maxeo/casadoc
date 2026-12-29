package net.maxeo.casadoc.trial

import android.content.Context
import android.graphics.Bitmap
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.TensorBuffer
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

private val MEAN = floatArrayOf(.485f, .456f, .406f)
private val STD = floatArrayOf(.229f, .224f, .225f)
internal val ZERO = FloatArray(3)
internal val ONE = FloatArray(3) { 1f }

/** Un modello LiteRT con le sue memorie, sul processore o, con [gpu], sulla scheda grafica. */
class Net(file: File, gpu: Boolean) {
    private val model = CompiledModel.create(file.path, if (gpu) CompiledModel.Options(Accelerator.GPU)
        else CompiledModel.Options(Accelerator.CPU).apply { cpuOptions = CompiledModel.CpuOptions(4, null, null) })
    val inputs: List<TensorBuffer> = model.createInputBuffers()
    val outputs: List<TensorBuffer> = model.createOutputBuffers()

    fun run(vararg values: FloatArray): List<TensorBuffer> {
        values.forEachIndexed { i, v -> inputs[i].writeFloat(v) }
        model.run(inputs, outputs)
        return outputs
    }

    fun close() {
        (inputs + outputs).forEach { it.close() }
        model.close()
    }
}

/** Lo scontorno coi modelli LiteRT, scelti col nome: `u2netp`, `u2net`, `isnet`, `birefnet`, `magic`, `sam`. In coda `-gpu` per la scheda
 *  grafica. */
class LiteRt(name: String) : CutoutEngine {
    private val kind = name.substringBefore('-')
    private val gpu = "-gpu" in name
    private lateinit var first: Net
    private var second: Net? = null
    private var kept: List<FloatArray> = emptyList()
    private var consts = FloatArray(0)

    override val corrects get() = kind == "magic"

    override fun open(context: Context, models: File) {
        val file = when (kind) { "magic" -> "magic_enc"; "sam" -> "sam_enc"; else -> kind }
        first = Net(File(models, "$file.tflite"), gpu)
        if (kind == "magic" || kind == "sam") second = Net(File(models, "${kind}_dec.tflite"), gpu)
        if (kind == "sam") consts = File(models, "prompt_encode_const.bin").readBytes().let { b ->
            FloatArray(b.size / 4).also { ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it) }
        }
    }

    override fun close() { first.close(); second?.close() }

    override fun photo(photo: Bitmap) {
        val side = when (kind) { "u2net", "u2netp" -> 320; "magic" -> 768; else -> 1024 }
        val small = Pixels.resize(photo, side, side)
        val x = when (kind) {
            "magic" -> Pixels.tensor(small, false, 255f, ZERO, ONE)
            "isnet" -> Pixels.tensor(small, true, 255f, FloatArray(3) { .5f }, ONE)
            "u2net", "u2netp" -> Pixels.tensor(small, kind == "u2net", brightest(small), MEAN, STD)
            else -> Pixels.tensor(small, true, 255f, MEAN, STD)
        }
        val out = first.run(x)
        kept = if (second == null) listOf(out[0].readFloat()) else out.map { it.readFloat() }
    }

    private fun brightest(b: Bitmap): Float {
        val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        return px.maxOf { max(it shr 16 and 255, max(it shr 8 and 255, it and 255)) }.coerceAtLeast(1).toFloat()
    }

    override fun cut(tap: Dot, strokes: List<Stroke>): Mask = when (kind) {
        "magic" -> {
            val v = second!!.run(canvas(listOf(Stroke(true, listOf(tap), 0f)) + strokes), *kept.toTypedArray())[0].readFloat()
            Mask(768, 768, v, 1)
        }
        "sam" -> {
            // image_embeddings, punto, feat_s1, feat_s0; tre maschere con un voto a testa: si tiene la migliore
            val out = second!!.run(kept[0], prompt(tap), kept[1], kept[2])
            val (masks, votes) = out.map { it.readFloat() }.sortedByDescending { it.size }
            val best = votes.indices.maxBy { votes[it] }
            Mask(256, 256, FloatArray(256 * 256) { 1 / (1 + exp(-masks[best * 65536 + it])) }, 3)
        }
        else -> {
            val side = if (kind == "isnet" || kind == "birefnet") 1024 else 320
            val v = kept[0]
            // IS-Net e U²-Net si stirano fra il minimo e il massimo, come fanno i loro autori
            if (kind != "birefnet") { val (lo, hi) = v.min() to v.max(); if (hi > lo) for (i in v.indices) v[i] = (v[i] - lo) / (hi - lo) }
            Pixels.touched(side, side, v, tap)
        }
    }

    /** MagicTouch vuole le pennellate disegnate: il primo canale per quello che si vuole, il secondo per quello che non si vuole. */
    private fun canvas(strokes: List<Stroke>): FloatArray {
        val n = 768
        val out = FloatArray(n * n * 3)
        for (s in strokes) {
            val c = if (s.keep) 0 else 1
            fun disc(x: Float, y: Float) {
                val (cx, cy) = x.roundToInt() to y.roundToInt()
                for (dy in -1..1) for (dx in -1..1) if (cx + dx in 0 until n && cy + dy in 0 until n) out[((cy + dy) * n + cx + dx) * 3 + c] = 1f
            }
            for (i in s.dots.indices) {
                val a = s.dots[max(0, i - 1)]
                val b = s.dots[i]
                val steps = max(1, (max(kotlin.math.abs(a.x - b.x), kotlin.math.abs(a.y - b.y)) * n).toInt())
                for (k in 0..steps) disc((a.x + (b.x - a.x) * k / steps) * n, (a.y + (b.y - a.y) * k / steps) * n)
            }
        }
        return out
    }

    /** Il punto toccato come lo vuole SAM: seni e coseni di due direzioni, più la parte imparata (256 costanti ciascuna). */
    private fun prompt(tap: Dot): FloatArray {
        val x = 2 * (tap.x + .5f / 1024) - 1
        val y = 2 * (tap.y + .5f / 1024) - 1
        val out = FloatArray(512)
        for (i in 0 until 128) {
            val a = 2 * PI.toFloat() * (x * consts[i] + y * consts[128 + i])
            out[i] = sin(a) + consts[256 + i]
            out[128 + i] = cos(a) + consts[256 + 128 + i]
        }
        consts.copyInto(out, 256, 512, 768)
        return out
    }
}
