package net.maxeo.casadoc.video

/**
 * Un tratto di un file messo nel montaggio, da [start] a [end] coi tempi del file. È l'unico posto che sa passare dal tempo del montaggio a quello del file e
 * indietro: chi ne ha bisogno chiede qui, e non somma da sé.
 */
interface FileSpan {
    val start: Long
    val end: Long

    /** Quanto dura nel montaggio. */
    val length get() = end - start

    /** Quanto file passa in [elapsed] di montaggio, anche negativo. */
    fun covers(elapsed: Long): Long = elapsed

    /** L'istante del file che si vede [elapsed] dopo l'inizio del tratto. */
    fun fileAt(elapsed: Long): Long = start + covers(elapsed)

    /** Quanto dopo l'inizio del tratto si vede l'istante [time] del file. */
    fun elapsedAt(time: Long): Long = time - start
}
