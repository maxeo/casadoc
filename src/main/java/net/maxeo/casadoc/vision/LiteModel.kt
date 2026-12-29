package net.maxeo.casadoc.vision

import android.content.res.AssetManager
import java.io.File
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.TensorBuffer
import java.io.Closeable

/** Un modello LiteRT con le sue memorie, tenute finché non si chiude. Solo il processore: la parte per la scheda grafica non è nell'app. */
internal class LiteModel private constructor(private val model: CompiledModel) : Closeable {
    /** Uno che è nell'app. */
    constructor(assets: AssetManager, name: String) : this(CompiledModel.create(assets, name, options()))

    /** Uno scaricato: va controllato prima. */
    constructor(file: File) : this(CompiledModel.create(file.path, options()))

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

    /** Un ingresso dopo l'altro; dà i risultati, nell'ordine del modello. */
    fun run(vararg input: FloatArray): List<FloatArray> {
        input.forEachIndexed { i, v -> inputs[i].writeFloat(v) }
        model.run(inputs, outputs)
        return outputs.map { it.readFloat() }
    }

    override fun close() {
        (inputs + outputs).forEach { it.close() }
        model.close()
    }

    private companion object {
        const val THREADS = 4
        fun options() = CompiledModel.Options(Accelerator.CPU).apply { cpuOptions = CompiledModel.CpuOptions(THREADS, null, null) }
    }
}
