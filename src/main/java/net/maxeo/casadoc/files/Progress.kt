package net.maxeo.casadoc.files

import java.util.concurrent.CancellationException

/** L'avanzamento di un'operazione lunga su dei file, che chi guarda può annullare. */
class Progress(private val show: (done: Long, total: Long, name: String) -> Unit = { _, _, _ -> }) {
    @Volatile private var cancelled = false
    private var worker: Thread? = null

    @Synchronized fun cancel() {
        cancelled = true
        worker?.interrupt()
    }

    /** Fa [block], che aspetta la rete: annullando si interrompe anche mentre è fermo ad aspettare. */
    fun <T> interruptible(block: () -> T): T {
        synchronized(this) { worker = Thread.currentThread() }
        try {
            return block()
        } catch (e: Exception) {
            throw if (cancelled) CancellationException() else e
        } finally {
            synchronized(this) { worker = null }
            // l'interruzione era per questo lavoro, non per il prossimo del thread
            Thread.interrupted()
        }
    }

    /** Fatti [done] byte su [total] (0 se non si sa), ora su [name]; lancia [CancellationException] se nel frattempo si è annullato. */
    fun step(done: Long, total: Long, name: String) {
        if (cancelled) throw CancellationException()
        show(done, total, name)
    }
}
