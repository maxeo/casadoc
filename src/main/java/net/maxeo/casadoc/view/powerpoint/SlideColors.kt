package net.maxeo.casadoc.view.powerpoint

import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.ooxml.XmlNode
import kotlin.math.pow
import kotlin.math.roundToInt

/** Un colore in componenti 0-255. */
internal class Rgb(val r: Double, val g: Double, val b: Double) {
    fun css(alpha: Double = 1.0): String {
        val (ri, gi, bi) = listOf(r, g, b).map { it.coerceIn(0.0, 255.0).roundToInt() }
        return if (alpha >= 1) "#" + (1 shl 24 or (ri shl 16) or (gi shl 8) or bi).toString(16).drop(1) else "rgba($ri,$gi,$bi,${Html.number(alpha)})"
    }

    /** La quota [amount] di questo colore su bianco, come nei vecchi ppt. */
    fun tint(amount: Double) = Rgb(r * amount + 255 * (1 - amount), g * amount + 255 * (1 - amount), b * amount + 255 * (1 - amount))

    /** La quota [amount] di questo colore su bianco come la calcola Office da OOXML in poi: sulla luce, non sui numeri scritti. */
    fun lighter(amount: Double) = light { it * amount + 1 - amount }

    /** La quota [amount] di questo colore su nero, sempre sulla luce. */
    fun darker(amount: Double) = light { it * amount }

    private fun light(change: (Double) -> Double): Rgb {
        fun lit(c: Double) = (c / 255).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        fun written(c: Double) = c.coerceIn(0.0, 1.0).let { 255 * if (it <= 0.0031308) it * 12.92 else 1.055 * it.pow(1 / 2.4) - 0.055 }
        return Rgb(written(change(lit(r))), written(change(lit(g))), written(change(lit(b))))
    }

    companion object {
        val BLACK = Rgb(0.0, 0.0, 0.0)

        /** Da sei cifre esadecimali, con o senza «#»; null se è altro. */
        fun parse(hex: String?): Rgb? {
            val digits = hex?.removePrefix("#") ?: return null
            if (digits.length != 6 || digits.any { Character.digit(it, 16) < 0 }) return null
            val n = digits.toInt(16)
            return Rgb((n shr 16 and 0xFF).toDouble(), (n shr 8 and 0xFF).toDouble(), (n and 0xFF).toDouble())
        }
    }
}

/**
 * I colori di una slide in CSS: diretti, di sistema e di schema, che passano dalla mappa ([colorMap], `clrMap`) e dal tema
 * ([colorScheme], `clrScheme`), con le loro trasformazioni.
 */
internal class SlideColors(colorScheme: XmlNode?, colorMap: XmlNode?) {
    private val theme = HashMap<String, Rgb>()
    private val map = hashMapOf("bg1" to "lt1", "tx1" to "dk1", "bg2" to "lt2", "tx2" to "dk2")

    init {
        colorScheme?.children?.forEach { entry ->
            entry.children.firstOrNull()?.let { if (it.name == "sysClr") system(it) else Rgb.parse(it["val"]) }?.let { theme[entry.name] = it }
        }
        colorMap?.attributeNames?.forEach { map[it] = colorMap[it].orEmpty() }
    }

    /** Il colore scritto in [color]; null se non è un colore. [placeholder] è quello che prende `phClr`, dai riferimenti di stile. */
    fun resolve(color: XmlNode?, placeholder: String? = null): String? {
        var rgb = color?.let { base(it, placeholder) } ?: return null
        var alpha = 1.0
        for (m in color.children) {
            val v = (m.long("val") ?: 0) / 100_000.0
            when (m.name) {
                "alpha" -> alpha = v.coerceIn(0.0, 1.0)
                "lumMod" -> rgb = adjust(rgb) { h, s, l -> Triple(h, s, l * v) }
                "lumOff" -> rgb = adjust(rgb) { h, s, l -> Triple(h, s, l + v) }
                "satMod" -> rgb = adjust(rgb) { h, s, l -> Triple(h, s * v, l) }
                "tint" -> rgb = rgb.lighter(v)
                "shade" -> rgb = rgb.darker(v)
            }
        }
        return rgb.css(alpha)
    }

    /** Il primo colore dentro [parent] (`solidFill`, `fontRef`, `lnRef`…). */
    fun first(parent: XmlNode?, placeholder: String? = null): String? = parent?.children?.firstNotNullOfOrNull { resolve(it, placeholder) }

    /** Un colore del tema (`accent1`) o della mappa (`tx1`). */
    fun scheme(name: String): String? = schemeRgb(name)?.css()

    private fun schemeRgb(name: String) = theme[map[name].orEmpty().ifEmpty { name }]

    private fun base(color: XmlNode, placeholder: String?): Rgb? = when (color.name) {
        "srgbClr" -> Rgb.parse(color["val"])
        "sysClr" -> system(color)
        "prstClr" -> PRESETS[color["val"]?.lowercase()] ?: Rgb.BLACK
        "schemeClr" -> if (color["val"] == "phClr") Rgb.parse(placeholder) ?: Rgb.BLACK else color["val"]?.let(::schemeRgb)
        else -> null
    }

    private fun system(color: XmlNode): Rgb? = Rgb.parse(color["lastClr"]) ?: when (color["val"]) {
        "windowText" -> Rgb.BLACK
        "window" -> Rgb(255.0, 255.0, 255.0)
        else -> null
    }

    private fun adjust(c: Rgb, change: (Double, Double, Double) -> Triple<Double, Double, Double>): Rgb {
        val (r, g, b) = Triple(c.r / 255, c.g / 255, c.b / 255)
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val d = max - min
        val light = (max + min) / 2
        val saturation = if (d == 0.0) 0.0 else if (light > 0.5) d / (2 - max - min) else d / (max + min)
        val hue = when {
            d == 0.0 -> 0.0
            max == r -> (g - b) / d + if (g < b) 6 else 0
            max == g -> (b - r) / d + 2
            else -> (r - g) / d + 4
        } / 6
        val (h, s1, l1) = change(hue, saturation, light)
        val s = s1.coerceIn(0.0, 1.0)
        val l = l1.coerceIn(0.0, 1.0)
        val q = if (l < 0.5) l * (1 + s) else l + s - l * s
        val p = 2 * l - q
        fun channel(at: Double): Double {
            val t = if (at < 0) at + 1 else if (at > 1) at - 1 else at
            return 255 * when {
                t < 1.0 / 6 -> p + (q - p) * 6 * t
                t < 0.5 -> q
                t < 2.0 / 3 -> p + (q - p) * (2.0 / 3 - t) * 6
                else -> p
            }
        }
        return Rgb(channel(h + 1.0 / 3), channel(h), channel(h - 1.0 / 3))
    }

    private companion object {
        val PRESETS = mapOf(
            "black" to "000000", "white" to "FFFFFF", "red" to "FF0000", "green" to "008000", "blue" to "0000FF", "yellow" to "FFFF00",
            "gray" to "808080", "grey" to "808080", "orange" to "FFA500", "purple" to "800080", "cyan" to "00FFFF", "magenta" to "FF00FF",
            "darkblue" to "00008B", "darkred" to "8B0000", "darkgreen" to "006400", "lightgray" to "D3D3D3", "lightgrey" to "D3D3D3",
        ).mapValues { Rgb.parse(it.value)!! }
    }
}
