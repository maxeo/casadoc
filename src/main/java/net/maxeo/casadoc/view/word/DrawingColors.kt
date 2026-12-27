package net.maxeo.casadoc.view.word

import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.powerpoint.Rgb
import net.maxeo.casadoc.view.powerpoint.chart.ChartColors
import net.maxeo.casadoc.view.word.model.Css

/** I colori dei disegni e dei grafici (DrawingML), coi nomi del tema del documento. */
internal class DrawingColors(private val theme: WordTheme, override val font: String?) : ChartColors {
    override val text = "#595959"

    /** [fill] è un riempimento o direttamente un colore, che può essere schiarito, scurito o trasparente. */
    override fun resolve(fill: XmlNode?): String? {
        val node = fill?.takeIf { it.name in COLORS } ?: fill?.children?.firstOrNull { it.name in COLORS } ?: return null
        val hex = when (node.name) {
            "srgbClr" -> Css.hex(node["val"])
            "sysClr" -> Css.hex(node["lastClr"])
            "prstClr" -> PRESETS[node["val"]]
            else -> theme.color(node["val"])
        } ?: return null
        fun part(name: String) = node.value(name)?.toDoubleOrNull()?.div(100_000)
        var rgb = Rgb.parse(hex)
        part("tint")?.let { rgb = rgb?.lighter(it) }
        part("shade")?.let { rgb = rgb?.darker(it) }
        return Css.faded(light(rgb?.css() ?: hex, part("lumMod") ?: 1.0, part("lumOff") ?: 0.0), part("alpha"))
    }

    // finiti i sei colori del tema si ricomincia, prima più scuri e poi più chiari
    override fun series(index: Int): String {
        val color = theme.color("accent${index % 6 + 1}") ?: OFFICE[index % 6]
        return when (index / 6 % 3) {
            0 -> color
            1 -> light(color, 0.6, 0.0)
            else -> light(color, 0.6, 0.4)
        }
    }

    private fun light(hex: String, times: Double, plus: Double): String =
        if (times == 1.0 && plus == 0.0) hex else hex.drop(1).chunked(2).joinToString("", "#") { "%02x".format((it.toInt(16) * times + plus * 255).toInt().coerceIn(0, 255)) }

    private companion object {
        val COLORS = setOf("srgbClr", "schemeClr", "sysClr", "prstClr")

        // i nomi che si incontrano davvero: Word li usa per il nero dei contorni
        val PRESETS = mapOf("black" to "#000000", "white" to "#ffffff", "red" to "#ff0000", "green" to "#008000", "blue" to "#0000ff", "yellow" to "#ffff00", "gray" to "#808080")
        val OFFICE = listOf("#4472c4", "#ed7d31", "#a5a5a5", "#ffc000", "#5b9bd5", "#70ad47")
    }
}
