package net.maxeo.casadoc.view.sheet

import net.maxeo.casadoc.view.Html

/** L'aspetto di una cella, uguale per tutte quelle che lo usano. Colori come `#RRGGBB`, bordi già in CSS (`1px solid #000000`). */
class CellStyle(
    /** Il codice del formato dei numeri, come lo scrive Excel. */
    val numberFormat: String = GENERAL,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    /** In punti; null per la misura solita. */
    val fontSize: Double? = null,
    val fontColor: String? = null,
    val fillColor: String? = null,
    /** `left`, `center`, `right`, `justify`; null se dipende dal contenuto. */
    val horizontalAlign: String? = null,
    /** `top`, `middle`, `bottom`. */
    val verticalAlign: String = "bottom",
    val wrap: Boolean = false,
    val indent: Int = 0,
    val borderLeft: String? = null,
    val borderRight: String? = null,
    val borderTop: String? = null,
    val borderBottom: String? = null,
) {
    /** Se si vede anche in una cella vuota, che quindi va tenuta. */
    val hasVisibleBox get() = fillColor != null || borderLeft != null || borderRight != null || borderTop != null || borderBottom != null

    /** Tutto tranne l'allineamento orizzontale, che può dipendere dal contenuto. */
    val css: String by lazy(LazyThreadSafetyMode.NONE) {
        buildString {
            if (bold) append("font-weight:bold;")
            if (italic) append("font-style:italic;")
            decoration(underline, strike)
            if (fontSize != null) append("font-size:").append(Html.number(fontSize)).append("pt;")
            rule("color", fontColor)
            rule("background-color", fillColor)
            rule("border-left", borderLeft)
            rule("border-right", borderRight)
            rule("border-top", borderTop)
            rule("border-bottom", borderBottom)
            if (verticalAlign != "bottom") rule("vertical-align", verticalAlign)
            // gli a capo scritti nella cella valgono, come in Excel
            if (wrap) append("white-space:pre-wrap;word-break:break-word;")
            if (indent > 0) append("padding-left:").append(4 + indent * 9).append("px;")
        }
    }

    companion object {
        const val GENERAL = "General"
        val DEFAULT = CellStyle()
    }
}

/** Un aspetto parziale, messo sopra a quello della cella: lo usano gli stili delle tabelle e la formattazione condizionale. Null = non cambia. */
class StylePart(
    val fill: String? = null,
    val fontColor: String? = null,
    val bold: Boolean? = null,
    val italic: Boolean? = null,
    val underline: Boolean = false,
    val strike: Boolean = false,
    val top: String? = null,
    val bottom: String? = null,
    val left: String? = null,
    val right: String? = null,
    /** I bordi fra una riga e l'altra e fra una colonna e l'altra: servono solo alle tabelle. */
    val insideHorizontal: String? = null,
    val insideVertical: String? = null,
) {
    val css: String by lazy(LazyThreadSafetyMode.NONE) {
        buildString {
            rule("background-color", fill)
            rule("color", fontColor)
            if (bold != null) rule("font-weight", if (bold) "bold" else "normal")
            if (italic != null) rule("font-style", if (italic) "italic" else "normal")
            decoration(underline, strike)
            rule("border-left", left)
            rule("border-right", right)
            rule("border-top", top)
            rule("border-bottom", bottom)
        }
    }
}

internal fun StringBuilder.rule(name: String, value: String?) {
    if (value != null) append(name).append(':').append(value).append(';')
}

private fun StringBuilder.decoration(underline: Boolean, strike: Boolean) {
    if (underline || strike) rule("text-decoration", listOfNotNull("underline".takeIf { underline }, "line-through".takeIf { strike }).joinToString(" "))
}
