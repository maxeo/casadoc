package net.maxeo.casadoc.retouch

import java.util.Locale

/** Il pezzo di video che si tiene, in microsecondi: da [start] compreso a [end] escluso, su [length]. */
data class TrimRange(val start: Long, val end: Long, val length: Long) {
    val kept get() = end - start
    val whole get() = start == 0L && end == length

    fun withStart(at: Long) = copy(start = at.coerceIn(0, maxOf(0, end - LEAST)))
    fun withEnd(at: Long) = copy(end = at.coerceIn(minOf(length, start + LEAST), length))

    fun shiftedBy(delta: Long): TrimRange {
        val shift = delta.coerceIn(-start, length - end)
        return copy(start = start + shift, end = end + shift)
    }

    companion object {
        /** Meno di così non è un video. */
        const val LEAST = 200_000L

        /** «1:02,4», «1:00:05,0»: minuti, secondi e decimi. */
        fun clock(us: Long, locale: Locale): String {
            val tenths = (us + 50_000) / 100_000
            val seconds = String.format(locale, "%.1f", tenths % 600 / 10.0).padStart(4, '0')
            val minutes = tenths / 600
            return if (minutes < 60) "$minutes:$seconds" else "${minutes / 60}:${"${minutes % 60}".padStart(2, '0')}:$seconds"
        }

        /** L'istante del fotogramma dopo [at], o prima se non [forward], fra quelli di [frames]; null se non c'è. */
        fun next(frames: List<Long>, at: Long, forward: Boolean): Long? {
            // gli istanti scritti nei file sono arrotondati
            return if (forward) frames.filter { it > at + 500 }.minOrNull() else frames.filter { it < at - 500 }.maxOrNull()
        }
    }
}
