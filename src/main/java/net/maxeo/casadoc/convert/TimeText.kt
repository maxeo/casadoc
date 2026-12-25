package net.maxeo.casadoc.convert

/** Un momento scritto a mano: «83», «1:23», «1:02:03,5». */
object TimeText {
    /** In millisecondi; null se non è un tempo. Vuoto è zero. */
    fun parse(text: String): Long? {
        val parts = text.trim().replace(',', '.').ifEmpty { return 0 }.split(':')
        if (parts.size > 3 || parts.dropLast(1).any { p -> p.isEmpty() || p.length > 4 || p.any { it !in '0'..'9' } }) return null
        if (!SECONDS.matches(parts.last())) return null
        val seconds = parts.last().toDouble()
        // dopo i minuti i secondi non arrivano a sessanta
        if (parts.size > 1 && seconds >= 60 || parts.size == 3 && parts[1].toInt() >= 60) return null
        return parts.dropLast(1).fold(0L) { sum, p -> sum * 60 + p.toLong() } * 60_000 + Math.round(seconds * 1000)
    }

    private val SECONDS = Regex("[0-9]{1,6}(\\.[0-9]{0,3})?")
}
