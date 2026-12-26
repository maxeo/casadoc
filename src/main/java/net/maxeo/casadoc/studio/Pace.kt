package net.maxeo.casadoc.studio

/**
 * Quanti dei pezzi sopra A riescono a muoversi insieme mentre si guarda l'anteprima: all'inizio tutti, e di meno quando il telefono resta indietro.
 * Almeno uno si muove sempre: con la sola striscia B non cambia mai niente. Senza Android.
 */
internal class Pace {
    @Volatile var budget = Int.MAX_VALUE
        private set
    @Volatile private var rested = true
    private var from = 0L
    private var fromTime = NEVER
    private var last = NEVER
    private var moving = 0
    private var frames = 0

    /** Il passo più corto fra due fotogrammi: quello del video quando non se ne salta nessuno. */
    private var step = Long.MAX_VALUE

    /**
     * Disegnato all'istante [now], in millisecondi, il fotogramma [time] del montaggio, in microsecondi, con [moving] pezzi che si muovevano. Si
     * guarda se il video va avanti come l'orologio e se si vedono tutti i suoi fotogrammi: quanto ci mette chi disegna non lo dice, perché la scheda
     * grafica lavora dopo.
     */
    fun drawn(now: Long, time: Long, moving: Int) {
        // appena partiti, dopo un salto o quando comincia un pezzo i decodificatori si stanno ancora avviando
        if (rested || moving != this.moving || time <= last || time - last > JUMP) {
            rested = false
            this.moving = moving
            last = time
            start(now + SETTLING)
            return
        }
        step = minOf(step, time - last)
        last = time
        if (now < from) return
        if (fromTime == NEVER) {
            from = now
            fromTime = time
            return
        }
        frames++
        val passed = now - from
        if (passed < WINDOW) return
        val speed = (time - fromTime) / 1000f / passed
        val seen = if (frames * 1000 >= SMOOTH * passed) 1f else step.toFloat() * frames / (time - fromTime)
        val kept = minOf(speed, seen)
        if (moving > 1 && kept < ENOUGH) limit(minOf(moving - 1, (moving * kept).toInt()))
        start(now)
        fromTime = time
    }

    /** Il video si è fermato, o riparte: il tempo passato intanto non conta. */
    fun rest() {
        rested = true
    }

    /** Non più di [most] insieme. */
    fun limit(most: Int) {
        budget = minOf(budget, most.coerceAtLeast(1))
    }

    private fun start(at: Long) {
        from = at
        fromTime = NEVER
        frames = 0
    }

    private companion object {
        const val NEVER = Long.MIN_VALUE / 2
        const val JUMP = 3_000_000L
        const val SETTLING = 700L
        const val WINDOW = 1_000L

        /** Con almeno questi fotogrammi al secondo non si vede andare a scatti. */
        const val SMOOTH = 18

        /** La parte del video che si deve riuscire a mostrare. */
        const val ENOUGH = .6f
    }
}
