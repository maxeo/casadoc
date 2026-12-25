package net.maxeo.casadoc.view.word.model

import kotlin.math.max

/** Il formato di un paragrafo, da sovrapporre come [RunFormat]. Le misure sono in pixel. */
data class ParagraphFormat(
    /** left, center, right o justify. */
    var align: String? = null,
    var left: Double? = null,
    var right: Double? = null,
    /** Il rientro della prima riga; negativo se sporge. */
    var first: Double? = null,
    var before: Double? = null,
    var after: Double? = null,
    /** L'interlinea: un multiplo di quella normale, o pixel se [lineFixed]. */
    var line: Double? = null,
    var lineFixed: Boolean = false,
    var shade: String? = null,
    var pageBreak: Boolean = false,
    /** Il livello di struttura, da 0. */
    var outline: Int? = null,
    var borderTop: String? = null,
    var borderRight: String? = null,
    var borderBottom: String? = null,
    var borderLeft: String? = null,
    /** Il CSS di una cornice che sta fuori dal testo. */
    var frame: String? = null,
    var tabs: Map<Double, Tab> = emptyMap(),
) {
    fun css(): String = buildString {
        fun add(name: String, value: String?) {
            if (value != null) append(name).append(':').append(value).append(';')
        }
        fun space(name: String, value: Double?) = add(name, value?.takeIf { it > 0 }?.let(Css::px))
        add("text-align", align)
        space("padding-top", before)
        space("padding-bottom", after)
        add("padding-left", Css.px(max(0.0, left ?: 0.0)))
        space("padding-right", right)
        add("text-indent", first?.takeIf { it != 0.0 }?.let(Css::px))
        line?.takeIf { it > 0 }?.let { add("line-height", if (lineFixed) Css.px(it) else Css.number(it * SINGLE_LINE)) }
        add("background-color", shade)
        add("border-top", borderTop)
        add("border-right", borderRight)
        add("border-bottom", borderBottom)
        add("border-left", borderLeft)
        frame?.let(::append)
    }

    /** Le tabulazioni in ordine. Il rientro sporgente fa da tabulazione, se non c'è un elenco: il testo dopo la prima si allinea alle righe sotto. */
    fun tabStops(listed: Boolean): List<Tab> {
        val own = tabs.values.sortedBy { it.position }
        val hanging = left ?: 0.0
        if (listed || (first ?: 0.0) >= 0 || hanging <= 0 || own.any { Math.abs(it.position - hanging) <= 0.5 }) return own
        return (own + Tab(hanging)).sortedBy { it.position }
    }

    private companion object {
        const val SINGLE_LINE = 1.2
    }
}
