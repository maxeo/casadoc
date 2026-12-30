package net.maxeo.casadoc.video

/**
 * Le dissolvenze agli estremi, dal nero (o dal silenzio) e verso il nero: del video intero, coi tempi del montaggio, e di ogni audio sotto, coi tempi dal
 * suo inizio. Le durate sono quelle chieste; qui si sa quanto valgono davvero.
 */
object Fades {
    /** Quanto dura, se non la si cambia. */
    const val DEFAULT = 1_000_000L

    /** Quelle fra cui si sceglie. */
    val LENGTHS = listOf(500_000L, 1_000_000L, 2_000_000L)

    /** Di più non se ne leggono. */
    const val MAX = 10_000_000L

    /**
     * Le durate vere di [fadeIn] e [fadeOut] in qualcosa lungo [total]: se insieme non ci stanno si accorciano tutte e due, in proporzione, così
     * non si accavallano.
     */
    fun fit(total: Long, fadeIn: Long, fadeOut: Long): Pair<Long, Long> {
        val head = fadeIn.coerceIn(0, MAX)
        val tail = fadeOut.coerceIn(0, MAX)
        if (total <= 0) return 0L to 0L
        if (head + tail <= total) return head to tail
        // qui total è meno di due volte MAX: il prodotto non trabocca
        val first = total * head / (head + tail)
        return first to total - first
    }

    /**
     * Quanto si vede, o si sente, all'istante [time] di qualcosa lungo [total], da 0 a 1. [fadeIn] e [fadeOut] sono quelle di [fit]; allo zero in fondo si
     * arriva [early] prima della fine: l'ultimo fotogramma di un video comincia prima che il video finisca, e dev'essere già nero.
     */
    fun level(time: Long, total: Long, fadeIn: Long, fadeOut: Long, early: Long = 0): Float {
        var level = 1f
        if (fadeIn > 0 && time < fadeIn) level = time.toFloat() / fadeIn
        if (fadeOut > 0 && time > total - fadeOut) {
            val last = minOf(early, fadeOut / 4)
            level = minOf(level, (total - last - time).toFloat() / (fadeOut - last))
        }
        return level.coerceIn(0f, 1f)
    }
}
