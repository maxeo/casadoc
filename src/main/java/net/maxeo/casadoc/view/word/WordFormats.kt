package net.maxeo.casadoc.view.word

import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.word.model.Css
import net.maxeo.casadoc.view.word.model.ParagraphFormat
import net.maxeo.casadoc.view.word.model.RunFormat
import net.maxeo.casadoc.view.word.model.RunFormat.Script
import net.maxeo.casadoc.view.word.model.Tab

private val HIGHLIGHTS = mapOf(
    "yellow" to "#ffff00", "green" to "#00ff00", "cyan" to "#00ffff", "magenta" to "#ff00ff", "blue" to "#0000ff", "red" to "#ff0000",
    "darkblue" to "#000080", "darkcyan" to "#008080", "darkgreen" to "#008000", "darkmagenta" to "#800080", "darkred" to "#800000",
    "darkyellow" to "#808000", "darkgray" to "#808080", "lightgray" to "#c0c0c0", "black" to "#000000", "white" to "#ffffff", "none" to RunFormat.NO_COLOR,
)

/** Sovrappone le proprietà di testo di un `rPr`. */
internal fun RunFormat.apply(properties: XmlNode?, theme: WordTheme, fonts: Boolean = true) {
    for (p in properties?.children.orEmpty()) when (p.name) {
        "b" -> bold = p.isOn()
        "i" -> italic = p.isOn()
        "strike", "dstrike" -> strike = p.isOn()
        "caps" -> caps = p.isOn()
        "smallCaps" -> smallCaps = p.isOn()
        "vanish" -> hidden = p.isOn()
        "u" -> underline = underline(p["val"])
        "color" -> color = Css.hex(p["val"]) ?: theme.color(p["themeColor"]) ?: if (p["val"] == "auto") RunFormat.NO_COLOR else color
        "highlight" -> HIGHLIGHTS[p["val"]?.lowercase()]?.let { highlight = it }
        "shd" -> shade = fill(p, shade)
        "sz" -> p.double("val")?.takeIf { it > 0 }?.let { size = it / 2 }
        "vertAlign" -> script = when (p["val"]) {
            "superscript" -> Script.SUPER
            "subscript" -> Script.SUB
            else -> Script.NONE
        }
        "rFonts" -> if (fonts) {
            val name = (p["asciiTheme"] ?: p["hAnsiTheme"])?.let(theme::font) ?: p["ascii"] ?: p["hAnsi"]
            if (!name.isNullOrBlank()) font = name
        }
    }
}

private fun fill(shading: XmlNode, current: String?): String? = Css.hex(shading["fill"]) ?: if (shading["fill"] == "auto") RunFormat.NO_COLOR else current

private fun underline(style: String?) = when (style) {
    "none" -> "none"
    "double" -> "double"
    "dotted", "dottedHeavy" -> "dotted"
    "dash", "dashedHeavy", "dashLong", "dashLongHeavy" -> "dashed"
    "wave", "wavyHeavy", "wavyDouble" -> "wavy"
    else -> "solid"
}

/** Sovrappone le proprietà di un `pPr`; l'elenco a cui appartiene lo legge [ListReference]. */
internal fun ParagraphFormat.apply(properties: XmlNode?) {
    for (p in properties?.children.orEmpty()) when (p.name) {
        "jc" -> align = when (p["val"]) {
            "center" -> "center"
            "right", "end" -> "right"
            "both", "distribute" -> "justify"
            else -> "left"
        }
        "ind" -> indent(p)
        "spacing" -> spacing(p)
        "shd" -> shade = fill(p, shade)?.takeIf { it != RunFormat.NO_COLOR }
        "pageBreakBefore" -> pageBreak = p.isOn()
        "outlineLvl" -> outline = p.integer("val") ?: outline
        "pBdr" -> {
            borderTop = p.child("top").border() ?: borderTop
            borderRight = p.child("right").border() ?: borderRight
            borderBottom = p.child("bottom").border() ?: borderBottom
            borderLeft = p.child("left").border() ?: borderLeft
        }
        "tabs" -> tabs = tabs + p.children("tab").mapNotNull(::tab) - p.children("tab").filter { it["val"] == "clear" }.mapNotNull { it.twips("pos") }.toSet()
        "framePr" -> frame = frame(p)
    }
}

internal fun ParagraphFormat.indent(ind: XmlNode) {
    left = ind.twips("left") ?: ind.twips("start") ?: left
    right = ind.twips("right") ?: ind.twips("end") ?: right
    first = ind.twips("hanging")?.let { -it } ?: ind.twips("firstLine") ?: first
}

private fun ParagraphFormat.spacing(p: XmlNode) {
    before = p.twips("before") ?: before
    after = p.twips("after") ?: after
    val height = p.double("line") ?: return
    lineFixed = (p["lineRule"] ?: "auto") != "auto"
    line = height / if (lineFixed) TWIPS_PER_PIXEL else 240.0
}

private fun tab(p: XmlNode): Pair<Double, Tab>? {
    val at = p.twips("pos") ?: return null
    val align = when (p["val"]) {
        "clear", "bar" -> return null
        "right", "end" -> "right"
        "center" -> "center"
        "decimal" -> "decimal"
        else -> "left"
    }
    return at to Tab(at, align, p["leader"]?.takeIf { it in LEADERS } ?: "none")
}

private val LEADERS = setOf("dot", "hyphen", "underscore", "heavy", "middleDot")

// Il capolettera scorre a sinistra; le altre cornici col testo intorno escono dal flusso nel punto in cui si trovano (absolute senza
// top), così il paragrafo che segue sta sulla stessa riga, come il numero di pagina centrato accanto a «Pagina».
private fun frame(p: XmlNode): String? {
    val width = p.twips("w")?.takeIf { it > 0 }?.let { "width:${Css.px(it)};" }.orEmpty()
    if (p["dropCap"] == "drop" || p["dropCap"] == "margin") return "float:left;$width"
    if (p["wrap"] == "notBeside" || p["wrap"] == "none") return null
    val align = when (p["xAlign"]) {
        "center" -> "center"
        "right", "outside" -> "right"
        else -> return p.twips("x")?.let { "position:absolute;left:${Css.px(it)};$width" }
    }
    return "position:absolute;left:0;right:0;text-align:$align;pointer-events:none;"
}
