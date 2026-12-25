package net.maxeo.casadoc.view.powerpoint.chart

import net.maxeo.casadoc.view.ooxml.XmlNode

/** Il valore di un elemento `<c:nome val="…"/>`. */
internal fun XmlNode?.value(name: String): String? = this?.child(name)?.get("val")

internal fun XmlNode?.number(name: String): Double? = value(name)?.trim()?.toDoubleOrNull()?.takeIf(::usable)

/** Un elemento sì/no: scritto senza valore vuol dire sì. Null se manca. */
internal fun XmlNode?.flag(name: String): Boolean? = this?.child(name)?.let { it.bool("val") ?: (it["val"] == null) }

// oltre, le somme e le scale andrebbero all'infinito
internal fun usable(n: Double) = n.isFinite() && Math.abs(n) < 1e100

/** Riempimenti, tratti e stili del testo, coi colori già risolti. */
internal class ChartStyles(private val colors: ChartColors) {
    /** Colore CSS, [NONE] per `noFill`, null se non indicato. Di una sfumatura si prende il primo colore. */
    fun fill(properties: XmlNode?): String? {
        for (c in properties?.children.orEmpty()) when (c.name) {
            "noFill" -> return NONE
            "solidFill" -> return colors.resolve(c)
            "gradFill" -> return c.path("gsLst", "gs")?.children?.firstOrNull()?.let(colors::resolve)
            "pattFill" -> return c.child("fgClr")?.children?.firstOrNull()?.let(colors::resolve)
        }
        return null
    }

    /** Null se il tratto manca o è tolto; senza colore si tiene solo se [automatic]. */
    fun line(ln: XmlNode?, automatic: Boolean): ChartLine? {
        if (ln == null || ln.child("noFill") != null) return null
        val color = fill(ln)
        if (color == null && !automatic) return null
        val dash = when (ln.value("prstDash")) {
            "dash", "sysDash", "lgDash", "dashDot", "lgDashDot", "lgDashDotDot" -> Dash.DASHED
            "dot", "sysDot", "sysDashDot", "sysDashDotDot" -> Dash.DOTTED
            else -> Dash.SOLID
        }
        return ChartLine(ln.long("w")?.let { (it / EMU_PER_PIXEL).coerceIn(0.5, 100.0) } ?: 1.5, color, dash)
    }

    fun marker(node: XmlNode?): ChartMarker? {
        if (node == null) return null
        val properties = node.child("spPr")
        val ln = properties?.child("ln")
        val size = (node.number("size") ?: 5.0).coerceIn(1.0, 100.0) * PIXELS_PER_POINT
        return ChartMarker(node.value("symbol") ?: "auto", size, fill(properties), fill(ln))
    }

    /** Lo stile di un `txPr`. */
    fun text(txPr: XmlNode?): ChartTextStyle = style(txPr?.descendants()?.firstOrNull { it.name == "defRPr" })

    /** Lo stile di un testo scritto a mano: quello del primo pezzo, che eredita dal paragrafo. */
    fun rich(rich: XmlNode): ChartTextStyle {
        val run = style(rich.descendants().firstOrNull { it.name == "rPr" })
        val paragraph = style(rich.descendants().firstOrNull { it.name == "defRPr" })
        return ChartTextStyle(run.size ?: paragraph.size, run.color ?: paragraph.color, run.bold ?: paragraph.bold, run.italic ?: paragraph.italic, run.font ?: paragraph.font)
    }

    private fun style(p: XmlNode?): ChartTextStyle {
        if (p == null) return ChartTextStyle()
        // «+mn-lt» e simili sono i caratteri del tema: vale quello del documento
        val font = p.child("latin")?.get("typeface")?.takeIf { it.isNotBlank() && !it.startsWith("+") }
        return ChartTextStyle(p.long("sz")?.let { (it / 100.0).coerceIn(1.0, 400.0) }, p.child("solidFill")?.let(colors::resolve), p.bool("b"), p.bool("i"), font)
    }

    private companion object {
        const val EMU_PER_PIXEL = 9525.0
    }
}

internal const val PIXELS_PER_POINT = 96.0 / 72
