package net.maxeo.casadoc.content

/** Quanto si può chiedere alla memoria di Java, che cambia da telefono a telefono. */
object MemoryBudget {
    /** Il limite dell'app in MB: lo mette l'app all'avvio, nelle prove si cambia a mano. */
    @Volatile var heapMb = 192

    /** Quante celle tenere, se un telefono con molta memoria ne regge [full]. */
    fun cells(full: Int) = when {
        heapMb >= 256 -> full
        heapMb >= 192 -> full / 2
        else -> full / 4
    }
}
