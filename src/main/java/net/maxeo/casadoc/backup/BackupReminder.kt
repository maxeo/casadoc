package net.maxeo.casadoc.backup

/** Quando ricordare di fare una copia, senza che lo si sia chiesto. I tempi in millisecondi, 0 se mai. */
object BackupReminder {
    const val DAY = 24 * 60 * 60 * 1000L
    private const val ENOUGH = 3

    /**
     * Ci sono almeno tre documenti, e da trenta giorni nessuna copia va bene ([covered]); se non ce n'è mai stata una, dopo una settimana dal
     * primo documento ([first]). Mai a chi l'ha spento ([off]), né prima di [quiet].
     */
    fun due(now: Long, documents: Int, first: Long, covered: Long, off: Boolean, quiet: Long): Boolean =
        !off && documents >= ENOUGH && now >= quiet && if (covered > 0) now - covered > 30 * DAY else first > 0 && now - first > 7 * DAY
}
