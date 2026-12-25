package net.maxeo.casadoc.view.word.model

/** Il formato del testo. I valori null non dicono niente: si parte da quello generale e ci si mette sopra quello più preciso. */
data class RunFormat(
    var bold: Boolean? = null,
    var italic: Boolean? = null,
    var strike: Boolean? = null,
    var caps: Boolean? = null,
    var smallCaps: Boolean? = null,
    var hidden: Boolean? = null,
    /** Lo stile CSS della sottolineatura (solid, double, dotted, dashed, wavy), o none. */
    var underline: String? = null,
    /** I colori sono CSS; [NO_COLOR] toglie quello che c'è sotto. */
    var color: String? = null,
    var highlight: String? = null,
    var shade: String? = null,
    /** In punti. */
    var size: Double? = null,
    var font: String? = null,
    var script: Script? = null,
) {
    enum class Script { NONE, SUPER, SUB }

    fun css(): String = buildString {
        if (bold == true) append("font-weight:700;")
        if (italic == true) append("font-style:italic;")
        val under = underline?.takeIf { it != "none" }?.let { if (it == "solid") "underline" else "underline $it" }
        val decorations = listOfNotNull(under, if (strike == true) "line-through" else null)
        if (decorations.isNotEmpty()) append("text-decoration:").append(decorations.joinToString(" ")).append(';')
        color?.takeIf { it != NO_COLOR }?.let { append("color:").append(it).append(';') }
        (highlight?.takeIf { it != NO_COLOR } ?: shade?.takeIf { it != NO_COLOR })?.let { append("background-color:").append(it).append(';') }
        val points = size ?: DEFAULT_SIZE
        when (script) {
            Script.SUPER -> append("font-size:").append(Css.number(points * SCRIPT_SIZE)).append("pt;vertical-align:super;")
            Script.SUB -> append("font-size:").append(Css.number(points * SCRIPT_SIZE)).append("pt;vertical-align:sub;")
            else -> append("font-size:").append(Css.number(points)).append("pt;")
        }
        font?.let { append("font-family:").append(Css.family(it)).append(';') }
        if (caps == true) append("text-transform:uppercase;")
        if (smallCaps == true) append("font-variant:small-caps;")
    }

    companion object {
        const val NO_COLOR = ""
        private const val DEFAULT_SIZE = 10.0
        private const val SCRIPT_SIZE = 0.65
    }
}
