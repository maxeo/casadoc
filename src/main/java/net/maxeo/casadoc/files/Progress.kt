package net.maxeo.casadoc.files

import java.util.concurrent.CancellationException

/** L'avanzamento di un'operazione lunga su dei file, che chi guarda può annullare. */
class Progress(private val show: (done: Long, total: Long, name: String) -> Unit = { _, _, _ -> }) {
    @Volatile private var cancelled = false

    fun cancel() {
        cancelled = true
    }

    /** Fatti [done] byte su [total] (0 se non si sa), ora su [name]; lancia [CancellationException] se nel frattempo si è annullato. */
    fun step(done: Long, total: Long, name: String) {
        if (cancelled) throw CancellationException()
        show(done, total, name)
    }
}
