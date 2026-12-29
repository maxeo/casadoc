package net.maxeo.casadoc.vision

import android.content.res.AssetManager
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.TensorBuffer
import java.io.Closeable

/** Un modello LiteRT con le sue memorie, tenute finché non si chiude. Solo il processore: la parte per la scheda grafica non è nell'app. */
internal class LiteModel(assets: AssetManager, name: String) : Closeable {
    private val model = CompiledModel.create(assets, name, CompiledModel.Options(Accelerator.CPU).apply { cpuOptions = CompiledModel.CpuOptions(THREADS, null, null) })
    private val inputs: List<TensorBuffer>
    private val outputs: List<TensorBuffer>

    init {
        try {
            inputs = model.createInputBuffers()
            outputs = model.createOutputBuffers()
        } catch (e: Throwable) {
            model.close()
            throw e
        }
    }

    /** I risultati, nell'ordine del modello. */
    fun run(input: FloatArray): List<FloatArray> {
        inputs[0].writeFloat(input)
        model.run(inputs, outputs)
        return outputs.map { it.readFloat() }
    }

    override fun close() {
        (inputs + outputs).forEach { it.close() }
        model.close()
    }

    private companion object {
        const val THREADS = 4
    }
}
