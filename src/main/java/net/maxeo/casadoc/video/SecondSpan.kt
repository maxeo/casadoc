package net.maxeo.casadoc.video

/**
 * La seconda ripresa lungo un pezzo: per [lead] non è ancora cominciata, poi si vede da [from] a [to] del suo file, e per [tail] è già finita.
 * La somma è sempre il tratto del pezzo: se no le riprese dei pezzi seguenti andrebbero fuori tempo. Tutto coi tempi dei file, che fra le due vanno insieme.
 */
data class SecondSpan(val lead: Long, val from: Long, val to: Long, val tail: Long) {
    val shown get() = to - from

    /** All'istante [local] del file, contato dall'inizio del pezzo, la seconda manca da troppo per tenere fermo il suo fotogramma: si vede solo la prima. */
    fun missing(local: Long) = shown == 0L || lead > HOLD && local < lead || tail > HOLD && local >= lead + shown

    companion object {
        /** Le due fotocamere non partono mai insieme: fino a qui il primo (o l'ultimo) fotogramma resta fermo, senza cambiare disposizione. */
        const val HOLD = 500_000L

        /** [fileLength] è la durata del secondo file; 0 se non si sa. Null se il pezzo non ha una seconda ripresa. */
        fun of(c: Clip, fileLength: Long): SecondSpan? {
            val s = c.second ?: return null
            val most = if (fileLength > 0) fileLength else Long.MAX_VALUE
            val from = (c.start + s.offset).coerceIn(0, most)
            val to = (c.end + s.offset).coerceIn(0, most)
            // un avanzo più corto di qualche fotogramma non si decodifica
            if (to - from < Edits.SHORTEST) return SecondSpan(c.end - c.start, 0, 0, 0)
            val lead = from - (c.start + s.offset)
            return SecondSpan(lead, from, to, c.end - c.start - lead - (to - from))
        }
    }
}
