package net.maxeo.casadoc.view.excel

import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.sheet.CellStyle
import net.maxeo.casadoc.view.sheet.StylePart
import net.maxeo.casadoc.view.sheet.TableStyle
import net.maxeo.casadoc.view.sheet.format.NumberFormat

/** Quello che serve di styles.xml. */
internal class ExcelStyles(root: XmlNode?, val colors: ExcelColors) {
    /** Gli stili delle celle, nell'ordine dei loro indici `s`. */
    val cells: List<CellStyle>

    /** Gli aspetti parziali (`dxf`) di tabelle e formattazione condizionale. */
    val parts: List<StylePart> = root?.child("dxfs")?.children("dxf").orEmpty().map(::part)

    private val tables = HashMap<String, TableStyle?>()

    init {
        val formats = root?.child("numFmts")?.children("numFmt").orEmpty().associate { it["numFmtId"]?.toIntOrNull() to it["formatCode"] }
        val fonts = root?.child("fonts")?.children("font").orEmpty()
        val fills = root?.child("fills")?.children("fill").orEmpty()
        val borders = root?.child("borders")?.children("border").orEmpty()
        // il colore del carattere normale è scritto in ogni cella anche se nessuno l'ha scelto: nelle tabelle vince quello del loro stile
        val usual = (root?.child("cellStyleXfs")?.children("xf")?.firstOrNull()?.get("fontId")?.toIntOrNull() ?: 0).let(fonts::getOrNull)?.child("color")
        cells = root?.child("cellXfs")?.children("xf").orEmpty().map { xf ->
            val format = xf["numFmtId"]?.toIntOrNull() ?: 0
            val font = xf["fontId"]?.toIntOrNull()?.let(fonts::getOrNull)
            val border = xf["borderId"]?.toIntOrNull()?.let(borders::getOrNull)
            val alignment = xf.child("alignment")
            CellStyle(
                numberFormat = formats[format] ?: NumberFormat.builtIn(format) ?: CellStyle.GENERAL,
                bold = flag(font, "b") == true,
                italic = flag(font, "i") == true,
                underline = underlined(font),
                strike = flag(font, "strike") == true,
                fontSize = font?.child("sz")?.double("val")?.takeIf { it > 0 && Math.abs(it - USUAL_SIZE) > 0.01 },
                fontColor = font?.child("color").let { c -> colors.resolve(c).takeUnless { it == "#000000" && COLOR.all { a -> c?.get(a) == usual?.get(a) } } },
                fillColor = xf["fillId"]?.toIntOrNull()?.let(fills::getOrNull)?.child("patternFill")?.takeIf { it["patternType"] == "solid" }?.let { colors.resolve(it.child("fgColor")) },
                horizontalAlign = when (alignment?.get("horizontal")) {
                    "left" -> "left"
                    "center", "centerContinuous" -> "center"
                    "right" -> "right"
                    "justify", "distributed" -> "justify"
                    else -> null
                },
                verticalAlign = when (alignment?.get("vertical")) {
                    "top" -> "top"
                    "center" -> "middle"
                    else -> "bottom"
                },
                wrap = alignment?.bool("wrapText") == true,
                indent = alignment?.get("indent")?.toIntOrNull()?.coerceIn(0, 250) ?: 0,
                borderLeft = border(border, "left"),
                borderRight = border(border, "right"),
                borderTop = border(border, "top"),
                borderBottom = border(border, "bottom"),
            )
        }.ifEmpty { listOf(CellStyle.DEFAULT) }
        for (style in root?.child("tableStyles")?.children("tableStyle").orEmpty()) {
            val found = style.children("tableStyleElement").associate { it["type"] to it["dxfId"]?.toIntOrNull()?.let(parts::getOrNull) }
            tables[style["name"].orEmpty().lowercase()] = TableStyle(
                found["wholeTable"], found["headerRow"], found["totalRow"], found["firstColumn"], found["lastColumn"],
                found["firstRowStripe"], found["secondRowStripe"], found["firstColumnStripe"], found["secondColumnStripe"],
            )
        }
    }

    /** Lo stile di tabella [name], definito nel file o di quelli di Excel (`TableStyleMedium2`); null se non c'è. */
    fun table(name: String?): TableStyle? = name?.let { n -> tables.getOrPut(n.lowercase()) { ExcelTableStyles.builtIn(n, colors) } }

    private fun part(dxf: XmlNode): StylePart {
        val font = dxf.child("font")
        val border = dxf.child("border")
        // qui il colore pieno sta in bgColor, al contrario che nelle celle
        val fill = dxf.path("fill", "patternFill")?.takeIf { it["patternType"] == null || it["patternType"] == "solid" }
        return StylePart(
            fill = colors.resolve(fill?.child("bgColor")) ?: colors.resolve(fill?.child("fgColor")),
            fontColor = colors.resolve(font?.child("color")),
            bold = flag(font, "b"),
            italic = flag(font, "i"),
            underline = underlined(font),
            strike = flag(font, "strike") == true,
            top = border(border, "top"),
            bottom = border(border, "bottom"),
            left = border(border, "left"),
            right = border(border, "right"),
            insideHorizontal = border(border, "horizontal"),
            insideVertical = border(border, "vertical"),
        )
    }

    // un elemento sì/no: se c'è senza valore vuol dire sì
    private fun flag(font: XmlNode?, name: String): Boolean? = font?.child(name)?.let { it.bool("val") ?: true }

    private fun underlined(font: XmlNode?) = font?.child("u")?.let { it["val"] != "none" } ?: false

    private fun border(border: XmlNode?, side: String): String? {
        val line = border?.child(side) ?: return null
        val css = when (line["style"]) {
            null, "none" -> return null
            "medium" -> "2px solid"
            "thick" -> "3px solid"
            "double" -> "3px double"
            "dashed", "dashDot", "dashDotDot" -> "1px dashed"
            "mediumDashed", "mediumDashDot", "mediumDashDotDot" -> "2px dashed"
            "dotted", "hair" -> "1px dotted"
            else -> "1px solid"
        }
        return "$css ${colors.resolve(line.child("color")) ?: "#000000"}"
    }

    private companion object {
        /** La misura del foglio, che sta già nella pagina. */
        const val USUAL_SIZE = 11.0

        /** Gli attributi che fanno un colore. */
        val COLOR = listOf("theme", "rgb", "indexed", "tint", "auto")
    }
}
