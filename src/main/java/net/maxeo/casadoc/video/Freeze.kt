package net.maxeo.casadoc.video

import java.io.File

/**
 * Il fermo immagine: il fotogramma sotto l'indicatore diventa una foto di [LENGTH], lì. La foto si salva com'è nel file, senza niente sopra: giro,
 * inquadratura, effetti e seconda ripresa di quell'istante passano al pezzo nuovo, che così si cambiano ancora e non si fanno due volte.
 */
object Freeze {
    const val LENGTH = 2_000_000L

    /** Poco più di un fotogramma: quanto prima della fine di un file si prende l'ultimo. */
    private const val FRAME = 34_000L

    /**
     * Che cosa si fotografa fermando [p] ad [at]: il pezzo [index] al suo istante [time] del file e, con due riprese, l'altra al suo [other] (null se
     * non ha niente da far vedere).
     */
    data class Point(val index: Int, val id: String, val file: File, val time: Long, val other: Long?)

    /** Null se sotto [at] non c'è un video di A. [otherLength] è la durata del file dell'altra ripresa; 0 se non si sa. */
    fun point(p: VideoProject, at: Long, otherLength: Long = 0): Point? {
        val i = Edits.clipAt(p, at)
        val c = p.clips.getOrNull(i)?.takeIf { !it.still } ?: return null
        val time = c.fileAt((at - p.starts[i]).coerceIn(0, c.length)).coerceIn(c.start, maxOf(c.start, c.end - 1))
        val other = c.second?.let { s ->
            val span = SecondSpan.of(c, otherLength)!!
            if (span.shown == 0L) null else (time + s.offset).coerceIn(span.from, maxOf(span.from, span.to - FRAME))
        }
        return Point(i, c.id, c.file, time, other)
    }

    /**
     * [p] col fermo ad [at]: [picture] è il fotogramma di [point], [other] quello dell'altra ripresa. Il pezzo si divide lì; agli estremi, dove una
     * delle due parti sarebbe troppo corta, il fermo entra prima o dopo di lui. Null se non c'è niente da fermare.
     */
    fun insert(p: VideoProject, at: Long, picture: File, other: File?, otherLength: Long, newId: () -> String): VideoProject? {
        val point = point(p, at, otherLength) ?: return null
        val c = p.clips[point.index]
        val still = picture(c, point.time, picture, other, otherLength, newId())
        val cut = Edits.split(p, at, newId)
        if (cut != null) return Edits.insert(cut, point.index + 1, listOf(still))
        val first = (at - p.starts[point.index]) < c.length / 2
        return Edits.insert(p, if (first) point.index else point.index + 1, listOf(still))
    }

    private fun picture(c: Clip, time: Long, picture: File, other: File?, otherLength: Long, id: String): Clip {
        // valgono per tutta la foto, anche se poi la si allunga
        fun List<Effect>.always() = at(time).map { it.during(0, Edits.MAX_STILL) }
        var framing = c.framing?.let { FramingTrack(it.at(time), emptyList()) }
        var second: SecondView? = null
        c.second?.let { s ->
            var look = s.lookAt(time)
            if (SecondSpan.of(c, otherLength)!!.missing(time - c.start)) look = look.copy(layout = PairLayout.FIRST)
            if (other != null) second = SecondView(other, 0, look, effects = s.effects?.always())
                .let { view -> s.pose?.let { view.copy(pose = it) } ?: view }
            else framing = look.first.takeIf { it != Framing() }?.let { FramingTrack(it, emptyList()) }
        }
        return Clip(id, picture, 0, LENGTH, still = true, second = second, effects = c.effects.always(), framing = framing, pose = c.pose)
    }
}
