package net.maxeo.casadoc.camera

/** Quanto dura una ripresa, senza le sue pause; gli istanti sono millisecondi di uno stesso orologio. */
internal class TakeClock(start: Long) {
    private var since = start
    private var counted = 0L
    var paused = false
        private set

    fun pause(now: Long): Boolean {
        if (paused) return false
        counted += now - since
        paused = true
        return true
    }

    fun resume(now: Long): Boolean {
        if (!paused) return false
        since = now
        paused = false
        return true
    }

    fun elapsed(now: Long) = if (paused) counted else counted + now - since
}

/** L'ultimo tocco su Pausa o Riprendi: se arriva mentre non si può fermare o riprendere, resta qui finché si può. */
internal class PauseWish {
    private var wanted: Boolean? = null

    fun ask(on: Boolean) { wanted = on }

    fun forget() { wanted = null }

    /**
     * Che cosa fare adesso, una volta sola; null se niente, o se bisogna ancora aspettare. [first] e [other] dicono se la prima e la
     * seconda hanno già dato un fotogramma: fermato prima, un filmato comincerebbe alla ripresa, sfasato rispetto all'altro.
     */
    fun take(paused: Boolean, second: Second, first: Boolean, other: Boolean): Boolean? {
        val on = wanted ?: return null
        if (on != paused) {
            if (second == Second.STARTING || second == Second.STOPPING) return null
            if (on && (!first || second == Second.ON && !other)) return null
        }
        wanted = null
        return on.takeIf { it != paused }
    }
}

/**
 * Le pause di un filmato, in nanosecondi del sensore. MediaRecorder le toglie dal file ma lascia [KEPT] per non accavallare i fotogrammi.
 * Ogni registratore ha le sue: con due fotocamere non si fermano nello stesso istante.
 */
internal class Pauses {
    private class Pause(val from: Long, var to: Long)

    private val all = ArrayList<Pause>()

    fun pause(ns: Long) { all += Pause(ns, Long.MAX_VALUE) }

    fun resume(ns: Long) { all.lastOrNull()?.let { if (it.to == Long.MAX_VALUE) it.to = maxOf(ns, it.from) } }

    /** Quanto del file manca prima di [ns]. */
    private fun removed(ns: Long) = all.sumOf { if (it.to > ns) 0L else (it.to - it.from - KEPT).coerceAtLeast(0) }

    /** L'istante [ns] come se la ripresa non si fosse mai fermata; dentro una pausa vale il suo inizio. */
    fun recorded(ns: Long): Long {
        val inside = all.firstOrNull { ns > it.from && ns < it.to }
        val at = inside?.from ?: ns
        return at - removed(at)
    }

    /** Dove si riprende, in tempo del sensore. */
    val resumes get() = all.map { it.to }.filter { it != Long.MAX_VALUE }

    companion object {
        const val KEPT = 30_000_000L
    }
}
