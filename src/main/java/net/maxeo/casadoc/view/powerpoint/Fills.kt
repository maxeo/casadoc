package net.maxeo.casadoc.view.powerpoint

import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.powerpoint.model.Dash
import net.maxeo.casadoc.view.powerpoint.model.Stroke

/** Riempimenti e bordi in CSS. */
internal object Fills {
    const val NONE = "transparent"

    /**
     * Lo sfondo dal primo riempimento dentro [parent] (`spPr`, `bgPr`, `tcPr`): null se non ne dice nessuno, [NONE] se dice che
     * non c'è. [placeholder] è il colore di stile, [group] il riempimento del gruppo che contiene la forma.
     */
    fun fill(parent: XmlNode?, context: SlideContext, owner: String, placeholder: String? = null, group: String? = null): String? {
        for (c in parent?.children.orEmpty()) when (c.name) {
            "noFill" -> return NONE
            "solidFill" -> return context.colors.first(c, placeholder)
            "gradFill" -> return gradient(c, context, placeholder)
            "pattFill" -> return context.colors.first(c.child("fgClr"), placeholder)
            "grpFill" -> return group
            "blipFill" -> return Pictures.source(c.child("blip"), context, owner).address?.let { "url(\"$it\") center / cover no-repeat" }
        }
        return null
    }

    /** Il bordo da [lines], dal più specifico al più generale, e dal riferimento di stile; null se non c'è. */
    fun line(lines: List<XmlNode?>, style: XmlNode?, context: SlideContext): Stroke? {
        var width: Double? = null
        var color: String? = null
        var decided = false
        var dash: String? = null
        for (ln in lines.filterNotNull()) {
            width = width ?: ln.px("w")
            if (!decided) {
                if (ln.child("noFill") != null) return null
                ln.child("solidFill")?.let {
                    color = context.colors.first(it)
                    decided = true
                }
            }
            dash = dash ?: ln.child("prstDash")?.get("val")
        }
        val reference = style?.child("lnRef")?.takeIf { (it.long("idx") ?: 0) > 0 }
        return Stroke(maxOf(0.5, width ?: 1.33), color ?: context.colors.first(reference) ?: return null, dash(dash))
    }

    /** Il bordo di una cella, scritto nella cella o nello stile della tabella. */
    fun cellBorder(ln: XmlNode, context: SlideContext): Stroke? {
        if (ln.child("noFill") != null) return null
        val color = context.colors.first(ln.child("solidFill")) ?: return null
        return Stroke(maxOf(0.5, ln.px("w") ?: 1.33), color, dash(ln.child("prstDash")?.get("val")))
    }

    private fun dash(name: String?) = when (name) {
        "dash", "sysDash", "lgDash", "dashDot", "lgDashDot" -> Dash.DASHED
        "dot", "sysDot", "sysDashDot" -> Dash.DOTTED
        else -> Dash.SOLID
    }

    private fun gradient(fill: XmlNode, context: SlideContext, placeholder: String?): String? {
        val stops = fill.child("gsLst")?.children("gs").orEmpty().mapNotNull { s -> context.colors.first(s, placeholder)?.let { it to (s.long("pos") ?: 0) / 1000.0 } }
        if (stops.size < 2) return stops.firstOrNull()?.first
        val angle = (fill.child("lin")?.long("ang") ?: 0) / 60_000.0 + 90
        return "linear-gradient(${tenth(angle)}deg, ${stops.joinToString { (color, at) -> "$color ${tenth(at)}%" }})"
    }

    private fun tenth(n: Double) = Html.number(Math.round(n * 10) / 10.0)
}
