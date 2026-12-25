package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.odf.OdpStyles.Companion.property
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.powerpoint.model.Dash
import net.maxeo.casadoc.view.powerpoint.model.Stroke

/** Riempimenti e bordi in CSS. */
internal object OdpFills {
    /** Lo sfondo scritto nel gruppo [group] degli stili [chain]; null se non c'è. */
    fun fill(chain: List<XmlNode>, group: String, styles: OdpStyles, file: OdpFile): String? {
        fun own(attribute: String) = chain.property(group, attribute)
        val opacity = OdfUnits.percent(own("opacity")) ?: 1.0
        return when (own("fill")) {
            "solid" -> OdfUnits.color(own("fill-color") ?: "#729fcf", opacity)
            "gradient" -> styles.find("gradient", own("fill-gradient-name"))?.let { gradient(it, opacity) }
            "bitmap" -> styles.find("fill-image", own("fill-image-name"))?.let(file::image)?.let { "url(\"$it\")" + if (own("repeat").let { r -> r == null || r == "repeat" }) "" else " center / 100% 100% no-repeat" }
            // del tratteggio si tiene il colore del fondo, o delle righe
            "hatch" -> if (own("fill-hatch-solid") == "true") OdfUnits.color(own("fill-color"), opacity) else OdfUnits.color(styles.find("hatch", own("fill-hatch-name"))?.get("color"), opacity * 0.3)
            else -> null
        }
    }

    private fun gradient(g: XmlNode, opacity: Double): String? {
        val border = (OdfUnits.percent(g["border"]) ?: 0.0).coerceIn(0.0, 1.0) * 100
        val stops = g.children("gradient-stop").mapNotNull { s -> OdfUnits.color(s["color-value"], opacity)?.let { it to (s.double("offset") ?: 0.0) } }
            .ifEmpty { listOfNotNull(OdfUnits.color(g["start-color"], opacity)?.let { it to 0.0 }, OdfUnits.color(g["end-color"], opacity)?.let { it to 1.0 }) }.take(MAX_STOPS)
        if (stops.size < 2) return stops.firstOrNull()?.first
        fun at(list: List<Pair<String, Double>>, place: (Double) -> Double) = list.joinToString { (color, offset) -> "$color ${Html.number(place(offset.coerceIn(0.0, 1.0)))}%" }
        // in OpenDocument l'angolo gira in senso antiorario e zero va dall'alto in basso
        val angle = Html.number(180 - OdfUnits.gradientAngle(g["angle"]))
        return when (g["style"]) {
            null, "linear" -> "linear-gradient(${angle}deg, ${at(stops) { border + it * (100 - border) }})"
            // il colore finale sta nel mezzo
            "axial" -> "linear-gradient(${angle}deg, ${at(stops) { (border + it * (100 - border)) / 2 }}, ${at(stops.reversed()) { 100 - (border + it * (100 - border)) / 2 }})"
            // qui si parte dal bordo e si arriva al centro
            else -> "radial-gradient(${if (g["style"] == "radial") "circle" else "ellipse"} at ${place(g["cx"])} ${place(g["cy"])}, ${at(stops.reversed()) { (1 - it) * (100 - border) }})"
        }
    }

    private fun place(center: String?) = Html.number((OdfUnits.percent(center) ?: 0.5) * 100) + "%"

    fun line(chain: List<XmlNode>, styles: OdpStyles): Stroke? {
        fun own(attribute: String) = chain.property("graphic-properties", attribute)
        val kind = own("stroke") ?: return null
        if (kind == "none") return null
        val color = OdfUnits.color(own("stroke-color") ?: "#3465a4", OdfUnits.percent(own("stroke-opacity")) ?: 1.0) ?: return null
        val dash = if (kind == "dash") styles.find("stroke-dash", own("stroke-dash")) else null
        // tratti senza lunghezza, o corti quanto la linea, sono punti
        val dotted = dash != null && (dash["dots1-length"] == null || (OdfUnits.percent(dash["dots1-length"]) ?: 9.0) <= 1)
        return Stroke(maxOf(0.5, OdfUnits.px(own("stroke-width")) ?: 1.0), color, if (kind != "dash") Dash.SOLID else if (dotted) Dash.DOTTED else Dash.DASHED)
    }

    /** `0.06pt solid #000000`, come nei bordi delle celle. */
    fun border(css: String?): Stroke? {
        val parts = css?.trim()?.split(' ')?.filter { it.isNotEmpty() } ?: return null
        val color = parts.firstNotNullOfOrNull { OdfUnits.color(it) } ?: return null
        if ("none" in parts || "hidden" in parts) return null
        return Stroke(maxOf(0.5, parts.firstNotNullOfOrNull { OdfUnits.px(it) } ?: 1.0), color, if ("dotted" in parts) Dash.DOTTED else if (parts.any { "dash" in it }) Dash.DASHED else Dash.SOLID)
    }

    private const val MAX_STOPS = 50
}
