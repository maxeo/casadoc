package net.maxeo.casadoc.video

import kotlin.math.abs

/**
 * Mette insieme il tempo del video e quello del microfono, che partono in momenti diversi: di ognuno si leggono coppie (a che punto è, istante di
 * [System.nanoTime]). Senza Android. [from] è dove parte il video nel montaggio, in µs; [rate] i campioni al secondo.
 */
class VoiceClock(private val from: Long, private val rate: Int) {
    // l'istante, in µs, in cui il video sarebbe stato allo zero del montaggio, e in cui si è registrato il primo campione
    private val video = ArrayList<Long>()
    private val sound = ArrayList<Long>()
    private var first: Long? = null

    /** Il video, che sta andando, è a [position]. */
    @Synchronized fun video(position: Long, nanos: Long) {
        // appena partito il lettore può restare fermo sul punto di partenza finché l'audio non esce davvero
        if (position <= from) return
        if (first == null) first = nanos / 1000 - position
        if (position - from >= SETTLE && video.size < READINGS) video += nanos / 1000 - position
    }

    /** Il campione [frame] è entrato nel microfono all'istante [nanos]. */
    @Synchronized fun sound(frame: Long, nanos: Long) {
        if (sound.size < READINGS) sound += nanos / 1000 - frame * 1_000_000 / rate
    }

    /** A che punto della registrazione il video è partito, in µs; negativo se è partito prima il video, null se uno dei due non si è mosso. */
    @Synchronized fun start(): Long? {
        val zero = video.middle() ?: first ?: return null
        return zero + from - (sound.middle() ?: return null)
    }

    // una lettura fatta in ritardo non deve spostare niente
    private fun List<Long>.middle() = if (isEmpty()) null else sorted()[size / 2]

    private companion object {
        const val SETTLE = 200_000L
        const val READINGS = 60
    }
}

/** Le registrazioni della voce fatte guardando il montaggio. */
object VoiceTakes {
    /**
     * [voice] con la registrazione partita quando il video era a [from]: [start] è a che punto del file il video è partito (vedi [VoiceClock]), [length]
     * quanto dura il file, [watched] quanto video si è visto registrando. Quello che va oltre la fine del video resta nel file. Null se è troppo corta.
     */
    fun place(p: VideoProject, voice: Sound, from: Long, start: Long, length: Long, watched: Long): Sound? {
        // col telefono in affanno il microfono può restare indietro, e il punto calcolato cade oltre la fine del file: meglio fuori posto che persa
        if (start > 0 && watched >= Edits.SHORTEST && length - start < Edits.SHORTEST) return place(p, voice, from, 0, length, 0)
        val at = from + maxOf(0, -start)
        val begin = maxOf(0, start)
        val end = minOf(length, begin + p.length - at)
        return if (end - begin < Edits.SHORTEST) null else voice.copy(at = at, start = begin, end = end)
    }

    /** Aggiunge [voice] nella prima traccia libera nel suo tratto e non muta, se no in una nuova; [instead] è quella che sostituisce. */
    fun add(p: VideoProject, voice: Sound, instead: String? = null) = SoundEdits.addHeard(without(p, instead), voice)

    /** Il montaggio senza la registrazione [id], come si guarda mentre la si rifà. */
    fun without(p: VideoProject, id: String?) = if (SoundEdits.find(p, id) == null) p else Tracks.compact(SoundEdits.remove(p, id!!))

    /** Se il video si è fermato perché è finito, e non per altro. */
    fun ended(p: VideoProject, position: Long) = abs(p.length - position) < 150_000 || position > p.length
}
