package net.maxeo.casadoc.ui

import android.text.format.DateFormat
import net.maxeo.casadoc.l10n.Formats
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.ceil

/** Che cosa c'è in un punto di un elenco lungo: [label] si legge accanto alla linguetta, [group] lungo il bordo dove comincia (null: non si scrive). */
data class ScrollMark(val label: String, val group: String?)

/** Le scritte di [FastScroller] per ogni ordine. */
class ScrollMarks {
    // il mese abbreviato e l'anno, nell'ordine della lingua
    private val month = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(Formats.locale, "yMMM"), Formats.locale)
    private val zone = ZoneId.systemDefault()

    fun date(d: YearMonth) = ScrollMark(d.atDay(1).format(month).replaceFirstChar { it.titlecase(Formats.locale) }, "${d.year}")
    fun date(millis: Long): ScrollMark? = if (millis <= 0) null else date(YearMonth.from(Instant.ofEpochMilli(millis).atZone(zone)))
    fun date(iso: String?): ScrollMark? = iso?.let { runCatching { YearMonth.from(LocalDate.parse(it.take(10))) }.getOrNull() }?.let(::date)
    fun size(bytes: Long) = ScrollMark(sizeText(bytes), null)
    fun plain(text: String) = ScrollMark(text, text)

    fun name(name: String) = plain(initial(name))

    companion object {
        /** La lettera con cui comincia, senza accento; «#» per numeri e segni. */
        fun initial(name: String): String {
            val s = name.trimStart()
            if (s.isEmpty() || !Character.isLetter(s.codePointAt(0))) return "#"
            val first = String(Character.toChars(s.codePointAt(0)))
            // togliere i segni a una sillaba coreana o giapponese ne farebbe un'altra
            if (Character.UnicodeScript.of(s.codePointAt(0)) != Character.UnicodeScript.LATIN) return first.uppercase(Formats.locale)
            return Normalizer.normalize(first, Normalizer.Form.NFD).take(1).uppercase(Formats.locale)
        }
    }
}

/**
 * Le misure di una griglia lunga: [total] voci in [columns] colonne, le prime [lead] larghe quanto lo schermo, con righe alte circa [row] punti in
 * uno spazio di [view]. [fraction][line] e [place] vanno da una riga a un punto fra 0 e 1, e ritorno.
 */
class ScrollTrack(val total: Int, val lead: Int, val columns: Int, val row: Float, val view: Float) {
    private val lines = lead + ceil((total - lead).coerceAtLeast(0) / columns.toFloat())
    private val shown = view / row
    private val span = (lines - shown).coerceAtLeast(1f)

    /** Abbastanza lunga da volere la linguetta: più di quattro schermate. */
    val long get() = lines > shown * 4

    fun lineOf(index: Int): Int = if (index < lead) index else lead + (index - lead) / columns
    fun fraction(line: Float): Float = (line / span).coerceIn(0f, 1f)

    /** La prima voce da mostrare a [fraction], e quanti punti della sua riga sono già passati. */
    fun place(fraction: Float): Pair<Int, Int> {
        if (fraction >= 1f) return (total - 1).coerceAtLeast(0) to 0
        val line = fraction * span
        val whole = line.toInt()
        val index = if (whole < lead) whole else lead + (whole - lead) * columns
        return index.coerceIn(0, (total - 1).coerceAtLeast(0)) to ((line - whole) * row).toInt()
    }
}
