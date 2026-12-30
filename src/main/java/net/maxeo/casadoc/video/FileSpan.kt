package net.maxeo.casadoc.video

import kotlin.math.roundToInt

/**
 * Un tratto di un file messo nel montaggio, da [start] a [end] coi tempi del file, che va a [speed]. È l'unico posto che sa passare dal tempo del montaggio a
 * quello del file e indietro: chi ne ha bisogno chiede qui, e non somma da sé.
 *
 * I conti sono fra numeri interi, coi millesimi di [speed]. La durata si arrotonda per difetto: così le parti di un pezzo diviso non durano mai più di lui,
 * e nelle altre tracce non finiscono su quello che segue.
 */
interface FileSpan {
    val start: Long
    val end: Long

    /** Quante volte più veloce del file: sempre passata da [Speed.of]. */
    val speed: Float get() = 1f

    /** Quanto dura nel montaggio. */
    val length get() = Math.floorDiv((end - start) * Speed.UNIT, Speed.units(speed))

    /** Quanto file passa in [elapsed] di montaggio, anche negativo. */
    fun covers(elapsed: Long): Long = Math.floorDiv(elapsed * Speed.units(speed), Speed.UNIT)

    /** L'istante del file che si vede [elapsed] dopo l'inizio del tratto; alla fine proprio [end], senza resti. */
    fun fileAt(elapsed: Long): Long = if (elapsed == length) end else start + covers(elapsed)

    /** Come [fileAt], ma arrotondato in su: quello che resta da lì alla fine non dura più di quanto manca. */
    fun fileFrom(elapsed: Long): Long = if (elapsed == length) end else start - covers(-elapsed)

    /**
     * Quanto dopo l'inizio del tratto si vede l'istante [time] del file: il primo in cui c'è già. Da un istante del montaggio, passando dal file, a velocità
     * normale o più alta si torna allo stesso; più piano si può restare fino a tre milionesimi di secondo prima ([Speed.SLACK]).
     */
    fun elapsedAt(time: Long): Long = Speed.elapsed(time - start, speed).let { if (time <= end) minOf(it, length) else it }
}

/** La velocità di un pezzo, da [MIN] a [MAX], in millesimi. */
object Speed {
    const val MIN = .25f
    const val MAX = 4f

    /** I millesimi di 1. */
    internal const val UNIT = 1000L

    /** Quanto montaggio può stare in un microsecondo di file, alla velocità più bassa. */
    const val SLACK = 4L

    fun of(value: Float) = if (value.isFinite()) (value.coerceIn(MIN, MAX) * UNIT).roundToInt() / UNIT.toFloat() else 1f

    internal fun units(speed: Float) = (speed * UNIT).roundToInt().toLong()

    /** Quanto montaggio serve a far passare [file]: arrotondato in su, così il fotogramma che si chiede a quell'istante è già arrivato. */
    fun elapsed(file: Long, speed: Float): Long = -Math.floorDiv(-file * UNIT, units(speed))

    /** La più alta a cui [span] può andare senza diventare più corto di [Edits.SHORTEST]. */
    fun fastest(span: FileSpan): Float = of((span.end - span.start) / (Edits.SHORTEST / UNIT) / UNIT.toFloat())
}
