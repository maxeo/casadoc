package net.maxeo.casadoc.view.legacy

import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.powerpoint.Rgb
import net.maxeo.casadoc.view.powerpoint.model.Dash
import net.maxeo.casadoc.view.powerpoint.model.Stroke
import kotlin.math.abs

/** Lo schema di otto colori di una pagina: sfondo, testo, ombra, titolo, riempimento e tre in risalto, di cui il penultimo è dei collegamenti. */
internal class PptColors(private val scheme: List<Rgb>) {
    val text get() = scheme[1].css()
    val link get() = scheme[6].css()

    /** Il colore di un testo: il byte alto dice se è dello schema (0-7), scritto per esteso (0xFE) o non detto. */
    fun text(value: Int?): String? {
        val kind = (value ?: return null) ushr 24
        return if (kind < 8) scheme[kind].css() else if (kind == 0xFE) plain(value).css() else null
    }

    /** Il colore [value] di una forma; [fill] è quello del riempimento, da cui certi colori si ricavano. */
    fun drawing(value: Int, fill: Rgb? = null): Rgb = when {
        value ushr 24 and 0x08 != 0 -> scheme[value and 7]
        value ushr 24 and 0x10 != 0 -> system(value, fill ?: scheme[4])
        else -> plain(value)
    }

    private fun system(value: Int, fill: Rgb): Rgb {
        val base = when (value and 0xFF) {
            5 -> Rgb(255.0, 255.0, 255.0)
            in 0..0x18 -> if (value and 0xFF == 8 || value and 0xFF == 18) Rgb.BLACK else Rgb(192.0, 192.0, 192.0)
            else -> fill
        }
        val amount = (value ushr 16 and 0xFF) / 255.0
        return when (value ushr 8 and 0xF) {
            1 -> Rgb(base.r * amount, base.g * amount, base.b * amount)
            2 -> base.tint(amount)
            else -> base
        }
    }

    /** Il riempimento in CSS; null se non c'è. */
    fun fill(shape: PptShape, pictures: PptPictures, inherited: Boolean = true): String? {
        if (!shape.flag(0x1BF, 0x10, inherited, inherited)) return null
        val first = shape[0x181]?.let(::drawing) ?: Rgb(255.0, 255.0, 255.0)
        val second = shape[0x183]?.let { drawing(it, first) } ?: Rgb(255.0, 255.0, 255.0)
        val opacity = fraction(shape[0x182])
        return when (val kind = shape[0x180] ?: 0) {
            // di un'immagine ripetuta si vede la trama, le altre riempiono la forma
            2 -> shape[0x186]?.let(pictures::address)?.let { "url(\"$it\")" } ?: first.css(opacity)
            3 -> shape[0x186]?.let(pictures::address)?.let { "url(\"$it\") center / 100% 100% no-repeat" } ?: first.css(opacity)
            in 4..8 -> gradient(shape, kind, first, second, opacity, fraction(shape[0x184]))
            else -> first.css(opacity)
        }
    }

    private fun gradient(shape: PptShape, kind: Int, first: Rgb, second: Rgb, opacity: Double, secondOpacity: Double): String {
        val focus = (shape[0x18C] ?: 0).coerceIn(-100, 100)
        val own = shape.array(0x197, 2).orEmpty().take(MAX_STOPS).map { (color, at) -> drawing(color, first).css(opacity) to (at / 65536.0).coerceIn(0.0, 1.0) }
        val stops = if (own.size >= 2) own.sortedBy { it.second } else listOf(first.css(opacity) to 0.0, second.css(secondOpacity) to 1.0)
        fun line(list: List<Pair<String, Double>>) = list.joinToString { (color, at) -> "$color ${number(at * 100)}%" }
        // dai bordi al centro: il CSS conta dal centro
        if (kind == 5 || kind == 6) return "radial-gradient(ellipse at center, ${line(stops.reversed().map { (c, at) -> c to 1 - at })})"
        // il secondo colore sta nel punto detto dal fuoco, il primo ai due capi; se è negativo si scambiano
        val turned = if (focus < 0) stops.reversed().map { (c, at) -> c to 1 - at } else stops
        val middle = abs(focus) / 100.0
        val up = if (middle > 0) turned.map { (c, at) -> c to at * middle } else emptyList()
        val down = if (middle < 1) turned.reversed().map { (c, at) -> c to 1 - at * (1 - middle) } else emptyList()
        return "linear-gradient(${number(180 + (shape[0x18B] ?: 0) / 65536.0)}deg, ${line(up + down)})"
    }

    /** Il bordo; null se non c'è. */
    fun line(shape: PptShape, inherited: Boolean = true): Stroke? {
        if (!shape.flag(0x1FF, 0x08, inherited, inherited)) return null
        val fill = shape[0x181]?.let(::drawing)
        val color = shape[0x1C0]?.let { drawing(it, fill) } ?: Rgb.BLACK
        val dash = when (shape[0x1CE] ?: 0) {
            0 -> Dash.SOLID
            2, 5 -> Dash.DOTTED
            else -> Dash.DASHED
        }
        return Stroke(((shape[0x1CB] ?: 9525) / EMU).coerceIn(0.5, 500.0), color.css(fraction(shape[0x1C1])), dash)
    }

    companion object {
        const val EMU = 9525.0
        private const val MAX_STOPS = 50
        val STANDARD = PptColors(listOf(0xFFFFFF, 0, 0x808080, 0, 0x00CC99, 0x3333CC, 0xCCCCFF, 0xB2B2B2).map { Rgb((it shr 16).toDouble(), (it shr 8 and 0xFF).toDouble(), (it and 0xFF).toDouble()) })

        fun of(r: PptRecord): PptColors? = if (r.size < 32) null else PptColors(List(8) { plain(r.i32(it * 4)) })

        private fun plain(v: Int) = Rgb((v and 0xFF).toDouble(), (v shr 8 and 0xFF).toDouble(), (v shr 16 and 0xFF).toDouble())

        private fun fraction(v: Int?) = if (v == null) 1.0 else (v / 65536.0).coerceIn(0.0, 1.0)

        private fun number(n: Double) = Html.number(Math.round(n * 10) / 10.0)
    }
}
