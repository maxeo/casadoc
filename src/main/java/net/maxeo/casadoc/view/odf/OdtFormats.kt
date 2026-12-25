package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.view.odf.OdfStyles.Companion.border
import net.maxeo.casadoc.view.odf.OdfStyles.Companion.color
import net.maxeo.casadoc.view.odf.OdfStyles.Companion.percent
import net.maxeo.casadoc.view.odf.OdfStyles.Companion.pixels
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.word.model.ParagraphFormat
import net.maxeo.casadoc.view.word.model.RunFormat
import net.maxeo.casadoc.view.word.model.RunFormat.Script
import net.maxeo.casadoc.view.word.model.Tab

/** Sovrappone le proprietà di testo degli stili di [chain], dal più generale. */
internal fun RunFormat.apply(chain: List<XmlNode>, styles: OdfStyles, fonts: Boolean = true) {
    for (style in chain) style.child("text-properties")?.let { apply(it, styles, fonts) }
}

internal fun RunFormat.apply(p: XmlNode, styles: OdfStyles, fonts: Boolean = true) {
    p["font-weight"]?.let { bold = it == "bold" || (it.toIntOrNull() ?: 0) >= 600 }
    p["font-style"]?.let { italic = it == "italic" || it == "oblique" }
    p["text-line-through-style"]?.let { strike = it != "none" }
    p["text-transform"]?.let { caps = it == "uppercase" }
    p["font-variant"]?.let { smallCaps = it == "small-caps" }
    p["display"]?.let { hidden = it == "none" }
    (p["text-underline-style"] ?: p["text-underline-type"])?.let { style ->
        underline = when {
            style == "none" -> "none"
            p["text-underline-type"] == "double" -> "double"
            style == "dotted" -> "dotted"
            style.contains("dash") -> "dashed"
            style == "wave" -> "wavy"
            else -> "solid"
        }
    }
    color(p["color"])?.let { color = it }
    if (p["use-window-font-color"] == "true") color = RunFormat.NO_COLOR
    p["background-color"]?.let { shade = color(it) ?: RunFormat.NO_COLOR }
    p["font-size"]?.let { s -> (pixels(s)?.times(0.75) ?: percent(s)?.times(size ?: DEFAULT_SIZE))?.takeIf { it in 0.5..2000.0 }?.let { size = it } }
    if (fonts) (p["font-name"]?.let(styles::font) ?: p["font-family"]?.trim('\'', ' '))?.takeIf { it.isNotBlank() }?.let { font = it }
    p["text-position"]?.let { position ->
        val up = position.substringBefore(' ')
        script = when {
            up == "super" -> Script.SUPER
            up == "sub" -> Script.SUB
            else -> percent(up).let { if (it == null || it == 0.0) Script.NONE else if (it > 0) Script.SUPER else Script.SUB }
        }
    }
}

/** Sovrappone le proprietà di paragrafo di uno stile. Le tabulazioni restano misurate dal rientro: vedi [tabsFromEdge]. */
internal fun ParagraphFormat.apply(p: XmlNode) {
    when (p["text-align"]) {
        null -> {}
        "center" -> align = "center"
        "end", "right" -> align = "right"
        "justify" -> align = "justify"
        else -> align = "left"
    }
    val all = pixels(p["margin"])
    left = pixels(p["margin-left"]) ?: all ?: left
    right = pixels(p["margin-right"]) ?: all ?: right
    before = pixels(p["margin-top"]) ?: all ?: before
    after = pixels(p["margin-bottom"]) ?: all ?: after
    first = pixels(p["text-indent"]) ?: first
    p["line-height"]?.let { height ->
        lineFixed = pixels(height) != null
        line = pixels(height) ?: percent(height)
    }
    pixels(p["line-height-at-least"])?.let {
        lineFixed = true
        line = it
    }
    p["background-color"]?.let { shade = color(it) }
    p["break-before"]?.let { pageBreak = it == "page" }
    border(p["border"]).let { b ->
        borderTop = border(p["border-top"]) ?: b ?: borderTop
        borderRight = border(p["border-right"]) ?: b ?: borderRight
        borderBottom = border(p["border-bottom"]) ?: b ?: borderBottom
        borderLeft = border(p["border-left"]) ?: b ?: borderLeft
    }
    p.child("tab-stops")?.let { stops -> tabs = stops.children("tab-stop").mapNotNull(::tab).associateBy { it.position } }
}

/** Le tabulazioni misurate dal bordo del testo, come le vuole il modello. */
internal fun ParagraphFormat.tabsFromEdge() {
    val indent = left ?: 0.0
    if (indent != 0.0 && tabs.isNotEmpty()) tabs = tabs.values.map { it.copy(position = it.position + indent) }.associateBy { it.position }
}

private fun tab(node: XmlNode): Tab? {
    val align = when (node["type"]) {
        "right" -> "right"
        "center" -> "center"
        "char" -> "decimal"
        else -> "left"
    }
    val style = node["leader-style"] ?: if (node["leader-char"].isNullOrBlank()) "none" else "dotted"
    val leader = when {
        style == "none" -> "none"
        node["leader-text"] == "_" || style == "solid" -> "underscore"
        node["leader-text"] == "-" || "dash" in style -> "hyphen"
        node["leader-text"] == "·" -> "middleDot"
        else -> "dot"
    }
    return Tab(pixels(node["position"]) ?: return null, align, leader)
}

private const val DEFAULT_SIZE = 12.0
