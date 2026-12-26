package net.maxeo.casadoc.pages

import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot

/** Un punto della foto in parti della larghezza e dell'altezza, da 0 a 1. */
data class Spot(val x: Double, val y: Double)

/**
 * Gli angoli del foglio sulla foto raddrizzata secondo l'EXIF e non ancora girata: in alto a sinistra, in alto a destra, in basso a destra,
 * in basso a sinistra, in parti della foto.
 */
data class Corners(val points: List<Spot>) {
    init {
        require(points.size == 4)
    }

    /** Tutta la foto: niente da ritagliare. */
    val whole get() = points.zip(WHOLE.points).all { (a, b) -> abs(a.x - b.x) < 1e-4 && abs(a.y - b.y) < 1e-4 }

    /** Va bene come foglio su una foto di [width] × [height]: non incrociato, non piegato verso l'interno, non minuscolo. */
    fun usable(width: Int, height: Int): Boolean {
        val p = points.map { Spot(it.x * width, it.y * height) }
        val turns = (0 until 4).map { i -> cross(p[i], p[(i + 1) % 4], p[(i + 2) % 4]) }
        if (!(turns.all { it > 0 } || turns.all { it < 0 })) return false
        val short = minOf(width, height).toDouble()
        if ((0 until 4).any { i -> hypot(p[i].x - p[(i + 1) % 4].x, p[i].y - p[(i + 1) % 4].y) < short * 0.06 }) return false
        return area(p) >= width.toDouble() * height * 0.02
    }

    /** Gli stessi punti in ordine: in alto a sinistra e poi in senso orario, anche se trascinandoli si sono scambiati di posto. */
    fun ordered(): Corners {
        val cx = points.sumOf { it.x } / 4
        val cy = points.sumOf { it.y } / 4
        val around = points.sortedBy { kotlin.math.atan2(it.y - cy, it.x - cx) }
        val start = around.indices.minBy { around[it].x + around[it].y }
        return Corners(List(4) { around[(start + it) % 4] })
    }

    fun encoded() = points.joinToString(",") { String.format(Locale.ROOT, "%.5f,%.5f", it.x, it.y) }

    companion object {
        val WHOLE = Corners(listOf(Spot(0.0, 0.0), Spot(1.0, 0.0), Spot(1.0, 1.0), Spot(0.0, 1.0)))

        fun decode(text: String): Corners? = text.split(',').mapNotNull { it.toDoubleOrNull() }.takeIf { it.size == 8 }
            ?.let { v -> Corners(List(4) { Spot(v[it * 2].coerceIn(0.0, 1.0), v[it * 2 + 1].coerceIn(0.0, 1.0)) }) }

        private fun cross(a: Spot, b: Spot, c: Spot) = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)

        internal fun area(p: List<Spot>) = abs((0 until p.size).sumOf { i -> p[i].x * p[(i + 1) % p.size].y - p[(i + 1) % p.size].x * p[i].y }) / 2
    }
}

/** Come esce una pagina: carta e ombre tolte, grigi, o bianco e nero; l'originale lascia i colori della foto. */
enum class Appearance(val code: String) { ORIGINAL("o"), DOCUMENT("d"), GREY("g"), BLACK_WHITE("b") }

/** Le regolazioni di una pagina, fuorché il giro. [light] e [contrast] vanno da -1 a 1, e 0 è com'era. */
data class PageLook(val corners: Corners? = null, val appearance: Appearance = Appearance.ORIGINAL, val light: Float = 0f, val contrast: Float = 0f) {
    /** Non cambia niente: la pagina esce com'è sempre uscita. */
    val plain get() = (corners == null || corners.whole) && appearance == Appearance.ORIGINAL && light == 0f && contrast == 0f

    fun sameStyle(other: PageLook) = appearance == other.appearance && light == other.light && contrast == other.contrast

    /** Lo stesso aspetto di [other], col ritaglio di questa. */
    fun styledAs(other: PageLook) = copy(appearance = other.appearance, light = other.light, contrast = other.contrast)

    /** Le parole da scrivere nella bozza, dopo giro e nome del file; vuoto se non c'è niente. */
    fun encoded(): String = buildList {
        if (corners != null && !corners.whole) add("q=${corners.encoded()}")
        if (appearance != Appearance.ORIGINAL) add("a=${appearance.code}")
        if (light != 0f) add(String.format(Locale.ROOT, "l=%.3f", light))
        if (contrast != 0f) add(String.format(Locale.ROOT, "c=%.3f", contrast))
    }.joinToString(" ")

    companion object {
        /** Dalle parole della bozza; quelle che non si conoscono si saltano. */
        fun decode(words: List<String>): PageLook {
            var look = PageLook()
            for (w in words) {
                val value = w.substringAfter('=', "")
                look = when (w.substringBefore('=')) {
                    "q" -> look.copy(corners = Corners.decode(value))
                    "a" -> look.copy(appearance = Appearance.entries.firstOrNull { it.code == value } ?: Appearance.ORIGINAL)
                    "l" -> look.copy(light = value.toFloatOrNull()?.coerceIn(-1f, 1f) ?: 0f)
                    "c" -> look.copy(contrast = value.toFloatOrNull()?.coerceIn(-1f, 1f) ?: 0f)
                    else -> look
                }
            }
            return look
        }
    }
}

/** Una riga della bozza: «gradi nome», e dopo le regolazioni se ce ne sono. Le bozze di prima, con le sole due parole, si leggono uguali. */
data class DraftPage(val turn: Int, val name: String, val look: PageLook = PageLook()) {
    fun encoded() = listOf("$turn", name, look.encoded()).filter { it.isNotEmpty() }.joinToString(" ")

    companion object {
        fun decode(line: String): DraftPage? {
            val words = line.trim().split(' ').filter { it.isNotEmpty() }
            val turn = words.getOrNull(0)?.toIntOrNull() ?: return null
            val name = words.getOrNull(1) ?: return null
            return DraftPage(((turn % 360) + 360) % 360 / 90 * 90, name, PageLook.decode(words.drop(2)))
        }
    }
}
